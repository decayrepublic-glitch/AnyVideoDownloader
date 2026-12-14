# Any Video Downloader

An on-device Android video & audio downloader powered by [`youtubedl-android`](https://github.com/yausername/youtubedl-android) (`yt-dlp` + `FFmpeg`), with Android 10–14 Scoped Storage (`MediaStore.Downloads`) support and optional one-time Lifetime Pro licensing via Paddle Billing.

**Website:** https://decayrepublic-glitch.github.io/AnyVideoDownloader/

## Features
- **100% On-Device Extraction:** Uses bundled Python 3.11 + `yt-dlp` + QuickJS + `FFmpeg` directly on Android — pasted links are never proxied through third-party extractor APIs.
- **Video & MP3 Audio:** Select video resolution (`360p`, `480p`, `720p`, or `1080p`/`4K` with Pro) or extract MP3 audio (`128kbps`–`320kbps`).
- **Scoped Storage Ready:** Downloads inside app-private storage and exports cleanly into `Downloads/AnyVideoDownloader` via `MediaStore.Downloads` (Android 10+) or `MediaScanner` (Android 7–9).
- **Android Share Sheet:** Share links directly from any browser or app into Any Video Downloader.
- **Security Hardened:** Strict `http(s)` URL validation (blocks CLI flag injection and loopback/private hosts), HTTPS-only traffic (`usesCleartextTraffic="false"`), scoped `FileProvider`, R8 release minification, and server-side license verification.

## Building Locally

1. Clone this repository and open it in Android Studio (JDK 17/21, Android SDK 34).
2. Copy optional local config keys from [local.properties.example](local.properties.example) into your git-ignored `local.properties`:
   - Debug builds work out of the box with no secrets (Yandex demo ad units are used automatically if omitted).
   - Never commit `local.properties`, keystores (`*.jks`), or API keys.
3. Build & run tests:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```

## Billing Worker (`billing-worker/`)
The `billing-worker/` directory contains a lightweight Cloudflare Worker for Paddle Billing checkout, server-side Transaction ID verification (`POST /verify`), and webhook signature + dynamic Paddle IP allowlist verification (`POST /webhook`). See [billing-worker/README.md](billing-worker/README.md) for deployment steps.

## Responsible Use
This software is intended solely for lawful personal use — such as downloading your own uploads, Creative Commons / public domain media, or content you have explicit permission from the rights holder to save. Do not use it to infringe copyrights or circumvent DRM.

## Support & Legal
- Contact: `hrangkhawlbeethoven17@gmail.com`
- [Terms & Conditions](https://decayrepublic-glitch.github.io/AnyVideoDownloader/terms.html)
- [Privacy Policy](https://decayrepublic-glitch.github.io/AnyVideoDownloader/privacy.html)
- [Refund Policy](https://decayrepublic-glitch.github.io/AnyVideoDownloader/refund.html)
