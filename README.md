<div align="center">

<img src="docs/media/icon.png" width="160" alt="Super Meat Boy icon">

# Super Meat Boy — PS Vita Recomp

**The PS Vita version of Super Meat Boy, statically recompiled to native Android.**

The game's ARM code is translated to C and compiled for arm64; its graphics go to Vulkan.<br>
Touch controls, a launcher in the game's own look, achievements and cloud saves. No emulator.

<img src="https://img.shields.io/badge/android-10%2B%20%7C%20ARM64-C8102E?style=for-the-badge&logo=android&logoColor=white&labelColor=2b2b33" alt="Android, ARM64">
<img src="https://img.shields.io/badge/graphics-vulkan-C8102E?style=for-the-badge&logo=vulkan&logoColor=white&labelColor=2b2b33" alt="Vulkan">
<img src="https://img.shields.io/badge/title-PCSE00769-C8102E?style=for-the-badge&labelColor=2b2b33" alt="title">
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPLv2-2ea44f?style=for-the-badge&labelColor=2b2b33" alt="GPLv2"></a>
<a href="../../releases/latest"><img src="https://img.shields.io/badge/download-0.5-C8102E?style=for-the-badge&labelColor=2b2b33" alt="Download"></a>
<a href="docs/BUILDING.md"><img src="https://img.shields.io/badge/build-from%20source-1e1a26?style=for-the-badge&labelColor=2b2b33" alt="Build from source"></a>
<a href="https://www.youtube.com/@belmante"><img src="https://img.shields.io/badge/youtube-Projeto%20Belmante-FF8A1F?style=for-the-badge&logo=youtube&logoColor=white&labelColor=2b2b33" alt="Projeto Belmante on YouTube"></a>

</div>

---

> [!IMPORTANT]
> **No game files are included.** This repository has no game code, data, sound or recompiled output; everything made from the game stays in git-ignored folders on your machine. You need **your own copy**, dumped from your own PS Vita.
> The APK has no game data either: it asks for your copy the first time. It does hold the game's program, recompiled.

## 📸 Screenshots

<div align="center">

| | |
|:---:|:---:|
| <img src="docs/media/01.jpg" alt="The Forest"><br><sub>The Forest</sub> | <img src="docs/media/02.jpg" alt="Chapter select"><br><sub>Chapter select</sub> |
| <img src="docs/media/03.jpg" alt="Main menu"><br><sub>Main menu</sub> | <img src="docs/media/04.jpg" alt="Title"><br><sub>Title</sub> |

</div>

## ✨ Features

| | |
|---|---|
| 🚀 **Native** | The game's own code compiled for arm64, with a Vulkan renderer. |
| 🖥️ **Your screen** | Render scale above the Vita's 960x544, original, filled or stretched picture, optional anti-aliasing and sharpening. |
| 🎮 **Controls** | Plain icons; only the buttons the game uses. Size and opacity can be changed; gamepads work too. |
| 🏠 **Launcher** | Play, achievements, options and game files, with the game's own art, letters and sounds, in Portuguese and English. The same menu opens over the game. |
| 🏆 **Achievements** | All 24 trophies of the Vita set, with their pictures and a card on screen when one is won. |
| ☁️ **Cloud** | Save and achievements through the Station-Z app, when it is installed. |

## 📊 Status

Tested on a Galaxy A32, a Galaxy S23 and a Galaxy S23 FE.

| | |
|:---:|---|
| ✅ | Boots, menus, chapter select and levels |
| ✅ | 60 fps on a Galaxy A32 (Mali-G52) at the Vita's resolution |
| ✅ | Runs on a Galaxy S23 FE (Exynos 2200) |
| ✅ | Achievements, and save + achievements ready for the Station-Z cloud |
| 🚧 | A whole playthrough has not been checked yet |

## ☁️ Saves and achievements in the Station-Z cloud

