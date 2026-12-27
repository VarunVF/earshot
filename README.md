<div align="center">

<img src="fastlane/metadata/android/en-US/images/icon.png" alt="" width="96">

# Earshot

**A free, offline music player for Android, with notes, lyrics and practice tools.**

It plays the music already on your phone. No ads, no accounts, no internet access.

[![CI](https://github.com/VarunVF/earshot/actions/workflows/ci.yml/badge.svg)](https://github.com/VarunVF/earshot/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/VarunVF/earshot)](https://github.com/VarunVF/earshot/releases/latest)
[![Licence: GPL-3.0](https://img.shields.io/github/license/VarunVF/earshot)](LICENSE)

[**Download**](https://github.com/VarunVF/earshot/releases/latest) · [Web page](https://varunvf.github.io/earshot/) · [Features](#features) · [Install](#install) · [Build](#build)

<img src="docs/images/screenshots.webp" alt="Four Earshot screens with sample songs: the library, a playing song with notes marked on the seek bar, practice mode looping a solo on the waveform, and a chord sheet showing the shapes of the chord to play now and the next two" width="100%">

</div>

## Features

### Your library

- **Asks first.** Pick which folders count as music. Folders that look like voice notes, call recordings or ringtones start unticked.
- **Browse** songs, albums, artists, genres, folders and playlists, with sorting and favourites. Search looks in your notes too.
- **Fast scrolling.** Drag the handle on a long list to go straight to a letter.
- **Select several songs** with a long press, to queue them or add them to a playlist together.
- **Hidden folders.** Add a folder that Android's own music list leaves out.
- **Opens songs from your file manager.** Pick Earshot under “Open with”. A song from your library opens with its notes and loops, and any other file just plays.
- **Finds new music** and offers it to you. Songs you move to another folder keep their playlists, favourites and play counts.
- **Remove songs without deleting them.** The file stays on your phone, and you can bring a song back with its notes and playlist places.
- **Playlists** you reorder by dragging, with M3U import and export.
- **Smart playlists** that fill themselves. Most played, Recently added, Not heard in a while and Has notes come ready-made, and you can set rules for your own.
- **Edit a song's details**, such as its title, artist or genre. Your changes stay in Earshot, and the file isn't touched.
- **Your own covers.** Pick an image for any song. Songs without a cover get their own pattern and initials.
- **Backup** and restore in a single file. Pick a folder, and Earshot saves a new backup there about once a day. PDF and picture scores of up to 10 MB go in, up to 50 MB in all, and page turns always do.

### For playing along

- **Tuner.** It names any note and shows how sharp or flat it is, from a bass to a piccolo, and can show notes as B♭, E♭, F and A instruments read them. For a guitar, bass or ukulele, it finds the string you play, says which way to tune it and ticks it once it's in tune, for Drop D, DADGAD and other tunings, or your own. With Auto off, you pick the string. Set A to any pitch from 400 to 480 Hz.
- **Metronome.** It clicks by itself, without a song, at 30 to 300 beats a minute. Type the tempo or tap it. Make each beat of the bar loud, normal or silent, and add eighths, triplets or sixteenths.
- **A tuning and capo for each song**, such as “Drop D, capo 2”, shown in Practice and Stage mode. The tuner opens with that song's strings, and it's one tap from the player, the score and the chords. Tabs written as text are played in it too, and Earshot tells you if one was written for another tuning.
- **Practice mode.** Loop part of a song on its waveform, slow it down, change its key, and get a gap or a count-in before each repeat. Tap any number to type it, and pick up where you left off next time.
- **Sections and speed trainer.** Mark parts of a song as it plays, loop several in a row, and let the speed go up as you repeat.
- **Tabs and scores that follow the song.** Tap Score in the player and add a Guitar Pro or MusicXML file, or paste a tab, and a line moves along it as the recording plays. Hold a bar and drag to loop from there, or tap a section's name to loop that section. Pick a speed from a list beside the play button.
- **Scores without a song.** The Library lists all your scores under Scores. Add a Guitar Pro or MusicXML file there, or paste a tab, and Earshot plays its notes, with the same speeds, loops, notes and playlists as any song. If you get the recording later, add it and Earshot lines the score up with it.
- **Pictures and PDFs without a song.** Add screenshots of a tab, or a PDF, and practise them with a metronome. Tap the tempo and say how many bars each one has, and they turn by themselves.
- **PDF scores that turn their own pages.** Play the song once and tap as it reaches each page, or type the times. Pages can come round again for repeats, and turn a moment early so you can read ahead. Go back a few seconds to try a turn again without leaving the page. They keep up when you loop, slow down or jump, and a tablet on its side shows two at once.
- **Pictures as scores.** Add screenshots of a tab or photos of sheet music, put them in order, and time them like PDF pages. Lines of tab stack one under another, so you can see what comes next.
- **Hear the parts you want.** Tick any of the instruments, just yours or all but yours, and they play in time with the recording at any speed.
- **The beat.** Earshot reads the tempo from the song's file, or works it out by listening, and a light flashes on each beat.
- **Tuning.** Fine-tune a song in cents, or play a tuning note at the A you choose.
- **Notes** on a song or on a moment in it, marked on the seek bar. Tap one to go there.
- **Lyrics** from the song's file, an `.lrc` file, or typed or pasted by you. To make them follow the song, play it and tap as each line begins. Tap a line to change its words or time, or to add or remove lines, and the others keep their times.
- **Chord sheets with chord shapes.** Tap Chords in the player and paste lyrics with the chords above them, or in brackets among them. Drag any chord that's over the wrong word, then play the song and tap as each line begins. From then on you see the chord to play now and the next two, with where to put your fingers. Tap a shape to pick another way to play it, or hide the shapes once you know the song. They suit the song's tuning, on a guitar or ukulele.
- **Stage mode.** Tap Stage mode in a playlist you made to turn it into a setlist, in large type, that works with a foot pedal or headset buttons. It shows the lyrics and your notes, and each song can have its own start and volume.

### For listening

- **Background playback** with notification, lock screen, headset and Bluetooth controls.
- **Several queues** you can set aside and return to. One you've changed by hand is kept when you play something else.
- **Sleep timer**, and long files that carry on where they stopped.
- **Equaliser and ReplayGain.**
- **Home screen widget and Android Auto.**
- **Listening stats** and a look back on your year, which Earshot never sends anywhere.

## Offline, and you can check

Earshot has **no internet permission**, so Android itself stops it from going online. Every build checks this twice, on the merged manifest and on the finished APK, and fails if a network permission turns up. On your phone, look under Settings › Apps › Earshot › Permissions.

Your files and what you make with them are yours. If you have Android's own backup turned on, it can keep a copy of your library, notes, playlists and settings in your Google account, and moving to a new phone brings your scores and covers too. Android does that, not Earshot, and you can turn it off in Android's settings. Android limits how big its backups can be, so scores and covers you've added only go in Earshot's own backups.

The tuner uses the microphone. Earshot asks for it only when you open the tuner, listens only while the tuner is on the screen, and doesn't record or keep anything.

## Install

Earshot needs Android 8.0 or newer.

1. On your phone, download `earshot-x.y.z.apk` from the [latest release](https://github.com/VarunVF/earshot/releases/latest).
2. Open it. The first time, Android asks you to allow installs from your browser or file manager.

To get updates, add this repo to [Obtainium](https://github.com/ImranR98/Obtainium). Each release also has a `SHA256SUMS.txt` to check your download against.

> [!NOTE]
> Earshot is built with AI, using [Claude Code](https://claude.com/claude-code).
>
> Earshot is new. New versions are tried on simulated phones before they're released, but some features haven't been used much on a real phone or in a car yet. Please [report anything that goes wrong](https://github.com/VarunVF/earshot/issues).

## What's next

- Testing the newer features on phones, and Android Auto in a car
- A release on F-Droid

## Build

You need JDK 17 and the Android SDK. Android Studio installs both.

```bash
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. It installs as a separate app, so it can sit next to a release build.

Before opening a pull request, run the checks that CI runs:

```bash
./gradlew lintDebug testDebugUnitTest checkReleaseNoNetworkPermissions
```

CI also uses the release build on simulated phones, with Android 8 and 16, the way a person would: tuning up, looping a part, following tabs, scores and chord sheets, and opening the other screens. A release only goes out once this has passed on the same APK. Changes to nothing but the web page in `site` skip it. To run it yourself, start an emulator and build both APKs, then run `scripts/test-on-phone.sh earshot.apk phone-tests.apk`. It removes the Earshot that's on the phone, so don't use your own. When you add a screen or change what a button says, update the tests in `phone-tests`.

If you change the database, raise its version number and add a migration, so updates keep people's notes and playlists. The build saves each version's schema in `app/schemas`; commit those files too.

## Licence

[GPL-3.0](LICENSE). You can use, study, change and share Earshot. Shared copies, changed or not, must stay under the same licence.

The lettering is [Sora](https://github.com/sora-xor/sora-font) and [Inter](https://github.com/rsms/inter), both under the SIL Open Font License.

Tabs and scores are read, laid out and played by [alphaTab](https://github.com/CoderLine/alphaTab), under the [MPL 2.0](https://www.mozilla.org/MPL/2.0/). The music symbols are [Bravura](https://github.com/steinbergmedia/bravura), under the SIL Open Font License, and the instruments are [GeneralUser GS](https://www.schristiancollins.com/generaluser.php) by S. Christian Collins, under [its own licence](app/src/main/assets/licences/GeneralUser-GS.txt).

The [full list of what Earshot includes](docs/third-party.md) says where each font, sound and library comes from.
