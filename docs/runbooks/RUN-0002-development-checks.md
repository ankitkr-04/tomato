---
id: RUN-0002
title: Formatting, linting and Git hooks
type: runbook
status: approved
visibility: public
summary: Which checks run before a commit and before a push, how to enable them, and why these tools were chosen.
code: [.githooks, build.gradle, gradle.properties]
tests: [src/test/java/com/indiaai/tomato/ConfigurationFilesTests.java]
related: [ADR-0010, RUN-0001]
supersedes: []
superseded_by: []
---

# Purpose and prerequisites

No commit contains wrongly formatted code, compiler warnings or known bug patterns, and no push contains a failing test. Requires the JDK of ADR-0010. The tests also need Docker, because they start their own PostgreSQL 19.

# Steps

Once per clone: `git config core.hooksPath .githooks`

| When | What runs | Command to run it by hand |
|---|---|---|
| `git commit` | Refuses private files and private keys. If code, SQL or build files are staged: formatting, compiler warnings as errors, Error Prone, unknown or invalid settings in the YAML files. A changed `docker-compose.yml` is checked by Docker Compose | `./gradlew spotlessCheck testClasses fastTest` |
| `git push` | Everything above and all tests, on the newest commit of each pushed branch | `./gradlew check` |

Fix formatting with `./gradlew spotlessApply`.

# Verification

Stage a Java file with wrong indentation and commit: the commit is refused.

# Diagnostics

Both hooks check a copy of the staged or pushed files in `.git/checked-tree`, not the working folder. An unstaged fix therefore cannot hide an error in the commit. The build output there is kept, so later checks are faster.

# Rollback and recovery

`git config --unset core.hooksPath` turns the hooks off. `.git/checked-tree` can be deleted at any time.

# Troubleshooting

- "Push refused" although the code is right: check that Docker is running.
- `docker-compose.yml` is not formatted automatically. A PostgreSQL log setting in it ends with a space that must stay.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| google-java-format 2.0 | palantir-java-format 2.103 | Nicer line breaks in long call chains | Fails on Java 27: it uses a compiler class that was removed (`EndPosTable`) | A version supports Java 27 |
| Error Prone and `-Xlint` with `-Werror` | Checkstyle, PMD | Many style rules | Spotless settles the style; Error Prone finds real bugs while compiling, without a second analysis | A rule is needed that Error Prone lacks |
| The commit hook refuses wrong formatting | The hook repairs the files and commits them | No second attempt | The commit would contain text that nobody looked at, and staging a repaired file again would also commit edits in it that were left out on purpose | Refusals happen often enough to cost time |
| Tests before a push | All tests before every commit | Earliest warning | Starting PostgreSQL and the application each time would tempt people to skip the hook | The suite takes only a few seconds |
| Check a copy of the staged files | Check the working folder | Simpler script | Unstaged edits could hide an error | No reason expected |
| Check a copy of the staged files | Stash unstaged edits during the check | No second folder | An interrupted hook could leave work in the stash | No reason expected |
| A test that compares every setting with Spring's own list | A YAML linter | Also checks style | It cannot know that a setting is misspelled or a value does not exist, which Spring ignores or reports only at startup | No reason expected |
| Plain shell scripts in `.githooks` | Husky, pre-commit framework, Lefthook | Ready-made features | Each needs another tool or runtime for two short scripts | Hooks for several languages |

# History

- 2026-12-23: drafted. Not approved.
- 2026-12-23: corrected: the push hook tests the newest commit of a branch, not every commit in it.
- 2026-12-24: approved by the owner.
