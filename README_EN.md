# KUreader

<p align="center">
  <strong>Your Calibre library, on Android: browse, search, download on demand, then read in a familiar reader.</strong>
</p>

<p align="center">
  <a href="https://github.com/qishangjh/CalibreMD3/releases">Download</a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#features">Features</a> ·
  <a href="#data--privacy">Data &amp; privacy</a> ·
  <a href="#known-limitations">Known limitations</a> ·
  <a href="README.md">简体中文</a>
</p>

---

## What is KUreader

**KUreader** is an Android reading client for personal digital libraries. It is built on top of [Legado with MD3](https://github.com/HapeLee/legado-with-MD3) and keeps the upstream reading engine, while adding first-class **Calibre library access**.

If you manage ebooks with Calibre, your library usually lives on a PC, a NAS or in cloud storage. KUreader brings that library to your phone or tablet: browse title, author, series, tags, comments, covers and available formats, pick the book you want, download only the file you need, and continue reading in the built-in reader.

It is **not** a mobile admin console for Calibre, and it does **not** mirror your whole library to the phone. The design is deliberately:

- **Read-only library access** — browsing never modifies the remote `metadata.db` or book files.
- **On-demand download** — metadata first, download the chosen book and format only.
- **Multi-format choice** — when a book has several formats, pick the one you want; each format is tracked separately.
- **Local reading data** — reading progress and bookmarks stay on the device and are never written back to Calibre.
- **Multiple library sources** — manage different Calibre sources in one "Library" tab.

> **Status: 1.1.1228 release.** The core loop (connect → browse/search → pick format → download → import → read) is stable. Some capabilities are still missing — see [Known limitations](#known-limitations).

## Features

### 1. Calibre library

| Feature | Description |
|---|---|
| Multiple sources | Switch between the built-in discovery page and added Calibre sources in the Library tab |
| Catalog browsing | Cover, title, author, series, rating, formats, file size and other available metadata |
| Grid / list view | Toggle between grid and list layouts |
| Search & filter | Title search, plus filters for author, series, tags and format |
| Sorting | By title, author, series, rating, file size and more |
| Paged loading | Pull to refresh, auto load-more at the bottom |
| Snapshot cache | Library metadata is cached locally and shown first on next launch, then refreshed in the background |
| Cover cache | Lazy cover loading with memory/disk caches, downsampling and concurrency limits |

### 2. Library sources

| Source | Status | Notes |
|---|---|---|
| OneDrive | **Supported** | Device-code sign-in; access mode is chosen at build time |
| WebDAV / Nextcloud | **Supported** | Connect with WebDAV URL and credentials |
| Calibre Content Server | **Supported** | Browse and download from a Calibre content server |
| OPDS | **Supported** | Read catalogs and download links from OPDS feeds |
| Google Drive / Dropbox / Box | Planned | Not available yet |
| FTP / SFTP / SMB | Planned | Not available yet |

### 3. Download & read

- A book can exist as EPUB, MOBI, AZW3, PDF, TXT and more; the detail page lists the formats that actually exist.
- Files are fetched only after you choose a book and a format.
- Downloaded books go through the local import flow and join the regular bookshelf and reader.
- Each format gets its own local bookshelf mapping, so switching formats does not mix up records.
- Reading progress and client-side annotations are never written back to Calibre.

### 4. Unified book detail

Books from the bookshelf, web sources and the Calibre library share one detail page: cover, title, author, comments, metadata and the actions that apply to that source (add to bookshelf, continue reading, choose a format, switch source, filter by tag, …).

### 5. Legado reading engine

KUreader keeps the upstream capabilities, including local TXT/EPUB/MOBI/PDF reading, web sources, RSS, TTS, comics, themes and typography settings, bookshelf groups, content replacement and more. KUreader's own focus is the Calibre experience, not a re-implementation of the reader.

## Quick start

### 1. Install

Download the latest release from [Releases](https://github.com/qishangjh/CalibreMD3/releases):

| APK | When to use |
|---|---|
| `kureader-1.1.1228-core-arm64-v8a.apk` | Recommended for most modern phones and tablets (64-bit only, ~22 MB) |
| `kureader-1.1.1228-core-universal.apk` | Universal build with both 64-bit and 32-bit libraries (~28 MB); use when unsure about the device ABI |
| `kureader-1.1.1228-comic-arm64-v8a.apk` | Comic-enhanced 64-bit build with local OCR, text removal and bubble detection built in (~70 MB) |

Release APKs are **signed release builds** (Release variant + R8, signing certificate SHA-256 prefix `3fe61ddc`). They are not a Google Play distribution. `core` is the base package without a local inference runtime (cloud OCR, AI image recognition and translation remain available). `core` and `comic` share the same application ID `io.github.qishangjh.kureader`, so they **overwrite each other** — only one variant can be installed at a time, and switching between them keeps the same app data.

- Minimum system: Android 8.0 (API 26).
- Application ID: `io.github.qishangjh.kureader` (debug builds use `.debug` and can be installed side by side).
- Prefer the ARM64 package when in doubt.

### 2. Add a Calibre library

1. Open the **Library** tab at the bottom.
2. Tap the library name or the dropdown arrow at the top.
3. Choose **Add Calibre library** and pick a source (OneDrive, WebDAV, Content Server or OPDS).

### 3. Find a book and start reading

Search or filter the catalog, open a book, choose an available format, download it, then continue in the reader. Downloaded books work offline; books that have not been downloaded still need access to their source.

## Data & privacy

| Data | How it is handled |
|---|---|
| Calibre `metadata.db` | Downloaded/read into the app's private cache for parsing; never written back |
| Book files | Downloaded on demand after you choose a book and format |
| Covers | Fetched and cached on demand |
| Reading progress / history | Stored locally on the device; not written back to Calibre |
| Bookmarks / client reading data | Managed by the reader; Calibre metadata is not modified |
| Source credentials | Managed by the app's source connection flow; never paste tokens or passwords into public issues or logs |

**Important:** "read-only" means KUreader does not modify the remote Calibre database or original book files — it does not make the transport inherently secure. Configure proper access control for WebDAV / Content Server, and prefer HTTPS, strong passwords and trusted networks on the public internet.

## Known limitations

- The local book detail page only shows the current file's format; local book tag interaction differs from library books.
- Covers in global search results for library books may show a placeholder first and load after opening the detail page.
- Downloads are per-book and on demand; bulk download by series/library and full offline packs are not available yet.
- The sync planner and state store exist with JVM tests, but the **full sync executor and its UI are not wired into normal use** — do not treat it as a working two-way sync.
- Google Drive, Dropbox, Box, FTP, SFTP, SMB and Wi-Fi book transfer are not implemented.
- Reading progress and bookmarks are not synced back to Calibre; cross-device reading-data sync needs a separate client-side mechanism.
- Rendering of complex EPUB files depends on the reader's support for that content; keep the original file for important books.

When reporting an issue, include the app version, Android version, source type, reproduction steps and redacted logs. Do not post credentials, OAuth tokens, private library URLs or personal book files.

## Build from source

- JDK 21, Android SDK (platform 37.2, build-tools 37)
- `git submodule update --init --recursive`
- `python3 scripts/prepare-ui-forks.py` to build the pinned COUI / Mochi artifacts
- `./gradlew :app:assembleAppCoreRelease` (or `:app:assembleAppCoreDebug`)

See the Chinese [README](README.md) for the full build and troubleshooting notes.

## Credits & license

KUreader is based on [Legado with MD3](https://github.com/HapeLee/legado-with-MD3) and the upstream [Legado](https://github.com/gedoor/legado) project. It uses the COUI, Mochi and Miuix UI forks. See [LICENSE](LICENSE) for the license terms.
