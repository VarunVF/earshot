# Roadmap

| Phase | Theme | Contents |
|---|---|---|
| 1 | Play | Setup that asks before scanning, folder picker, song list, background and lock screen playback, battery-settings guide. **Done in the first version.** |
| 2 | Organise | Playlists (M3U import and export), albums, artists and folders views, sorting, rescan detection that only offers new files for review. **Done.** |
| 3 | Know your music | Track info screen, general and timestamped notes shown on the seek bar, embedded and .lrc lyrics, smart playlists, backup and restore to one file, embedded cover art. **Done in 0.3.0.** |
| 4 | Practice and polish | Practice mode: named sections, A–B loop, a speed trainer that ramps up, key shift, count-in. Sleep timer, resume for long files, multiple queues, gapless and ReplayGain. **Done in 0.4.0.** |
| 5 | Extras | Stage mode and setlists with foot-pedal control, home screen widget, equaliser, tag editing, listening stats, Android Auto browsing, F-Droid release. **Done in 0.5.0, except being accepted by F-Droid.** |

Every change to the database needs a higher version number and a migration, so updates keep people's notes and playlists. The build saves each version's schema in `app/schemas`, and those files are committed.
