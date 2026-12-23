# ClipFetch for Android

Standalone Android app for saving **public, non-DRM videos** (and MP3 audio) from YouTube, Facebook, Instagram, TikTok, X, Reddit, Pinterest, Vimeo, Twitch, and 1,000+ other sites — running **100% directly on your phone** with no server required.

## Download & Install
1. Open the **Releases** page and tap **`ClipFetch.apk`**.
2. Once downloaded, tap the APK file on your phone to install (allow **Install unknown apps** if prompted by Android).
3. Open **ClipFetch**, copy any public video link, and tap **Paste** — or use **Share → ClipFetch** directly from YouTube, Facebook, Instagram, TikTok, or X.

## Features
- **Embedded `yt-dlp` + `FFmpeg`** via `youtubedl-android` — no backend server and no file-size limit.
- **One-tap Paste** using the native Android clipboard, with automatic link fetching.
- **Share Sheet integration** (`ACTION_SEND`) from any app.
- **Phone-friendly formats:** Prioritizes H.264/AAC MP4 (`Best`, `720p`, `480p`/`360p`) and `Audio MP3 (192 kbps)`.
- **Saves directly to Gallery / Music** (`Movies/ClipFetch` or `Music/ClipFetch`) with **Open** and **Share** buttons.
- **Built-in Update Engine button** to keep `yt-dlp` up to date when platforms change.

## Notes
- Supports **arm64-v8a** and **armeabi-v7a** devices (Android 7.0+).
- First launch unpacks the built-in Python/FFmpeg engine (takes a few seconds once).
- Supports public, non-DRM media only. Please download only content you own or have permission to save.
