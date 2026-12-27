# What Earshot includes

Everything in the app that other people made, with its licence. The licence texts are in [`app/src/main/assets/licences`](../app/src/main/assets/licences), and go into the APK.

## Fonts

| Font | Version | Licence | Files |
| --- | --- | --- | --- |
| [Inter](https://github.com/rsms/inter) | 4.001 | [OFL 1.1](../app/src/main/assets/licences/Inter-OFL.txt) | `app/src/main/res/font/inter_*.ttf`, `site/fonts` |
| [Sora](https://github.com/sora-xor/sora-font) | 2.000 | [OFL 1.1](../app/src/main/assets/licences/Sora-OFL.txt) | `app/src/main/res/font/sora_bold.ttf`, `site/fonts` |
| [Bravura](https://github.com/steinbergmedia/bravura) | 1.38 | [OFL 1.1](../app/src/main/assets/licences/Bravura-OFL.txt) | Comes inside alphaTab |

## Sounds

`app/src/main/assets/sounds/instruments.sf3` has the instruments that play tabs and scores. It's a smaller copy of [GeneralUser GS 2.0.3](https://www.schristiancollins.com/generaluser.php) by S. Christian Collins, under [its own licence](../app/src/main/assets/licences/GeneralUser-GS.txt), which allows using, changing and sharing it, commercially too. Its author says that he can't be sure where every sample first came from.

The alphaTab project made the smaller copy, from [commit 684543d](https://github.com/mrbumpy409/GeneralUser-GS/tree/684543d5e5efaef08d02be50dcda8d552478fa60) of GeneralUser GS. The file is `dist/soundfont/default.sf3` from the npm package `@coderline/alphatab` 1.10.0-alpha.1992, unchanged. Its SHA-256 is `19c797f54c4f6b4df603eb7be1572962cbf308017583e1fd97f6e3bfbed4718a`. alphaTab's `packages/default-soundfont` has the script that makes it.

alphaTab 1.9.0 also brings its older SONiVOX sounds. The build leaves them out.

Earshot makes its metronome clicks, count-ins and tuning notes itself.

## The web page's score player

`site/player` has what the score player on the web page needs. None of it goes into the app.

| File | From | Licence |
| --- | --- | --- |
| `alphaTab.min.js` | [alphaTab](https://github.com/CoderLine/alphaTab) 1.9.0, unchanged from the npm package `@coderline/alphatab` | [MPL 2.0](../app/src/main/assets/licences/alphaTab-MPL-2.0.txt) |
| `Bravura.woff2`, and the clef, sharp and note shapes in `site/index.html` | [Bravura](https://github.com/steinbergmedia/bravura), from the same package | [OFL 1.1](../app/src/main/assets/licences/Bravura-OFL.txt) |
| `sonivox.sf3` | The SONiVOX sounds, copyright 2004-2006 Sonic Network Inc., from the same package | [Apache 2.0](../app/src/main/assets/licences/Apache-2.0.txt) |
| `canon.mp3` | Pachelbel's Canon in D, [played by Aitua](https://commons.wikimedia.org/wiki/File:Pachelbel_-_Canon_in_D_major,_P._37_(Guitar).ogg). Cut to the first 16 bars, with the quiet start made louder, faded at the end and saved as MP3 | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| `canon.alphatex` | The tab and notes of that recording, written for this page | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |

## Libraries

All of them come from Google's Maven repository or Maven Central.

| Library | Licence |
| --- | --- |
| AndroidX, including Compose, Media3, Room and DataStore | [Apache 2.0](../app/src/main/assets/licences/Apache-2.0.txt) |
| Kotlin, its coroutines, serialization and atomicfu | [Apache 2.0](../app/src/main/assets/licences/Apache-2.0.txt) |
| Guava, Okio, JSpecify and the JetBrains annotations | [Apache 2.0](../app/src/main/assets/licences/Apache-2.0.txt) |
| Protocol Buffers, inside DataStore | [BSD 3-Clause](../app/src/main/assets/licences/Protobuf-BSD.txt) |
| [alphaTab](https://github.com/CoderLine/alphaTab) 1.9.0 | [MPL 2.0](../app/src/main/assets/licences/alphaTab-MPL-2.0.txt) |
| TinySoundFont and SFZero, inside alphaTab | [MIT](../app/src/main/assets/licences/TinySoundFont-MIT.txt) |

## Pictures

The app's icon, most of its other icons and the patterned covers were drawn for Earshot. The heart is from Google's Material Symbols, and a few others are from Google's Material Icons, all under Apache 2.0. The songs, artists, lyrics and tabs in the screenshots and the tests are made up.
