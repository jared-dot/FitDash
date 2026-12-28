# Your data

Everything is on your phone, in one database (`workouts.db`) and a few settings files. FitDash has no server, so there's no copy anywhere else unless you make one.

## Backup and restore

Settings, **Backup & Export**.

- **Back up** writes one JSON file to a place you choose: workouts, food, recipes, plans, trackers, medication, programs, measurements and settings.
- **Restore** replaces what's in the app with the file. Either all of it is restored or none of it.
- Left out on purpose: API keys, the Google sign-in, meal photos and progress photos. Set the keys up again on a new phone.
- Backups from earlier versions still work. What they don't have yet stays empty.

Workouts can also be exported as a FitNotes CSV file, and any report as CSV.

## Updating

An update installs over the version you have and keeps everything. When a newer version changes the database, the old data is brought along the first time it opens. Going back to an older version isn't possible without uninstalling, so make a backup first if you want to.

## Database versions

| Version | App | What changed |
| --- | --- | --- |
| 13 | 1.1.0 | New tables for trackers, daily readings, medication, fasts, progress photos, programs, meal plans and the shopping list. New columns for nutrients, ingredients, allergens, photo groups, effort, warm-ups, rep ranges, recipe details and activity details |
| 12 | 1.0.6 | Serving units |
| 1 to 11 | 0.1 to 1.0.5 | Workouts, routines, body scans, food, meal photos, bones and leftovers |

Version 13 only adds. No table is rebuilt and no row is changed, so nothing you logged before is touched.

### For developers

- Entities are in `Data.kt`, `Food.kt`, `Drafts.kt`, `SyncData.kt` and `Track.kt`. Migrations are at the end of `Data.kt`.
- A migration is written to run safely on data that already has some of its columns (`addMissing`), because test builds have existed in between.
- To add a table: write the entity, its `CREATE TABLE` in a new migration, raise the version and `READS_UP_TO`, and add it to `newer` in `Backup.kt`. `PlacesTest` opens an old database and compares the result with what Room expects.
- Tracked numbers don't need a table of their own. A value a day is a `DailyMetric` with a date and a kind, and anything with a time is a `Tracked`.
