# 弥乐 Miuix

基于 [MeloX-Android](https://github.com/MeloX-Third/MeloX-Android) 的 Miuix 风格音乐客户端。界面设计参考 [Inefy-03/Melox](https://github.com/Inefy-03/Melox) 与 [Miuix](https://github.com/compose-miuix-ui/miuix)。

## 使用

- **首页**　游客可听华语热门。在首页或设置登录网易云音乐后，首页显示每日推荐和歌单。
- **歌曲**　搜索网易云曲库，点击列表底部加载更多。歌曲行右侧菜单可收藏、下一首播放或追加到队列。
- **音乐库**　查看最近播放、创建和收藏的歌单。切换账号后会重新加载。
- **播放**　点击或上拖迷你栏展开，左右滑动迷你栏切歌。点封面查看歌词，点同步歌词跳到对应时间。播放页可调整音量、定时、随机和循环模式。
- **设置**　开启「无版权时自动换源」后，网易云缺少可用音频时优先尝试酷狗概念版，再尝试其他已启用的内置平台。可在「备用音源」单独扫码登录酷狗概念版。该开关默认关闭。

四个标签页和播放页采用 Miuix，界面与手势参考觅律 `fae1eb2`。账号认证、音质等详细设置及「更多弥乐功能」复用弥乐页面。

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
