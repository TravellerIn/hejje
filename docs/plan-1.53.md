# Plan for 1.53.0

Agreed on 30 December 2026. **Nothing here is built yet** except the engine voice warnings.
Order: choose the design, build, test, merge, release.

## Moments
- One tap (recording notification, live map, widget) keeps the place and time; details can come later. A stop on the timeline can be marked too.
- Kinds: Food, Tea or coffee, Fuel, View, Car trouble, Road blocked, Other. The word "Noise" is not used.
- "Other" asks for a name; that name is a kind of its own from then on.
- Moments has its own page with search, filters and a map. Private, backed up, synced, never in anything shared but the user's own trip PDF.
- Stop reminders go: the question after parking, "How was it?", the reminders near a place, the bell, the setting. They get a headstone.
- Animal sightings stay separate.

## Exports
- Trip PDF: a real map, always light, with roads, names, land and the route. Without internet and without the area saved: the plain route, and it says so.
- Logbook: any from date to any to date, vehicle, tag; PDF or CSV. No signature and no "approved by".
- Purpose is the trip's note, "–" without one. Trips with missing GPS are marked.

## Trip page
- The map of the whole trip follows the device's theme. Only a chosen part (Day 1, Night 1...) takes the light and weather it had.
- Standing still: Bluetooth connected, not moving. Parked: the time between two recordings of a joined trip, such as a night. The word "Rest" is not used.
- The six figures stay in three columns. Driving time and parked time are one of them, with a slash ("Time / parked: 14 h / 46 h"), as average / top RPM is shown. They are never added up. Without parked time it is only "Time".
- Today "Total time" does count the parked time; that changes everywhere it is shown or compared. Recordings are not touched, the figures are worked out from them.

## Moving to the new version
- The database is copied and checked before the upgrade (`SafeDb`) and compared after it. The upgrade only adds.
- Every saved food, coffee and other stop shows as a moment and keeps its name on trips. The user's own words for "Other" become kinds.
- Old reminder choices stay in the database, unused. Older backups open.
- The owner updates every device to the latest version, so nothing new is built for phones on an older one. The safeguards already there stay, for the time between updating the first device and the last.
- Tested from every older database version, also cut off halfway, comparing every trip, recording, note, tag, place and sighting.
- The new design changes screens only; settings keep their values.

## Pause and Resume, for drives started by hand (asked for on 30 December)
- While recording a drive that was started by hand: a Pause button on the live page, the recording card and the notification; while paused it says Resume. The words are Pause and Resume, never "break".
- The time paused is parked time ("Time / parked"), never standing still.
- With the vehicle's Bluetooth connected nothing is needed: engine off ends the part, as today. No button then.
- A forgotten Resume must not lose a way driven: positions are recorded all the same, and the pause ends by itself where the vehicle moved off.
