# BuglesNext

**English** | [简体中文](README.zh-CN.md)

![Status: active development](https://img.shields.io/badge/status-active%20development-orange)
![Platform: Android 8.0+](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin 2.4.20](https://img.shields.io/badge/Kotlin-2.4.20-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202026.09.00-4285F4?logo=jetpackcompose&logoColor=white)
![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-green)

Free, open-source SMS & MMS for Android — the next-generation Bugle, intended to
replace the vendor's built-in messaging app.

<p align="center">
  <img src="docs/assets/marketing/conversations.png" width="270" alt="Conversation list" />
  <img src="docs/assets/marketing/conversation.png" width="270" alt="Conversation view" />
</p>

## Features

- **SMS & MMS** — delivery reports, group conversations, notification quick reply
- **Dual SIM** — per-conversation SIM, automatic SIM switch
- **Attachments** — gallery, camera, audio, documents; full-screen photo viewer
- **Search** — keyword × SIM
- **Spam protection, on-device** — spam scoring, verification-code copy, keyword
  and sender rules, junk folder, self-learning model
- **Widgets** — conversation list, single conversation

## Privacy

On-device analysis. No analytics, no crash reporting, no uploads.

## Requirements

Android 8.0+ · set as default SMS app

## Install

```bash
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk` · [Developer guide](docs/DEVELOPING.md)

## Status

Active development · usable daily · mid-migration

## License

Apache-2.0 · third-party notices in [`assets/licenses.html`](assets/licenses.html)

## Acknowledgements

Built on AOSP Messaging (Bugle) and LineageOS Messaging. Thanks to their authors
and contributors, and to the authors of every open-source library this project
depends on.
