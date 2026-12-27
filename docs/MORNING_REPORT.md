# Morning report, 28 December 2026

**1. Pushed to `main`**, because every gate passed and a push there publishes nothing (a release needs a `v*` tag or a manual start).

**2. What works now**
- **Backup:** each phone writes only in its own folder, `hejje-v2/`. Only new data is sent, in one commit, and it counts as done only after checking GitHub. A public repo is refused. Your old `hejje/` folder is only read.
- **Sync:** edits merge field by field, even with wrong phone clocks. Deletions are asked about first. A drive recorded by two phones is kept twice, counted once.
- **Restore and upgrades** work on a checked copy; the previous database is kept until a later start and a verified backup.
- **Desktop app:** trips, filters, map, charts, editing, totals, devices, restore, CSV. Run it: `cd ~/hejje-pilot/hejje/desktop && ./install.sh`, then open Hejje from the menu.

**3. Gates** (laptop numbers, made-up drives; a phone is slower)

| Gate | Result |
|---|---|
| Workflow build commands, all tests | 617 app and 9 desktop tests, 0 failed, 1 skipped (also before); lint 0 errors, 23 warnings (17 before) |
| Existing workflows | unchanged |
| Five years: 4,400 trips per phone | sync, restore and upgrade pass; list 51 ms (target 200), longest trip 34 ms (target 500) |
| Desktop, 3 phones, 13,196 trips | first page 7 ms, longest trip 11 ms |
| Random three-phone sync orders | 400 of 400 end the same |
| Old-format backup restores; desktop syncs with the fake GitHub | pass |
| Secrets or real data in the diff | none found |
| Data-loss review | 5 problems found and fixed. One case has no test: a kill at the moment the old database is being put back |

**4. Not done or not tested**
- **No real phone, car, GitHub or real data.** An Android 8 emulator upgraded 150 made-up drives correctly and went back to the old app. The Android 17 emulator crashes on this laptop.
- Phone speed, battery use, and background runs over days are unmeasured. That no database work runs on the main thread was checked by reading the code.
- The desktop keyring with a real token, and live map pictures, were not tried.
- No RPM: `rpmbuild` is missing (`sudo dnf install rpm-build`).
- A phone still on the old version does not see what updated phones record.
- Two phones that never synced may both have a "vehicle 2"; these become one vehicle.

**5. What you must do, in order**
1. On **each phone**, make a full backup file (Settings → Backup) and copy it to this laptop.
2. Check that your GitHub token is fine-grained: only the backup repo, only Contents (read and write).
3. Install the new version on **one phone only**. Check the trip count and open a few trips.
4. On Wi-Fi, back up from Settings → Backup → GitHub backup. Wait for the "checked" time and nothing waiting.
5. Record a short drive with that phone, and check it arrives.
6. Connect the desktop app and compare the trip count.
7. After a day or two, update the other phones, one at a time.

**6. Rolling back**
- **Code:** before adding other commits, `git revert --no-edit f38dc31..HEAD`, then push. `f38dc31` was `main` before this work.
- **Phones:** the database stays at version 12, so the old app opens it as it is; nothing needs undoing. To go back, install the old version over the new one. If Android refuses, do **not** uninstall before copying the backup file off the phone.
- The old app ignores `hejje-v2/` and goes on with `hejje/`. Its first sync afterwards may ask about differences.
