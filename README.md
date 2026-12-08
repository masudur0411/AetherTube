<div align="center">

<img src="docs/logo.png" width="140" alt="AetherTube logo">

## AetherTube

**A lightweight YouTube client with a Liquid Glass UI — no ads, just videos.**

![Version](https://img.shields.io/badge/Version-0.0.12-red?style=for-the-badge) ![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white) ![License](https://img.shields.io/badge/License-GPL--3.0-3b82f6?style=for-the-badge&logo=gnu&logoColor=white) ![Package](https://img.shields.io/badge/Package-com.aethertube.app-lightgrey?style=for-the-badge)

[Releases](https://github.com/masudur0411/AetherTube/releases) • [Features](#features) • [How it works](#how-it-works) • [Install](#install) • [Permissions](#permissions) • [Privacy](#privacy) • [Build](#build-from-source) • [Disclaimer](#disclaimer) • [Credits](#credits--license)

</div>

---

## Features

### Playback

- **Ad-free playback** — no interruptions, ever
- **Liquid Glass UI** — a clean, modern glass look across the app
- **4K HDR playback** with quality lock
- **Playback speed 0.25x – 3x** from the in-player speed panel (the app can remember your speed)
- **Background play** and **Picture-in-Picture (PiP)**
- **Audio-only mode** — listen to a video as music, screen off
- **Double-tap to seek**, swipe for brightness & volume, and a **scrub preview** while dragging the seek bar
- **TV mode** for big screens

### SponsorBlock & sleep timer

- **SponsorBlock** — skip sponsors and, if you set them to Skip in Settings, intros and outros too (segments come from the community database at sponsor.ajay.app, so a video with no submitted segments has nothing to skip)
- **Sleep timer** — fixed minutes, or "End of video"

### Preferred audio language

- Pick your language once (Original, Hindi, English, Bengali, Urdu, Tamil, Telugu…) and AetherTube **selects that audio track automatically** whenever a video offers it
- Your choice is remembered — playing a video that doesn't offer your language no longer wipes the preference

### ⭐ Karaoke lyrics, word by word

The headline feature for music. In the music player, synced lyrics highlight **word by word** as the song plays, with auto-scroll and tap-a-line to seek. Lyrics are fetched from a **17-source chain**, word-synced sources first:

1. **lrc.red** — word-synced (Apple timings)
2. **BiniLyrics** — word-synced
3. **BetterLyrics** — word-synced
4. **BetterLyrics Portato** — word-synced (QQ karaoke timings)
5. **PaxSenix** (auto) — word-synced
6. **PaxSenix: Spotify** — word-synced
7. **PaxSenix: Musixmatch** — word-synced
8. **LyricsPlus** — word-synced
9. **SimpMusic** — word-synced
10. **Unison** — word-synced
11. **YouTube captions** — line-synced
12. **YouTube Music** — line-synced
13. **Megalobiz** — line-synced
14. **KuGou** — line-synced
15. **LRCLIB** — line-synced
16. **Musixmatch** — line-synced
17. **Genius** — plain lyrics (last resort)

- **Choose lyrics provider** — a per-song picker (just like BitChord's) shows which sources found lyrics; tap any of them to use that source for the song
- **Karaoke toggle** — switch word-by-word highlighting on or off
- **SYNC control** — if a song's lyrics run ahead of or behind the voice, shift them in 0.1 s steps; the shift is saved and applies to every provider

### Your library — no account needed

- **Local subscriptions & playlists** — follow channels and build playlists stored on your device
- **Watch history with resume** — pick up where you left off
- **Downloads up to 4K / HDR** for offline viewing, with resume
- **Dislike counts** shown on videos
- **Personalised Shorts** feed

### Comments, chat & sign-in

- **Comments** — read and post
- **Live chat** on live streams
- **Optional Google sign-in** — sign-in happens on Google's own page inside the app; the app never sees or stores your password, only the session cookies, kept encrypted on your device. Use a secondary account if you prefer

### Updates

- An **in-app update checker** looks at this repository's GitHub Releases and tells you when a newer version is available

---

## How it works

AetherTube talks to YouTube's own playback endpoints directly — there is **no developer server in between**. Videos, comments and subscriptions data come from YouTube; sponsor segments come from SponsorBlock; lyrics come from the public providers listed above; dislike counts come from the Return YouTube Dislike API; update checks come from this repo's Releases. Everything else — history, playlists, subscriptions, settings — lives on your device.

---

## Screenshots

> 📸 **Coming soon** — screenshots will be added here. The shots planned:

| Shot | What it shows |
| --- | --- |
| Home | The Liquid Glass home feed |
| Player | Video playing with the glass player controls |
| Music + karaoke | The music player with word-by-word lyrics |
| Provider picker | The "Choose lyrics provider" list for a song |
| Downloads | The downloads screen with a 4K video |

---

## Install

1. Download the latest APK from [**GitHub Releases**](https://github.com/masudur0411/AetherTube/releases).
2. Open the APK and allow **installing from your browser/files app** if Android asks.
3. That's it — no account needed. Sign-in is optional and lives in Settings.

The in-app updater checks the same Releases page, so updates are announced inside the app (installing an update asks Android's usual install permission).

**Requirements:** Android 7.0 or higher.

---

## Permissions

AetherTube declares only the permissions below — no location, no contacts, no camera, no microphone.

| Permission | Why |
| --- | --- |
| Internet (`INTERNET`) | Streaming, lyrics, SponsorBlock, dislike counts, update checks |
| Network state (`ACCESS_NETWORK_STATE`) | Knowing whether you are online / on Wi-Fi |
| Foreground service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `FOREGROUND_SERVICE_DATA_SYNC`) | Background playback and downloads |
| Wake lock (`WAKE_LOCK`) | Keeping playback alive with the screen off |
| Notifications (`POST_NOTIFICATIONS`) | Playback and download notifications |
| Install packages (`REQUEST_INSTALL_PACKAGES`) | Installing in-app updates you approve |
| Vibrate (`VIBRATE`) | Haptic feedback |

You can review and revoke every permission in Android settings at any time.

---

## Privacy

AetherTube has **no ads and no analytics or telemetry of its own**, and there is no AetherTube server collecting your data. Your history, playlists, subscriptions and settings stay on your device. The network requests the app makes go to the services a feature needs: YouTube (playback, comments, feed), SponsorBlock (skip segments), the lyrics providers (lyrics), Return YouTube Dislike (dislike counts) and GitHub (update checks). Optional sign-in goes through Google's own page; the app stores only the session cookies, encrypted on the device.

---

## Build from source

> The official APK on the [Releases](https://github.com/masudur0411/AetherTube/releases) page is a **signed release build**. The steps below are only for building the app yourself from source — a self-build is a debug build (see the signing note).

Requirements: **Android Studio** (or a standalone Android SDK, platform 37) and **JDK 17**.

```bash
git clone https://github.com/masudur0411/AetherTube.git
cd AetherTube
./gradlew assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/`.

> **Signing note:** the release signing key is **not** in this repository. Builds you make from this source are debug/unsigned unless you supply your own keystore — they will not install as an update over the official release builds, and vice versa. Official builds are published on the [Releases](https://github.com/masudur0411/AetherTube/releases) page.

---

## Disclaimer

AetherTube is an open-source project created for **educational and research purposes** and for **personal use only**.

- AetherTube is **not affiliated with, endorsed by, or sponsored by YouTube or Google LLC**. "YouTube" and the YouTube logo are trademarks of Google LLC.
- AetherTube **does not host, store, or distribute any videos or media files**. All content is streamed directly from YouTube's own servers, and every video remains the property of its respective owner/creator.
- This app is a client/player only — like a web browser, it displays content that is already publicly available on YouTube.
- **You are responsible for how you use this app.** Please respect the rights of content creators, comply with [YouTube's Terms of Service](https://www.youtube.com/t/terms) and with the copyright laws of your country. If you enjoy a creator's work, support them on the official platform.
- If you are a copyright holder and believe any part of this project infringes your rights, please open an issue or contact the maintainer and it will be addressed promptly.

---

## Credits & License

AetherTube is licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE).

- **Based on [YTXTube](https://github.com/Koustubh12345/YTXTube) by Koustubh12345** (GPL-3.0).
- **Music system powered by [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh** (GPL-3.0).
- **Rebrand, karaoke lyrics system, features and releases by Masud.**

Community:

- 📣 Telegram channel — [**Aether Family**](https://t.me/aether_family) (all of Masud's apps: releases, updates, fixes)
- 💻 GitHub — [github.com/masudur0411](https://github.com/masudur0411)