The library in `nativ/runtime/platform/android/stationz` is Station-Z's own cloud SDK, unchanged.

- **What goes up:** `fs/savedata0` and `fs/trophy` (`SAVEBLOCK_00.DAT` and the unlock dates), plus the list of achievements. Never the game's files.
- **Before playing:** Play opens Station-Z's gate first. If another device played since, it asks which save to use.
- **After playing:** the save is handed over when the game leaves the screen, and again when the launcher comes back.
- **Restoring never takes an achievement away:** the ones on the phone and in the cloud are joined, each with its earliest date.
- **The list:** `export/conquistas.json` and `export/icones/`, in Station-Z's format. It only changes when an achievement (or the language) does, so opening the game does not count as a new save.
- Without Station-Z, or signed out, the game runs the same and nothing is sent.

> [!NOTE]
> The format, the packing, the restore and the merge were checked on a PC with the SDK's own code. A round trip through the real cloud has not been done: the game is not registered in Station-Z yet.

## 📲 Installing

1. Get the APK from [Releases](../../releases/latest) and install it.
2. Copy your own PS Vita game to the phone as a `.7z`, `.vpk` or `.zip`.
3. Open the app, tap **Choose the game file**, pick it and wait for the import (from seconds to some minutes; needed only once).

The file can be a NoNpDrm dump as it is (the game's folder with `sce_sys/package/work.bin`, decrypted on the phone) or an already decrypted copy. It must be version 1.00 of `PCSE00769`; anything else is refused with the reason. Nothing is downloaded or sent.

Saves live in `Android/data/io.github.belmantegu.smbvita/files/fs/savedata0`. Uninstalling the app deletes them.

## ⚙️ How it works

```
eboot.bin (ARMv7, your dump) ──► function discovery ──► recompiler ──► C ──► clang ──► arm64

runtime (C)
 ├─ SceKernel, SceLibc, files, threads      ──► Android / bionic
 ├─ SceGxm + USSE shaders                   ──► SDL3 GPU ──► Vulkan
 ├─ SceAudio, ATRAC9, video                 ──► SDL3 audio, FFmpeg
 ├─ SceCtrl, SceTouch                       ──► on-screen controls, gamepads
 └─ SceNpTrophy                             ──► achievements (export/conquistas.json)

Android app (Java): launcher and in-game menu, Station-Z cloud, and the import: .7z / .vpk / .zip ──► decrypt ──► app0
```

| Folder | What's in it |
|---|---|
| `nativ/packs/PCSE00769` | what belongs to this game only: launcher page, achievements, touch buttons |
| `nativ/recompiler` | ARM to C |
| `nativ/runtime` | graphics, sound, controls, files, the Android app |
| `tools` | build, asset extraction and measuring |
| `docs` | build guide and pictures |

## 🛠️ Building from source

See [docs/BUILDING.md](docs/BUILDING.md).

## ⚖️ Legal

- Super Meat Boy © Team Meat and BlitWorks. This project is **not affiliated with or endorsed by** them, or by Sony.
- The code is under the **GNU GPL v2** ([LICENSE](LICENSE)), as is Project Nativ, which it is based on. Third-party parts keep their own licences: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- The icon and the screenshots in `docs/media` show the game and belong to its owners.

## 💜 Credits

- [Project Nativ](https://github.com/TheLostPantheon/nativ) and its community fork [nativ-SP](https://github.com/Luufen/nativ-SP): the recompiler and the runtime this port starts from
- [Vita3K](https://github.com/Vita3K/Vita3K), the reference for much of the Vita's behaviour
- [SDL](https://libsdl.org/) and [FFmpeg](https://ffmpeg.org/)
- Super Meat Boy by Team Meat and BlitWorks. Go buy it if you haven't.

<div align="center">

**Made by [Projeto Belmante](https://www.youtube.com/@belmante)** · GPLv2 · Third-party components keep their own licences

</div>
