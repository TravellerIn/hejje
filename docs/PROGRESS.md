# Backups, sync and desktop: where the work is

`main` was at `f38dc31` when it began (the commit to go back to). Backups and sync came to `main` from `sync-v2`, up to `aa95d32`;
the desktop's phone pages and large-window layout are the commits after that, from `desktop-like-android`.

## Done
- Baseline on `f38dc31`: `assembleDebug`, 579 tests (1 skipped, 0 failed) and lint (0 errors).
- Design, reasons and measurements: `docs/architecture/sync.md`.
- Phones: format 2, restore into a copy, checked upgrades, GitHub page. Tests: `PhoneSyncTest`, `RestoreTest`, `SafeDbTest`, `ContentTest`, `ScaleTest`.
- Desktop: the phone's own pages, tests that click through them (`ClickTest`), pictures, app folder, menu entry (`desktop/install.sh`).
- Desktop, laid out for a large window: the phone's maps over MapLibre Native, Compared to usual, wildlife, segments, Ask Engine.
- Android 8 emulator, made-up drives: version 11 to 12, the page after a failed upgrade, back to the old app.
- What random orders found and was fixed: an edit could lose to the one it replaced when the phone's clock was set back; half of a
  split trip could be taken for a second recording.

## Next
- A real phone, a real car, the real repository: nothing of this ran there yet. `docs/MORNING_REPORT.md` has the order.
- An RPM: `rpmbuild` is missing on this laptop (`sudo dnf install rpm-build`, then `./gradlew packageRpm` in `desktop/`).

- Desktop: click through it by hand in a real window, and sync it with the real repository; only made-up drives and a copied library were tried.
- Test release `1.51.0-auto` was built before the desktop's new layout. The phone app has changed only in small hooks since.

## How to go on
- In the cloud or on a machine without a graphics chip, add `-Dhejje.map=off` to the desktop tests.
- `export ANDROID_HOME=$HOME/Android/Sdk`
- App: `./gradlew :app:testDebugUnitTest --tests '*PhoneSyncTest'`; one random order: `-Dhejje.seed=7`; many: `-Dhejje.seeds=400`.
- Size: `--tests '*ScaleTest' -Dhejje.scale=4400`; the same in `desktop/` with `--tests '*DeskScaleTest'`.
- Desktop: `cd desktop && ./gradlew test run`.
- Never touch the real backup repository or a phone in tests: they use `FakeGithub`.
