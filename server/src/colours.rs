//! Keeps the colour that the routing service gives each line.
//!
//! The routing service names a line's colour only in a way that rides the
//! line.  A target also holds lines that the answer at hand does not name,
//! and a timetable's colour for such a line can be another one: AC
//! Transit's timetable has one colour for a group of lines.  With the
//! colours of the earlier answers a line has the same colour in every
//! target.

use std::collections::BTreeMap;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use serde::{Deserialize, Serialize};

/// `#rrggbb` in small letters, when `colour` has that form.
pub fn checked_colour(colour: &str) -> Option<String> {
    let digits = colour.strip_prefix('#')?;
    (digits.len() == 6 && digits.bytes().all(|b| b.is_ascii_hexdigit()))
        .then(|| colour.to_ascii_lowercase())
}

/// The colours of lines: under each agency's code, each line's id with its
/// colour as `#rrggbb`.
#[derive(Clone, Debug, Default, PartialEq, Deserialize, Serialize)]
#[serde(transparent)]
pub struct LineColours(BTreeMap<String, BTreeMap<String, String>>);

impl LineColours {
    /// The colour of the line `line` of the agency `agency`.
    pub fn of(&self, agency: &str, line: &str) -> Option<&str> {
        self.0.get(agency)?.get(line).map(String::as_str)
    }

    /// Gives the line the colour, in place of the one that it has here.
    /// `colour` is `#rrggbb` in small letters, as `checked_colour` gives
    /// it.  Returns whether that changed anything.
    pub fn set(&mut self, agency: &str, line: &str, colour: &str) -> bool {
        if self.of(agency, line) == Some(colour) {
            return false;
        }
        self.0
            .entry(agency.to_string())
            .or_default()
            .insert(line.to_string(), colour.to_string());
        true
    }

    /// Gives each line of `newer` its colour there.  Returns whether that
    /// changed anything.
    fn take_in(&mut self, newer: &LineColours) -> bool {
        let mut changed = false;
        for (agency, lines) in &newer.0 {
            for (line, colour) in lines {
                changed |= self.set(agency, line, colour);
            }
        }
        changed
    }

    /// These colours, each in small letters, or `None` when one of them is
    /// not of the form `#rrggbb`.
    fn checked(self) -> Option<Self> {
        let mut checked = LineColours::default();
        for (agency, lines) in &self.0 {
            for (line, colour) in lines {
                checked.set(agency, line, &checked_colour(colour)?);
            }
        }
        Some(checked)
    }
}

/// The colours in the file, or `None` when there is no such file.  A file
/// without text holds no colours.
///
/// An error says nothing of what the file holds.  The setting can name
/// another file by mistake, one that holds a key.
fn read(file: &Path) -> Result<Option<LineColours>, String> {
    let text = match std::fs::read_to_string(file) {
        Ok(text) => text,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(format!("the file cannot be read: {error}")),
    };
    if text.trim().is_empty() {
        return Ok(Some(LineColours::default()));
    }
    let colours: LineColours = serde_json::from_str(&text).map_err(|error| {
        format!(
            "the file does not hold line colours: line {}, column {}",
            error.line(),
            error.column()
        )
    })?;
    colours
        .checked()
        .map(Some)
        .ok_or_else(|| "a colour in the file is not of the form #rrggbb".to_string())
}

/// Writes the colours to the file.
fn write(file: &Path, colours: &LineColours) -> std::io::Result<()> {
    let mut text = serde_json::to_string_pretty(colours).map_err(std::io::Error::other)?;
    text.push('\n');
    // The text goes to a second file, which then takes the place of the
    // first.  A server that is stopped in the middle leaves the old file
    // whole.
    let mut beside = file.as_os_str().to_owned();
    beside.push(".new");
    let beside = PathBuf::from(beside);
    let written = (|| {
        let mut out = std::fs::File::create(&beside)?;
        out.write_all(text.as_bytes())?;
        out.sync_all()?;
        std::fs::rename(&beside, file)
    })();
    if written.is_err() {
        let _ = std::fs::remove_file(&beside);
    }
    written
}

/// The colours that a store holds, and whether its file lacks them.
#[derive(Default)]
struct Held {
    colours: LineColours,
    /// Set by a write that failed.  The next answer's colours are then
    /// written even when the answer changes none.
    unwritten: bool,
}

/// The line colours that the server has learned from the routing service.
pub struct ColourStore {
    /// Where the colours are kept over a restart.  Without a file they are
    /// kept while the server runs.
    file: Option<PathBuf>,
    held: Mutex<Held>,
}

impl ColourStore {
    /// A store that forgets its colours when the server stops.
    pub fn in_memory() -> Self {
        Self {
            file: None,
            held: Mutex::default(),
        }
    }

    /// A store that keeps its colours in `file`.  It starts with the
    /// colours of the file, or with none when there is no such file yet.
    ///
    /// The file is written once here, so that a place where the server
    /// cannot write is an error at the start and not at the first answer
    /// that brings a colour.
    pub fn open(file: PathBuf) -> Result<Self, String> {
        let colours = read(&file)?.unwrap_or_default();
        write(&file, &colours).map_err(|error| format!("the file cannot be written: {error}"))?;
        Ok(Self {
            file: Some(file),
            held: Mutex::new(Held {
                colours,
                unwritten: false,
            }),
        })
    }

    fn lock(&self) -> MutexGuard<'_, Held> {
        // A panic of another request leaves the colours as they were
        // before or after one line's colour was set.
        self.held.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// All colours that the store holds.
    pub fn known(&self) -> LineColours {
        self.lock().colours.clone()
    }

    /// Takes in the colours of one answer of the routing service: each
    /// line of `newer` gets its colour there, in place of the one that the
    /// store held, so the store follows a colour that the service changes.
    ///
    /// Returns all colours that the store holds after that, and an error
    /// when the file could not be written.  The colours are then held all
    /// the same while the server runs, and the next call writes the file
    /// again.
    pub async fn learn(self: &Arc<Self>, newer: LineColours) -> (LineColours, Result<(), String>) {
        let store = self.clone();
        // Writing a file can take a while, and other requests are answered
        // meanwhile.
        match tokio::task::spawn_blocking(move || store.take_in(&newer)).await {
            Ok(taken) => taken,
            Err(error) => (
                self.known(),
                Err(format!("the colours were not taken in: {error}")),
            ),
        }
    }

    fn take_in(&self, newer: &LineColours) -> (LineColours, Result<(), String>) {
        // The file is written before the next answer's colours are taken
        // in, so that it holds what the store holds.
        let mut held = self.lock();
        let changed = held.colours.take_in(newer);
        let saved = match &self.file {
            Some(file) if changed || held.unwritten => {
                let written = write(file, &held.colours);
                held.unwritten = written.is_err();
                written.map_err(|error| format!("the file cannot be written: {error}"))
            }
            _ => Ok(()),
        };
        (held.colours.clone(), saved)
    }
}
