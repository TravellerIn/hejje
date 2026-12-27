# Backups, sync and desktop: where the work is

Branch `sync-v2`. `main` was at `f38dc31` when it began (the commit to go back to).

## Done
- Baseline on `f38dc31`: `assembleDebug`, 579 tests (1 skipped, 0 failed) and lint (0 errors) pass, 38 min on a busy laptop.
- Design: `docs/architecture/sync.md`.

## Next
See the list at the end of this file; it is kept up to date.

## How to go on
- `export ANDROID_HOME=$HOME/Android/Sdk`
- App: `./gradlew :app:testDebugUnitTest --tests '*PhoneSyncTest' --tests '*SafeDbTest'`; one random order: `-Dhejje.seed=7`.
- Desktop: `cd desktop && ./gradlew test run`.
- Never touch the real backup repository or a phone. All tests use `FakeGithub`.
