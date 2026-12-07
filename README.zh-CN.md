# BuglesNext（短信/彩信）

[English](README.md) | **简体中文**

![项目状态：积极开发中](https://img.shields.io/badge/status-active%20development-orange)
![平台：Android 8.0+](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin 2.4.20](https://img.shields.io/badge/Kotlin-2.4.20-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202026.09.00-4285F4?logo=jetpackcompose&logoColor=white)
![许可证：Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-green)

免费、开源的 Android 短信/彩信应用——下一代 Bugle，旨在替代手机厂商内置的短信应用。

<p align="center">
  <img src="docs/assets/marketing/conversations.png" width="270" alt="会话列表" />
  <img src="docs/assets/marketing/conversation.png" width="270" alt="会话视图" />
</p>

## 功能

- **短信/彩信** —— 送达报告、群聊、通知栏快捷回复
- **双卡** —— 会话级选卡、自动切卡
- **附件** —— 相册、拍照、录音、文档；全屏图片查看
- **搜索** —— 关键词 × 订阅
- **本地垃圾拦截** —— 垃圾评分、验证码一键复制、关键词/发件人规则、垃圾箱、自学习
- **小组件** —— 会话列表、单会话

## 隐私

分析全在本地。无统计、无崩溃上报、无上传。

## 要求

Android 8.0+ · 设为默认短信应用

## 安装

```bash
./gradlew assembleDebug
```

APK：`app/build/outputs/apk/debug/app-debug.apk` · [开发者文档](docs/DEVELOPING.zh-CN.md)

## 状态

积极开发中 · 可日常使用 · 迁移进行中

## 许可证

Apache-2.0 · 第三方声明见 [`assets/licenses.html`](assets/licenses.html)

## 致谢

本项目源自 AOSP Messaging（Bugle）与 LineageOS Messaging。感谢其作者与贡献者，以及
所有开源依赖的作者。
