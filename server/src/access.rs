//! The limit on who may use the server: a token that each request carries.

use std::ffi::OsString;

use axum::http::HeaderValue;

/// How a request names the token: `Authorization: Bearer <token>`.
const SCHEME: &[u8] = b"Bearer ";

/// The token that a request must carry.
// Not `Debug`: the token must not be printed.
pub struct AccessToken(String);

impl AccessToken {
    /// Refuses a token that a request's header cannot carry.
    pub fn new(token: String) -> Result<Self, &'static str> {
        if token.is_empty() {
            return Err("the token is empty");
        }
        if !token.bytes().all(|byte| byte.is_ascii_graphic()) {
            return Err("the token holds a space or a character that is not ASCII");
        }
        Ok(Self(token))
    }

    /// The token from the file that `token_file` names.  `token_file` is the
    /// value of the server's setting, and `None` when the setting is absent:
    /// the server then has no limit.  A setting that is there and empty is
    /// an error, so that a mistake in the server's start does not remove
    /// the limit.
    pub fn from_setting(token_file: Option<OsString>) -> Result<Option<Self>, String> {
        let Some(token_file) = token_file else {
            return Ok(None);
        };
        if token_file.is_empty() {
            return Err("it is set and names no file".to_string());
        }
        let token = std::fs::read_to_string(&token_file)
            .map_err(|error| format!("the file cannot be read: {error}"))?;
        Self::new(token.trim().to_string())
            .map(Some)
            .map_err(str::to_string)
    }

    /// Whether `authorization`, the `Authorization` header of a request,
    /// carries this token.
    pub fn admits(&self, authorization: Option<&HeaderValue>) -> bool {
        let Some(value) = authorization else {
            return false;
        };
        let Some((scheme, sent)) = value.as_bytes().split_at_checked(SCHEME.len()) else {
            return false;
        };
        scheme.eq_ignore_ascii_case(SCHEME) && same_bytes(sent, self.0.as_bytes())
    }
}

/// Whether `a` and `b` are equal.  Every byte is compared, so the time
/// taken does not show how much of a wrong token is right.
fn same_bytes(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len()
        && a.iter()
            .zip(b)
            .fold(0, |differing, (a, b)| differing | (a ^ b))
            == 0
}

#[cfg(test)]
mod tests {
    use super::*;

    fn admits(token: &str, authorization: &str) -> bool {
        let token = AccessToken::new(token.to_string()).unwrap();
        token.admits(Some(&HeaderValue::from_str(authorization).unwrap()))
    }

    #[test]
    fn admits_a_request_with_the_token() {
        assert!(admits("s3cret-Token", "Bearer s3cret-Token"));
        // The scheme's name is not case-sensitive.
        assert!(admits("s3cret-Token", "bearer s3cret-Token"));
    }

    #[test]
    fn refuses_a_request_without_the_header() {
        let token = AccessToken::new("s3cret-Token".to_string()).unwrap();
        assert!(!token.admits(None));
    }

    #[test]
    fn refuses_another_token() {
        for authorization in [
            "Bearer s3cret-Toke",
            "Bearer s3cret-Token1",
            "Bearer S3cret-Token",
            "Bearer s3cret-Tokex",
            "Bearer x3cret-Token",
            "Bearer  s3cret-Token",
            "Bearer s3cret-Token ",
            "Bearer ",
            "Bearer",
            "",
        ] {
            assert!(!admits("s3cret-Token", authorization), "{authorization:?}");
        }
    }

    #[test]
    fn refuses_the_token_under_another_scheme() {
        assert!(!admits("s3cret-Token", "s3cret-Token"));
        assert!(!admits("s3cret-Token", "Basic s3cret-Token"));
        assert!(!admits("s3cret-Token", "Bearers3cret-Token"));
        // As long as `Bearer` and its space, so the rest is the token.
        assert!(!admits("s3cret-Token", "Basic  s3cret-Token"));
        assert!(!admits("s3cret-Token", "Bearer_s3cret-Token"));
    }

    /// The path of a new file in the system's temporary directory that
    /// holds `text`.
    fn file_with(name: &str, text: &str) -> OsString {
        let name = format!("departsync-access-{}-{name}", std::process::id());
        let path = std::env::temp_dir().join(name);
        std::fs::write(&path, text).unwrap();
        path.into_os_string()
    }

    #[test]
    fn without_the_setting_there_is_no_limit() {
        assert!(AccessToken::from_setting(None).unwrap().is_none());
    }

    #[test]
    fn the_setting_names_the_file_with_the_token() {
        // A line break at the end, as an editor leaves it.
        for (name, text) in [("lf", "s3cret-Token\n"), ("crlf", "s3cret-Token\r\n")] {
            let path = file_with(name, text);
            let token = AccessToken::from_setting(Some(path.clone()))
                .unwrap()
                .unwrap();
            std::fs::remove_file(path).unwrap();
            assert!(token.admits(Some(&HeaderValue::from_static("Bearer s3cret-Token"))));
        }
    }

    #[test]
    fn a_setting_that_gives_no_token_is_an_error_and_not_a_server_without_a_limit() {
        // The setting is there and empty.
        assert!(AccessToken::from_setting(Some(OsString::new())).is_err());

        let missing = file_with("missing", "");
        std::fs::remove_file(&missing).unwrap();
        assert!(AccessToken::from_setting(Some(missing)).is_err());

        for (name, text) in [("empty", ""), ("blank", " \n"), ("two", "s3cret\nToken\n")] {
            let path = file_with(name, text);
            let token = AccessToken::from_setting(Some(path.clone()));
            std::fs::remove_file(path).unwrap();
            assert!(token.is_err(), "{text:?}");
        }
    }

    #[test]
    fn a_token_that_a_header_cannot_carry_is_refused() {
        for token in ["", "two words", "line\nbreak", "tab\t", "caf\u{e9}"] {
            assert!(AccessToken::new(token.to_string()).is_err(), "{token:?}");
        }
        assert!(AccessToken::new("s3cret-Token+/=._~".to_string()).is_ok());
    }
}
