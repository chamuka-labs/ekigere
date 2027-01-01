# Ekigere

Offline Android app (Kotlin, Compose) that records real places. Public repository.

- Read CONTRIBUTING.md first: no real places, names, photos, screenshots of real maps or device serials, in code, tests, commits or pull requests. Made-up places sit near 0, 0.
- Run `scripts/install-hooks.sh` in a fresh clone. Never use `--no-verify`.
- Stored event names (`@SerialName`) never change. An area is stored as `paddock_*`, its first name.
- Records are append-only. Show what is not known; never fill a gap with a guess.
- No INTERNET permission, no Google services.
- Red is for AVOID only. Colours live in `ui/Palette.kt`.
- No em dashes in docs or UI text.
- Checks: `./gradlew :app:testDebugUnitTest :app:assembleDebug` and `bash scripts/personal-data-test.sh`.
