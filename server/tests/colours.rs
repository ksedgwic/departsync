//! The colours of the lines that the server keeps, in memory and in a file.

use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use departsync_server::colours::{ColourStore, LineColours, checked_colour};

/// The colours of `lines`, each an agency's code, a line's id and a colour.
fn colours(lines: &[(&str, &str, &str)]) -> LineColours {
    let mut colours = LineColours::default();
    for (agency, line, colour) in lines {
        colours.set(agency, line, colour);
    }
    colours
}

/// A new directory for the files of the test `test`.  It is in the
/// directory that cargo gives the tests of a build, so what a failed test
/// leaves is removed by the next run of that build.
fn directory(test: &str) -> PathBuf {
    let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("colours-{test}"));
    let _ = std::fs::remove_dir_all(&directory);
    std::fs::create_dir(&directory).unwrap();
    directory
}

fn error_of(opened: Result<ColourStore, String>) -> String {
    match opened {
        Ok(_) => panic!("the store was opened"),
        Err(error) => error,
    }
}

#[test]
fn a_colour_is_a_number_sign_and_six_digits() {
    assert_eq!(checked_colour("#87D2DF").as_deref(), Some("#87d2df"));
    assert_eq!(checked_colour("#000000").as_deref(), Some("#000000"));
    for not_a_colour in [
        "", "#", "87d2df", "#87d2d", "#87d2df0", "#87d2dg", "red", " #87d2df",
    ] {
        assert_eq!(checked_colour(not_a_colour), None, "{not_a_colour:?}");
    }
}

#[tokio::test]
async fn a_newer_colour_takes_the_place_of_the_kept_one() {
    let store = Arc::new(ColourStore::in_memory());
    assert_eq!(store.known(), LineColours::default());

    let first = colours(&[("AC", "12", "#87d2df"), ("AC", "72", "#249870")]);
    let (known, kept) = store.learn(first.clone()).await;
    assert_eq!(kept, Ok(()));
    assert_eq!(known, first);

    // The newer answer has another colour for line 72, it does not name
    // line 12, and it names a line of another agency with the id 12.
    let newer = colours(&[("AC", "72", "#aa3366"), ("BA", "12", "#f20000")]);
    let (known, kept) = store.learn(newer).await;
    let expected = colours(&[
        ("AC", "12", "#87d2df"),
        ("AC", "72", "#aa3366"),
        ("BA", "12", "#f20000"),
    ]);
    assert_eq!(kept, Ok(()));
    assert_eq!(known, expected);
    assert_eq!(store.known(), expected);
    assert_eq!(known.of("AC", "72"), Some("#aa3366"));
    assert_eq!(known.of("AC", "51A"), None);
    assert_eq!(known.of("OT", "12"), None);
}

#[tokio::test]
async fn the_colours_are_kept_in_the_file_over_a_restart() {
    let directory = directory("restart");
    let file = directory.join("line-colours.json");

    // The file is there from the start, also before any colour is known.
    let store = Arc::new(ColourStore::open(file.clone()).unwrap());
    assert_eq!(std::fs::read_to_string(&file).unwrap(), "{}\n");

    let (_, kept) = store
        .learn(colours(&[
            ("BA", "Red-N", "#f20000"),
            ("AC", "72", "#249870"),
        ]))
        .await;
    assert_eq!(kept, Ok(()));
    let (_, kept) = store.learn(colours(&[("AC", "12", "#87d2df")])).await;
    assert_eq!(kept, Ok(()));
    assert_eq!(
        std::fs::read_to_string(&file).unwrap(),
        "{\n  \"AC\": {\n    \"12\": \"#87d2df\",\n    \"72\": \"#249870\"\n  },\n  \
         \"BA\": {\n    \"Red-N\": \"#f20000\"\n  }\n}\n"
    );

    // A server that starts later has the colours, and it follows a newer
    // one.  The server before it was stopped while it wrote the second
    // file.
    std::fs::write(directory.join("line-colours.json.new"), "{\n  \"AC\": {").unwrap();
    let later = Arc::new(ColourStore::open(file.clone()).unwrap());
    assert_eq!(later.known(), store.known());
    let (known, kept) = later.learn(colours(&[("AC", "72", "#aa3366")])).await;
    assert_eq!(kept, Ok(()));
    assert_eq!(known.of("AC", "72"), Some("#aa3366"));
    assert_eq!(known.of("AC", "12"), Some("#87d2df"));
    let last = ColourStore::open(file).unwrap();
    assert_eq!(last.known(), known);

    // Only the file is left in the directory.
    let names: Vec<_> = std::fs::read_dir(&directory)
        .unwrap()
        .map(|entry| entry.unwrap().file_name())
        .collect();
    assert_eq!(names, ["line-colours.json"]);
    std::fs::remove_dir_all(&directory).unwrap();
}

