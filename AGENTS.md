# AGENTS.md

Instructions for AI agents working in this repository.

## Project

departsync is an app for an Android (Wear OS) watch.  It shows the
transit departures at a stop.  The tree holds one directory for each
program and `docs/` for the requirements and design decisions.

- `server/`: the departsync server, in Rust.  It answers the watch
  app's requests.  `server/README.md` describes its calls and
  settings.
- `watch/`: the watch app, in Kotlin with Jetpack Compose.
  `watch/README.md` describes the dial, the build and the code.

## Server: build and test

Run these in `server/`:

- `cargo build`
- `cargo test` runs the whole suite.  It needs no network: the tests
  read the saved feeds in `server/tests/data/` and build small
  timetables from the rows in `server/tests/common/`.
- Before handing off a change: `cargo fmt`, and
  `cargo clippy --all-targets -- -D warnings`.

## Watch app: build and test

Run these in `watch/`.  The build needs a JDK that includes the
compiler, and the Android SDK; `watch/README.md` says how to name
them to the build.

- `./gradlew :app:assembleDebug`
- `./gradlew :app:testDebugUnitTest` runs the whole suite.  It needs
  no watch and no emulator: the tests run on the build machine.
- Before handing off a change: `./gradlew :app:lintDebug`.
- `./gradlew :app:installDebug` installs the app on a watch that is
  connected over adb.
- `watch/local-targets.json` holds a developer's own targets for the
  app.  Git ignores it.  Do not copy its stops into a tracked file.

## Who you work for

- You work for the contributor who started the session.  That person
  reviews what you produce and is the author of the change.
- Do not commit, tag, push, or open issues or pull requests unless
  that contributor has told you to.  The default is to stage the
  change and give them a commit title and description.
- A contributor may keep personal instructions in `CLAUDE.local.md`
  or their tool's equivalent.  Those files are not tracked.  They add
  to this file, and a stricter personal rule takes precedence.

## Private data

Keep private data out of everything that is tracked or pushed:
credentials, signing keys and keystores, API keys, hostnames and
addresses of private machines, device serial numbers, personal
details, paths in a home directory.

## Commit messages

- The title says what changed.  The description says why the change
  is correct.
- No testing notes, no roadmap, no account of how the change came
  about.
- No attribution trailers (`Co-Authored-By`, `Generated-with` and the
  like).

## Writing

- Plain declarative sentences in code comments, documentation and
  commit messages.  State what the thing does and the concrete
  reason.  No sales language, slogans or superlatives.
- A comment states a constraint the code cannot show.
- Match the formatting of the file you are editing; `.editorconfig`
  holds the defaults.
- Update the README when a change affects what it says.
