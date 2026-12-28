//! The agencies' logos.  A client shows an agency's logo with the name of a
//! stop.

use std::collections::BTreeMap;
use std::ffi::OsString;
use std::fs::File;
use std::io::Read;
use std::path::Path;

use axum::body::Bytes;

use crate::feed::is_agency_code;

/// How the name of a logo file ends.
const FILE_ENDING: &str = ".png";

/// The first bytes of every PNG file.
const PNG_SIGNATURE: &[u8] = b"\x89PNG\r\n\x1a\n";

/// The largest logo file that is taken, in bytes.  A watch draws a logo
/// about 30 pixels high, and a file of three times that height has a few
/// thousand bytes.
pub const MAX_LOGO_BYTES: u64 = 64 * 1024;

/// The logos, each under its agency's code.
#[derive(Default)]
pub struct Logos(BTreeMap<String, Bytes>);

impl Logos {
    /// The logos in the directory that `directory` names.  `directory` is
    /// the value of the server's setting.  `None` when the setting is
    /// absent or empty: the server then has no logos.
    pub fn from_setting(directory: Option<OsString>) -> Result<Option<Self>, String> {
        match directory {
            Some(directory) if !directory.is_empty() => Self::read(Path::new(&directory)).map(Some),
            _ => Ok(None),
        }
    }

    /// The logos in `directory`.  A file is an agency's logo when its name
    /// is the agency's code and `.png`, as in `BA.png`.  Every other file
    /// is passed over.  A link to a file counts as the file.
    ///
    /// A logo file that is too large or is no PNG file is an error.
    /// Passed over, it would leave the agency without a logo, and nothing
    /// would say why.
    pub fn read(directory: &Path) -> Result<Self, String> {
        let unreadable = |error| format!("the directory cannot be read: {error}");
        let mut logos = BTreeMap::new();
        for entry in std::fs::read_dir(directory).map_err(unreadable)? {
            let name = entry.map_err(unreadable)?.file_name();
            let Some(name) = name.to_str() else {
                continue;
            };
            let Some(code) = name
                .strip_suffix(FILE_ENDING)
                .filter(|code| is_agency_code(code))
            else {
                continue;
            };
            let path = directory.join(name);
            let unreadable = |error| format!("{name} cannot be read: {error}");
            // A pipe or a device under the name would not end, and its
            // size says nothing.
            if !std::fs::metadata(&path).map_err(unreadable)?.is_file() {
                return Err(format!("{name} is not a file"));
            }
            // One byte more than the limit shows that the file is larger.
            // Its end is then not read.
            let mut bytes = Vec::new();
            File::open(&path)
                .map_err(unreadable)?
                .take(MAX_LOGO_BYTES + 1)
                .read_to_end(&mut bytes)
                .map_err(unreadable)?;
            if bytes.len() as u64 > MAX_LOGO_BYTES {
                return Err(format!("{name} has more than {MAX_LOGO_BYTES} bytes"));
            }
            if !bytes.starts_with(PNG_SIGNATURE) {
                return Err(format!("{name} is not a PNG file"));
            }
            logos.insert(code.to_string(), Bytes::from(bytes));
        }
        Ok(Self(logos))
    }

    /// The logo of the agency with the code `agency`: the bytes of a PNG
    /// file.
    pub fn of(&self, agency: &str) -> Option<Bytes> {
        self.0.get(agency).cloned()
    }

    /// The codes of the agencies that have a logo, in the order of the
    /// alphabet.
    pub fn agencies(&self) -> impl Iterator<Item = &str> {
        self.0.keys().map(String::as_str)
    }
}