#[tokio::test]
async fn the_file_is_written_only_when_a_colour_changes() {
    let directory = directory("change");
    let file = directory.join("line-colours.json");
    let store = Arc::new(ColourStore::open(file.clone()).unwrap());
    let first = colours(&[("AC", "12", "#87d2df")]);
    assert_eq!(store.learn(first.clone()).await.1, Ok(()));

    // The mark stays while the answers bring nothing new.
    std::fs::write(&file, "a mark").unwrap();
    assert_eq!(store.learn(first).await.1, Ok(()));
    assert_eq!(store.learn(LineColours::default()).await.1, Ok(()));
    assert_eq!(std::fs::read_to_string(&file).unwrap(), "a mark");

    assert_eq!(
        store.learn(colours(&[("AC", "12", "#aa3366")])).await.1,
        Ok(())
    );
    assert_eq!(
        std::fs::read_to_string(&file).unwrap(),
        "{\n  \"AC\": {\n    \"12\": \"#aa3366\"\n  }\n}\n"
    );
    std::fs::remove_dir_all(&directory).unwrap();
}

/// Answers that come at the same time are taken in one after the other.
#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn the_file_holds_the_colours_of_answers_that_come_together() {
    let directory = directory("together");
    let file = directory.join("line-colours.json");
    let store = Arc::new(ColourStore::open(file.clone()).unwrap());

    let mut expected = LineColours::default();
    let mut answers = Vec::new();
    for line in 0..40 {
        let (line, colour) = (line.to_string(), format!("#0000{line:02x}"));
        expected.set("AC", &line, &colour);
        let store = store.clone();
        answers.push(tokio::spawn(async move {
            store.learn(colours(&[("AC", &line, &colour)])).await.1
        }));
    }
    for answer in answers {
        assert_eq!(answer.await.unwrap(), Ok(()));
    }

    assert_eq!(store.known(), expected);
    assert_eq!(ColourStore::open(file).unwrap().known(), expected);
    std::fs::remove_dir_all(&directory).unwrap();
}

#[test]
fn a_file_without_text_holds_no_colours() {
    let directory = directory("empty");
    let file = directory.join("line-colours.json");
    for text in ["", "\n"] {
        std::fs::write(&file, text).unwrap();
        let store = ColourStore::open(file.clone()).unwrap();
        assert_eq!(store.known(), LineColours::default());
        assert_eq!(std::fs::read_to_string(&file).unwrap(), "{}\n");
    }
    std::fs::remove_dir_all(&directory).unwrap();
}

