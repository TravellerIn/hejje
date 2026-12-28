# Backups, sync and desktop: where the work is

Branch `sync-v2`. `main` was at `f38dc31` when it began (the commit to go back to).

## Done
- Baseline on `f38dc31`: `assembleDebug`, 579 tests (1 skipped, 0 failed) and lint (0 errors).
- Design, reasons and measurements: `docs/architecture/sync.md`.
- Phones: format 2, restore into a copy, checked upgrades, GitHub page. Tests: `PhoneSyncTest`, `RestoreTest`, `SafeDbTest`, `ContentTest`, `ScaleTest`.
- Desktop: the phone's own pages (branch `desktop-like-android`), tests that click through them (`ClickTest`), pictures, app folder, menu entry (`desktop/install.sh`).
- Desktop, laid out for a large window: the phone's maps over MapLibre Native, Compared to usual, wildlife, segments, Ask Engine.
- Android 8 emulator, made-up drives: version 11 to 12, the page after a failed upgrade, back to the old app.
- What random orders found and was fixed: an edit could lose to the one it replaced when the phone's clock was set back; half of a
  split trip could be taken for a second recording.

## Next
- A real phone, a real car, the real repository: nothing of this ran there yet. `docs/MORNING_REPORT.md` has the order.
- An RPM: `rpmbuild` is missing on this laptop (`sudo dnf install rpm-build`, then `./gradlew packageRpm` in `desktop/`).

## How to go on
- `export ANDROID_HOME=$HOME/Android/Sdk`
- App: `./gradlew :app:testDebugUnitTest --tests '*PhoneSyncTest'`; one random order: `-Dhejje.seed=7`; many: `-Dhejje.seeds=400`.
- Size: `--tests '*ScaleTest' -Dhejje.scale=4400`; the same in `desktop/` with `--tests '*DeskScaleTest'`.
- Desktop: `cd desktop && ./gradlew test run`.
- Never touch the real backup repository or a phone in tests: they use `FakeGithub`.
