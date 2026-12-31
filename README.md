<div align="center">

<img src="assets/Melox-icon.png" alt="弥乐 Miuix 应用图标" width="96"><br>

# 弥乐 Miuix

#### 基于 <a href="https://github.com/Inefy-03/Melox">觅律 Melox</a> 的 Android 音乐播放器分支，采用 <a href="https://github.com/compose-miuix-ui/miuix">Miuix</a> 设计，支持网易云音乐、QQ 音乐、酷狗概念版、酷我、波点与哔哩哔哩多平台在线播放

![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat&logo=android&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.0-blue?style=flat)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc08-4F6BED?style=flat)
![Media3](https://img.shields.io/badge/Media3-1.12.0--rc01-4F6BED?style=flat)

Language: **中文** | [English](./README.en.md) | [日本語](./README.ja.md)

</div>

---

## 项目简介

弥乐 Miuix 是 [觅律 Melox](https://github.com/Inefy-03/Melox) 的一个分支，保留其播放页、歌词与 Miuix 界面体系，并参考 [弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android)、AuraPlayer、AliveSmusic 等项目构建了完整的多平台音乐体验。本分支为在线播放器，不扫描本地设备音频文件（但提供本地下载与本地歌单管理）。

与觅律使用不同的应用包名（`com.milu.music`），因此可与觅律同时安装，互不覆盖数据。

## 支持的平台与登录方式

右上角平台选择器可随时切换主平台，另有独立的 **ASMR 空间**（AList 音源）。切换平台会停止当前播放并清空旧队列，重启应用后记住当前平台。

| 平台 | 登录方式 | 首页 / 发现 | 账号播放与会员 | 特色能力 |
| --- | --- | --- | --- | --- |
| 网易云音乐 | 扫码 / 手机号 / 网页授权 | 日推、新歌、榜单、推荐歌单、私人漫游、雷达、播客 | 账号优先解析 | 专辑/歌手详情、云歌单、喜欢、歌词翻译与逐字 |
| QQ 音乐 | App 扫码 / Cookie / 网页登录 | 推荐、歌单、榜单、分类 | 绿钻/超级会员账号优先 | 喜欢（我喜欢）、加入 QQ 歌单、查看专辑/歌手曲目 |
| 酷狗概念版 | 概念版 App 扫码 / Cookie | 推荐、榜单、歌单 | 酷狗概念版会员账号优先 | 每日免费领 VIP（自动开关/手动领取）、喜欢、加入云歌单 |
| 酷我音乐 | 扫码登录 / Cookie | 推荐、榜单、歌单 | 登录会员状态显示 | 搜索与在线播放、会员曲目解析 |
| 波点音乐 | 扫码登录 / Cookie | 推荐、分类、榜单 | 波点账号曲库 | 搜索与在线播放 |
| 哔哩哔哩 | App 扫码 / Cookie / 网页登录 | 推荐、音乐分区、热门 | 大会员状态显示 | **多 P 视频自动展开为分 P 曲目（每 P 显示独立歌名与歌手）**、CC 字幕/匹配歌词、加入 B 站收藏夹 |

## 主要功能

### 多平台搜索与智能回退
- **统一跨平台搜索**：搜索时在同一个列表中聚合网易云、QQ、酷狗概念版、酷我、波点、B 站的结果，每行标注来源平台。
- **原唱与相关度排序**：按标题匹配度、跨平台歌手共识与版本标记排序，把原唱排在前面，自动降低「女声版 / 童声 / 钢琴版 / DJ / Live / 翻唱」等改编版本的权重。
- **严格跨平台回退与 LX 音源**：当某平台因版权无法播放时，优先在其它音乐平台匹配**同名 + 同歌手 + 相近时长**的原版录音（绝不拿同歌名不同歌手或翻唱顶替）；仍失败时才尝试已导入的 **LX 自定义音源**。

### 在线歌曲「更多（⋮）」扩展菜单
播放页右下角 `⋮` 以及搜索结果行右侧的 `⋮` 均已适配各平台在线歌曲，参考 AliveSmusic / AuraPlayer 的曲目操作面板：
- **平台收藏**：QQ 音乐「我喜欢」、酷狗概念版「我喜欢」（自动读取歌单列表）；
- **加入平台歌单 / B 站收藏夹**：QQ 自建歌单、酷狗概念版云歌单、B 站收藏夹（调用官方写接口）；
- **本地歌单与队列**：加入本地歌单（内置歌单选择器，无需登录网易云，支持新建歌单）、加入播放队列、下一首播放；本地歌单中的在线曲目可直接播放；
- **下载到本地**：下载到系统音乐目录 `Music/Melox`（通过 MediaStore，Android 10+ 无需存储权限），并自动保存同名 `.lrc` 歌词；
- **查看专辑 / 歌手**：QQ 音乐在应用内弹窗展示专辑曲目或歌手热门歌曲并可播放/加入队列，其它平台搜索该歌手曲目；
- **歌词偏移校准**：以 ±100 ms / ±500 ms 步进微调歌词进度（或一键归零），按曲目持久化保存并实时刷新播放页歌词，解决 B 站 CC 字幕或匹配歌词进度对不上的问题；
- **复制歌词 / 歌曲信息 / 网页打开与分享**：一键复制纯文本歌词、查看时长与链接详情、跳转平台官方网页或系统分享。

### 账号与会员状态
- 设置 →「平台与账号」中每个平台行直接显示昵称与**会员徽章**（QQ 绿钻 / 豪华绿钻 / 超级会员、网易云黑胶 VIP / 黑胶 SVIP / 音乐包、B 站大会员 / 年度大会员、酷狗概念版 VIP / SVIP 及到期日期、酷我 VIP）；
- 点开对应平台账号弹窗可查看详细会员状态、切换账号、导入 Cookie 或退出登录；
- **酷狗概念版每日领 VIP** 开关位于酷狗概念版账号弹窗内（默认关闭，不与平台账号同级），也支持「立即领取今日 VIP」手动领取。

### 播放与界面
- 音频缓存：可设置缓存上限（含「不限」），边播边缓存并支持一键清理；
- 歌词：云端歌词、B 站 CC 字幕与跨平台歌词匹配、逐字歌词、翻译与音译、自定义歌词偏移；
- 界面：Miuix `0.9.5-rc08` 风格首页、播放页、液态玻璃效果、自定义界面背景，列表底部已为悬浮迷你播放器预留安全间距；
- 当前 APK 仅提供 `arm64-v8a`。

## 运行要求

- Android 9（API 28）或更高版本
- 液态玻璃等运行时视觉效果需要 Android 13+

## 下载与安装

- 正式版 Release：[Releases](https://github.com/obihs2501/Melox-Miuix/releases)（提交信息以 `[milu-release] ` 开头时 CI 产出签名正式包，命名 `MiluMiuix-<版本>-arm64-v8a-release.apk`）
- 开发版 CI 构建：推送到 `main` 分支会触发 `.github/workflows/milu-baseline.yml`，完成后在对应 Actions Run 的 Artifacts 中下载 **`MiluMiuix-main-<短提交号>-debug`**（arm64-v8a debug 包，debug 签名，可直接覆盖安装同签名版本）。
- 当前版本：`2.3.0`

## 从源码构建

项目通过 GitHub Actions 构建（`.github/workflows/milu-baseline.yml`，包含 JVM 单元测试、保护目录与源码规范校验、APK ABI/manifest/签名校验）。在配置好 Android SDK 37.2、NDK 30.0.16248370 与 JDK 21 的机器上也可执行：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Release 构建需要在 `local.properties` 中配置签名信息（`melox.keystore.path`、`melox.store.password`、`melox.key.password`、`melox.key.alias`）。

## 合规与音源说明

- 本项目不内置任何绕过 DRM 或破解付费/会员限制的代码；VIP 曲目优先使用用户自己登录的会员账号播放。
- 签名后的临时播放地址只保存在内存中，不写入播放队列持久化快照；日志不输出 Cookie、Token 或带签名的 URL。
- LX 自定义音源脚本需用户自行导入；跨平台回退只匹配原版录音，避免「点 A 歌手播 B 歌手翻唱」的问题。

## 致谢

本项目基于以下项目与工作，感谢所有贡献者：

- [觅律 Melox](https://github.com/Inefy-03/Melox) - 播放器基础与 Miuix 界面
- [弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android) - 网易云音乐账号、搜索、播放解析、歌词与首页布局参考
- [AuraPlayer](https://github.com/ColdP/AuraPlayer) / [AliveSmusic](https://github.com/1989930042-pixel/AliveSmusic) - 多平台音源协议、酷狗概念版、QQ / 酷我 / 波点适配与曲目操作菜单参考（AGPL-3.0-or-later）
- [MeiloB](https://github.com/Alittlejelly/MeiloB) - B 站音乐播放与多 P 适配参考
- [HyperSona](https://github.com/TerryMifan0406/HyperSona-bdmusic) - 右上角平台切换交互参考
- [Miuix](https://github.com/compose-miuix-ui/miuix) - UI 组件与设计体系
- [AndroidX Media3](https://developer.android.com/media/media3) - 媒体播放与系统媒体会话
- [Salt Player](https://github.com/Moriafly/SaltPlayerSource) - 播放器界面与交互参考
- [Halcyon](https://github.com/Kifranei/Halcyon) - 播放页背景流光与进度条辉光参考
- [MeiloX](https://github.com/MeiloX/MeiloX) / [Bell](https://github.com/6xingyv/bell) - 智能过渡混音功能参考
- [accompanist-lyrics-ui](https://github.com/6xingyv/accompanist-lyrics-ui) - 歌词界面与渲染参考

## 许可

本项目遵循 AGPL-3.0-or-later，详见 [LICENSE](./LICENSE)。本项目是觅律 Melox 的衍生版本，并非上游官方发布版本。部分平台适配代码基于 AuraPlayer / AliveSmusic 等 AGPL-3.0-or-later 项目改编，具体来源见各源文件及 [NOTICE](./NOTICE)。