#[test]
fn a_colour_of_the_file_is_read_in_small_letters() {
    let directory = directory("letters");
    let file = directory.join("line-colours.json");
    std::fs::write(&file, r##"{"AC": {"12": "#87D2DF"}, "BA": {}}"##).unwrap();

    let store = ColourStore::open(file.clone()).unwrap();
    assert_eq!(store.known(), colours(&[("AC", "12", "#87d2df")]));
    assert_eq!(
        std::fs::read_to_string(&file).unwrap(),
        "{\n  \"AC\": {\n    \"12\": \"#87d2df\"\n  }\n}\n"
    );
    std::fs::remove_dir_all(&directory).unwrap();
}

#[test]
fn a_file_that_does_not_hold_colours_is_an_error_and_is_left_as_it_is() {
    let directory = directory("content");
    let file = directory.join("line-colours.json");
    // The error says where the text stops being line colours, and nothing
    // of what the file holds: the setting can name a file with a key.
    for (text, held) in [
        ("not JSON", "JSON"),
        ("8650123456789012", "8650"),
        ("\"a-key-in-quotes\"", "a-key"),
        (
            "{\"AC\": {\"12\": \"#87d2df\"},\n \"api_key\": \"a-key\"}",
            "a-key",
        ),
        (r##"{"AC": ["#87d2df"]}"##, "87d2df"),
    ] {
        std::fs::write(&file, text).unwrap();
        let told = error_of(ColourStore::open(file.clone()));
        let place = told
            .strip_prefix("the file does not hold line colours: line ")
            .unwrap_or_else(|| panic!("{text:?}: {told}"));
        let numbers: Vec<&str> = place.split(", column ").collect();
        assert_eq!(numbers.len(), 2, "{text:?}: {told}");
        for number in numbers {
            assert!(number.parse::<u32>().is_ok(), "{text:?}: {told}");
        }
        assert!(!told.contains(held), "{text:?}: {told}");
        assert_eq!(std::fs::read_to_string(&file).unwrap(), text);
    }

    let text = r##"{"AC": {"12": "#87d2df", "72": "green"}}"##;
    std::fs::write(&file, text).unwrap();
    assert_eq!(
        error_of(ColourStore::open(file.clone())),
        "a colour in the file is not of the form #rrggbb"
    );
    assert_eq!(std::fs::read_to_string(&file).unwrap(), text);
    std::fs::remove_dir_all(&directory).unwrap();
}

#[test]
fn a_file_that_cannot_be_read_or_written_is_an_error_at_the_start() {
    let directory = directory("place");

    // No such directory.
    let error = error_of(ColourStore::open(directory.join("none/line-colours.json")));
    assert!(error.starts_with("the file cannot be written: "), "{error}");
    // A directory in the place of the file.
    let error = error_of(ColourStore::open(directory.clone()));
    assert!(error.starts_with("the file cannot be read: "), "{error}");
    std::fs::remove_dir_all(&directory).unwrap();
}

#[tokio::test]
async fn a_file_that_cannot_be_written_later_is_told_and_the_colours_are_held() {
    let directory = directory("later");
    let file = directory.join("line-colours.json");
    let store = Arc::new(ColourStore::open(file.clone()).unwrap());
    std::fs::remove_dir_all(&directory).unwrap();

    let newer = colours(&[("AC", "12", "#87d2df")]);
    let (known, kept) = store.learn(newer.clone()).await;
    let error = kept.unwrap_err();
    assert!(error.starts_with("the file cannot be written: "), "{error}");
    assert_eq!(known, newer);
    assert_eq!(store.known(), newer);

    // The next answer changes no colour.  The file is written all the
    // same, because it lacks the colours of the answer before.
    std::fs::create_dir(&directory).unwrap();
    assert_eq!(store.learn(newer.clone()).await, (newer.clone(), Ok(())));
    assert_eq!(ColourStore::open(file.clone()).unwrap().known(), newer);

    // The file has the colours now, so the answer after that leaves it.
    std::fs::write(&file, "a mark").unwrap();
    assert_eq!(store.learn(newer.clone()).await, (newer, Ok(())));
    assert_eq!(std::fs::read_to_string(&file).unwrap(), "a mark");
    std::fs::remove_dir_all(&directory).unwrap();
}

/// The departures call reads the colours for each answer.  It gets them
/// while the file is being written.
#[cfg(unix)]
#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn the_colours_can_be_read_while_the_file_is_written() {
    let directory = directory("slow");
    let file = directory.join("line-colours.json");
    let store = Arc::new(ColourStore::open(file).unwrap());

    // A named pipe in the place of the second file.  The write waits
    // until the other end of the pipe is opened.
    let beside = directory.join("line-colours.json.new");
    let made = std::process::Command::new("mkfifo").arg(&beside).status();
    assert!(made.unwrap().success());

    let newer = colours(&[("AC", "12", "#87d2df")]);
    let learning = {
        let (store, newer) = (store.clone(), newer.clone());
        tokio::spawn(async move { store.learn(newer).await })
    };
    // Another thread reads the colours until it sees the new one.
    let (seen, when_seen) = std::sync::mpsc::channel();
    {
        let (store, newer) = (store.clone(), newer.clone());
        std::thread::spawn(move || {
            while store.known() != newer {
                std::thread::sleep(Duration::from_millis(5));
            }
            let _ = seen.send(());
        });
    }
    let read_in_time = when_seen.recv_timeout(Duration::from_secs(5)).is_ok();
    let still_writing = !learning.is_finished();

    // The write goes on when the pipe is read.
    let text = tokio::task::spawn_blocking(move || std::fs::read_to_string(beside));
    let text = text.await.unwrap().unwrap();
    let (known, _) = tokio::time::timeout(Duration::from_secs(5), learning)
        .await
        .unwrap()
        .unwrap();
    assert!(
        read_in_time,
        "the colours were not read while the file was written"
    );
    assert!(still_writing, "the write did not wait for the pipe");
    assert!(text.contains("#87d2df"), "{text}");
    assert_eq!(known, newer);
    std::fs::remove_dir_all(&directory).unwrap();
}
