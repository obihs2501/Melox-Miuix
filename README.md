# 弥乐 Miuix

基于 [MeloX-Android](https://github.com/MeloX-Third/MeloX-Android) 的 Miuix 风格音乐客户端。界面设计参考 [Inefy-03/Melox](https://github.com/Inefy-03/Melox) 与 [Miuix](https://github.com/compose-miuix-ui/miuix)。

首版目标：

- **播放优先**：先保证网易云音乐（匿名/登录）播放可用，并保证内置跨平台回退与用户自行导入的音源链路可用。
- **Miuix 核心页面**：首页、搜索、播放页、资料库、音源/账号、设置使用 Miuix；其余页面暂时保留旧界面并从“更多”进入，后续逐步迁移。

## 下载

从 [Releases](https://github.com/obihs2501/Melox-Miuix/releases) 下载 `arm64-v8a` APK。本应用使用独立包名 `com.obihs2501.melox.miuix`，可以与上游弥乐同时安装。

## 音源说明

- 内置网易云官方接口与内置跨平台回退，只播放当前账号或匿名状态下本来就有权限的音频，不绕过会员或版权限制。
- 第三方音源需要用户自行导入 LX 脚本，或在设置中填写自己有权使用的 Meting / UNM / CHKSZ 服务地址。本仓库不附带任何第三方脚本、接口或密钥。

## 构建

```bash
cd android
./gradlew :app:assembleDebug
```

发版由 GitHub Actions 在推送 `v*` 标签时完成，release keystore 保存在仓库 Secrets 中，不提交到仓库。

## 许可证与致谢

本项目按 GPLv3 发布，保留上游 MeloX-Android 的 LICENSE 与第三方声明。

- [MeloX-Android](https://github.com/MeloX-Third/MeloX-Android) — 上游 Android 客户端（GPLv3）
- [MeloX](https://github.com/youshen2/MeloX) — 原版 iOS / macOS 项目
- [Melox](https://github.com/Inefy-03/Melox) — Miuix 界面与交互参考
- [Miuix](https://github.com/compose-miuix-ui/miuix) — Miuix 组件库（Apache-2.0）
- [AndroidX Media3](https://developer.android.com/media/media3) — 播放与媒体会话
