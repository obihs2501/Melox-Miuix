<div align="center">

<img src="assets/Melox-icon.png" alt="弥乐 Miuix 应用图标" width="96"><br>

# 弥乐 Miuix

#### 基于 <a href="https://github.com/Inefy-03/Melox">觅律 Melox</a> 的 Android 音乐播放器分支，采用 <a href="https://github.com/compose-miuix-ui/miuix">Miuix</a> 设计，并集成网易云音乐在线功能

![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat&logo=android&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.0-blue?style=flat)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc08-4F6BED?style=flat)
![Media3](https://img.shields.io/badge/Media3-1.12.0--rc01-4F6BED?style=flat)

Language: **中文** | [English](./README.en.md) | [日本語](./README.ja.md)

</div>

---

## 项目简介

弥乐 Miuix 是 [觅律 Melox](https://github.com/Inefy-03/Melox) 的一个分支，保留其播放页、歌词与 Miuix 界面体系，并参考 [弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android) 接入了网易云音乐在线能力。本分支为纯在线播放器，不包含本地音乐扫描与本地文件播放。

与觅律使用不同的应用包名（`com.milu.music`），因此可与觅律同时安装，互不覆盖数据。

## 主要功能

- 网易云音乐在线播放：账号登录（扫码 / 手机号 / 网页授权）、搜索、每日推荐、新歌、排行榜、推荐歌单、我的歌单、私人漫游、私人雷达、播客、歌曲电台、心动模式、相似歌曲
- 专辑与歌手页：应用内专辑详情、歌手个人页（热门歌曲、专辑列表、全部歌曲分页加载）
- 多平台音源：右上角切换平台，支持哔哩哔哩、QQ 音乐、酷狗、酷我、波点音乐的应用内搜索与播放（免登录曲目可直接播放；非 B 站平台无法直接播放时会尝试用已导入的 LX 自定义音源解析）；切换平台时停止播放并清空旧队列
- 音频缓存：可设置缓存上限（含“不限”），边播边缓存并支持一键清理
- 歌单管理：云端歌单、添加到歌单、播放队列管理
- 歌词：云端歌词、逐字歌词、翻译与音译
- 自定义音源：支持导入 LX 自定义音源脚本解析歌曲
- 界面：Miuix 风格首页、播放页、液态玻璃效果、自定义界面背景（已做性能优化）
- 当前 APK 仅提供 `arm64-v8a`

## 运行要求

- Android 9（API 28）或更高版本
- 液态玻璃等运行时视觉效果需要 Android 13+

## 下载与安装

- 下载地址：[Releases](https://github.com/obihs2501/Melox-Miuix/releases)
- 安装包命名：`MiluMiuix-<版本>-arm64-v8a-release.apk`
- 当前版本：`2.2.1`

## 从源码构建

项目通过 GitHub Actions 构建（`.github/workflows/milu-baseline.yml`），也可以在配置好 Android SDK 37.2、NDK 30.0.16248370 与 JDK 21 的机器上执行 Gradle 任务：

```bash
./gradlew :app:assembleDebug
```

Release 构建需要在 `local.properties` 中配置签名信息（`melox.keystore.path`、`melox.store.password`、`melox.key.password`、`melox.key.alias`），且提交信息以 `[milu-release] ` 开头时 CI 才会产出签名正式包。

## 致谢

本项目基于以下项目与工作，感谢所有贡献者：

- [觅律 Melox](https://github.com/Inefy-03/Melox) - 播放器基础与 Miuix 界面
- [弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android) - 网易云音乐账号、搜索、播放解析、歌词与首页布局参考
- [Miuix](https://github.com/compose-miuix-ui/miuix) - UI 组件与设计体系
- [AndroidX Media3](https://developer.android.com/media/media3) - 媒体播放与系统媒体会话
- [Salt Player](https://github.com/Moriafly/SaltPlayerSource) - 播放器界面与交互参考
- [Halcyon](https://github.com/Kifranei/Halcyon) - 播放页背景流光与进度条辉光参考
- [MeiloX](https://github.com/MeiloX/MeiloX) / [Bell](https://github.com/6xingyv/bell) - 智能过渡混音功能参考
- [accompanist-lyrics-ui](https://github.com/6xingyv/accompanist-lyrics-ui) - 歌词界面与渲染参考

## 许可

本项目遵循 AGPL-3.0-or-later，详见 [LICENSE](./LICENSE)。本项目是觅律 Melox 的衍生版本，并非上游官方发布版本。部分平台适配代码基于 AuraPlayer / AliveSmusic（AGPL-3.0-or-later）改编，具体来源见各源文件及 [NOTICE](./NOTICE)。网易云音乐支持应用内播放；其他平台当前提供官方服务跳转，不在应用内解析音源。
