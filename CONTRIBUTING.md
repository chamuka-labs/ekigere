# Contributing to Ekigere

This app records where people live and work. The repository is public, and GitHub keeps every commit ever pushed, so private data must be stopped before it leaves your machine.

## Before your first commit
1. Run `./scripts/install-hooks.sh`. It checks commits, messages and pushes.
2. Write your private list in `~/.config/ekigere/denylist`, one extended regular expression per line: names of people, farms, villages and companies, device serial numbers, and the first digits of your real coordinates. Letter case is ignored. The file stays on your machine.

Never use `--no-verify`.

## What may never be committed
- Real coordinates, tracks, outlines, land packs or anything the app exported
- Photos or recordings from the field, and **screenshots that show a real map**
- Names of real people, villages or farms, private addresses, phone numbers and serial numbers
- Keys, tokens, passwords, keystores and built APKs

Test data is invented. Made-up places sit in the sea near latitude 0, longitude 0 (for example `0.5, 0.7`), which the check allows.

## What the checks do

| Where | What is checked |
| --- | --- |
| `pre-commit`, `commit-msg`, `pre-push` | `scripts/personal-data-scan.sh` with the public baseline and your private list |
| CI | the baseline on all files and new commits, gitleaks, and the guard's own tests |
| CI, workflows | actionlint and zizmor on the workflows, and the tests of the signing scripts |
| CI, private list | each pull request against the maintainers' list, run from `main` so a pull request cannot change it |

The private list check also reads the pull request's title, branch name and description, including hidden comments, so leave names and account logins out of all three. Editing the text does not run the check again; the next push does.

The checks cannot recognise a name that is on no list. Read your own diff before you push.

If something private was pushed, tell a maintainer at once through the Security tab. Do not open an issue that repeats it.

## Flow
1. Branch from `main` and make one focused change with its tests.
2. Run `./gradlew :app:testDebugUnitTest :app:assembleDebug`.
3. Open a pull request that says what changed, why, and how you checked it.

## Releases
Every change on `main` is built, signed and published as a pre-release by `release.yml`. The build has no access to the key, and the job that holds the key runs no build code. After a build was tried in the field, a maintainer runs the **Promote** workflow with its tag, and that same file becomes the stable release. To start a new version, change `ekigere.version` in `gradle.properties`.

An installed app updates itself in Settings, from version 0.3.0 on. A device can also be updated over USB:
```bash
scripts/install-release.sh --serial SERIAL            # the stable release; --newest for the last build of main
```
It checks the checksum, where GitHub built the file and the signing key before it installs.

Stored event names (`@SerialName` in `core/Model.kt`) never change, because old records must always open. New fields need a default.

Code and documentation are accepted under the MIT License, synthetic fixtures under CC0-1.0.
