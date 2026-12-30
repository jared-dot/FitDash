# Your data

Everything is on your phone, in one database (`workouts.db`) and a few settings files. FitDash has no server, so there's no copy anywhere else unless you make one or turn on Google Drive backup.

## Backup and restore

Settings, **Backup & Sync**.

- **Back Up** writes one JSON file to a place you choose: workouts, food, recipes, plans, trackers, medication, programs, measurements and settings.
- **Restore** replaces what's in the app with the file. Either all of it is restored or none of it.
- Left out on purpose: API keys, the Google sign-in, meal photos and progress photos. Set the keys up again on a new phone.
- Backups from earlier versions still work. What they don't have yet stays empty.

Workouts can also be exported and imported as CSV, in a form that FitNotes reads and writes as well. Any report can be exported as CSV.

## Google Drive

Optional, and off until you sign in. A compressed copy of the same backup goes into a hidden folder of your own Google Drive, right after signing in and then a few minutes after you change something. Only FitDash can open that folder, and it can't see your other files.

- When a phone and Drive both have data of their own, nothing is replaced until you choose. You see both sides, with their last change and how much is in them.
- An empty phone is offered the backup with one tap. A restore can be undone.
- A backup made by a later version is left alone.
- Google encrypts the file on the way and in Drive. It isn't end-to-end encrypted. API keys, sign-ins and photos are never in it.
- Removing FitDash under Google Drive's settings deletes the backup for good.

It takes a client ID of your own. [GOOGLE_DRIVE_SETUP.md](../GOOGLE_DRIVE_SETUP.md) has the steps.

## Updating

An update installs over the version you have and keeps everything. When a newer version changes the database, the old data is brought along the first time it opens. Going back to an older version isn't possible without uninstalling, so make a backup first if you want to.

Version 1.1.1 couldn't bring data along from 1.0.7 and older, and closed instead. Nothing was lost: the step is undone as a whole when it fails. Installing 1.1.2 or later over it opens everything as it was.

If the file itself is damaged, Android would delete it and start with an empty one. FitDash keeps a copy first (`damaged-workouts.db`), which you can save under Settings, Updates & Setup, **Crash Log**.

## Database versions

| Version | App | What changed |
| --- | --- | --- |
| 14 | 1.1.1 | New tables for the muscles you set and for alarms. New columns for deleted exercises, meals made of several foods, foods compared with their package, and estimated ingredients |
| 13 | 1.1.0 | New tables for trackers, daily readings, medication, fasts, progress photos, programs, meal plans and the shopping list. New columns for nutrients, ingredients, allergens, photo groups, effort, warm-ups, rep ranges, recipe details and activity details |
| 12 | 1.0.6 | Serving units |
| 1 to 11 | 0.1 to 1.0.5 | Workouts, routines, body scans, food, meal photos, bones and leftovers |

Versions 13 and 14 only add. No table is rebuilt and no row is changed, so nothing you logged before is touched. The meal plan of 1.1.0 is no longer shown, but what you planned is still in the database and in backups.

### For developers

- Entities are in `Data.kt`, `Food.kt`, `Drafts.kt`, `SyncData.kt`, `Track.kt` and `WakeAlarms.kt`. Migrations are at the end of `Data.kt`.
- A migration is written to run safely on data that already has some of its columns (`addMissing`), because test builds have existed in between.
- To add a table: write the entity, its `CREATE TABLE` in a new migration, raise the version and `READS_UP_TO`, and add it to `newer` in `Backup.kt`. `PlacesTest` opens an old database and compares the result with what Room expects.
- Tracked numbers don't need a table of their own. A value a day is a `DailyMetric` with a date and a kind, and anything with a time is a `Tracked`.
