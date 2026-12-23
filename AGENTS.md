# AGENTS.md

Instructions for AI agents working in this repository.

## Project

departsync is an app for an Android (Wear OS) watch.  It is at the
setup stage: no language, layout, build or test commands are chosen
yet.  Add them to this file when they exist.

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
