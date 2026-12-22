# Earshot

A free, offline music player for Android. It plays the music already on your phone, with no ads, accounts, feeds or internet access.

[![CI](https://github.com/VarunVF/earshot/actions/workflows/ci.yml/badge.svg)](https://github.com/VarunVF/earshot/actions/workflows/ci.yml)

## Offline you can check

Earshot's manifest declares **no internet permission**, so Android itself stops the app from going online. Every build checks this twice: once on the merged manifest and once on the finished APK. A build that adds a network permission fails. You can confirm it on your phone under Settings › Apps › Earshot › Permissions.

## What works now (phases 1 and 2)

- Setup asks before scanning. You see the folders that contain audio, each with a file count, and choose which to import. Folders that look like voice notes, call recordings or ringtones start unticked, and clips under 30 seconds are skipped by default.
- Add individual files from anywhere with the system file picker. Access is kept after reboots.
- Rescans offer only files that are new, and remember what you leave out. Songs you move to another folder keep their playlists, favourites and play counts. Opening Earshot also looks for new files and tells you; you can turn that off in Settings.
- Playlists you can reorder by dragging, with M3U import and export for moving them between players.
- Songs, playlists, albums, artists and folders views, each with search, and sorting that's remembered.
- A favourites filter.
- Playback in the background and with the screen locked, with notification, lock screen, headset and Bluetooth controls. Playback pauses when headphones are unplugged.
- Shuffle, repeat, seeking, play counts.
- A battery-settings helper for phones that stop background apps (Xiaomi, Samsung, OnePlus, Huawei and others).

## Planned

See the [plan and roadmap](docs/ROADMAP.md): timestamped notes on tracks, track info, lyrics, smart playlists, backup to a single file, practice mode for musicians (sections, a speed trainer, key shift, count-in), stage mode and setlists.

## Install

Download the latest `earshot-x.y.z.apk` from [Releases](https://github.com/VarunVF/earshot/releases) and open it on your phone. You'll need to allow installing apps from your browser or file manager. To get updates automatically, add this repo to [Obtainium](https://github.com/ImranR98/Obtainium).

## Build

Needs JDK 17 and the Android SDK (Android Studio installs both).

```bash
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. Debug builds install as a separate app ("io.github.varunvf.player.debug"), so they can sit next to a release build.

Other useful tasks:

```bash
./gradlew testDebugUnitTest lintDebug checkReleaseNoNetworkPermissions
```

## CI/CD

GitHub Actions lints, tests and builds every pull request and every push to `main`, and turns version tags into signed releases. Each release comes with a `SHA256SUMS.txt` to check your download against.

## Licence

[GPL-3.0](LICENSE). You can use, study, change and share Earshot. Shared copies, changed or not, must stay under the same licence.
