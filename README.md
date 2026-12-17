# 弥乐 Miuix

`android/milu` 直接使用 [觅律 Inefy-03/Melox 的 fae1eb2 版本](https://github.com/Inefy-03/Melox/tree/fae1eb228aa47ffa74e9166aa2bdba9ed01f248f) 的 Kotlin 源码和资源，包括启动页、首页、曲库、设置子页、玻璃搜索、迷你播放器、全屏播放器、歌词和动画。[弥乐 MeloX-Android](https://github.com/MeloX-Third/MeloX-Android) 提供账号认证、网易云曲库和播放地址解析。

## 使用

- **设置**　登录网易云音乐，选择在线播放音质。账号认证沿用弥乐的登录流程。可选登录酷狗概念版，和普通酷狗账号分开保存。
- **首页**　游客浏览华语热门。登录后显示每日推荐和个人歌单。云歌单支持浏览、搜索、排序和播放，管理操作仅对本地歌单开放。
- **歌曲**　点击搜索图标，输入歌名或歌手。先列出网易云结果，再列出匹配的本地歌曲。点「加载更多」翻页。在线听歌无需扫描本地歌曲。
- **播放**　点击歌曲播放，点击迷你栏展开播放器。在线歌曲的更多菜单可加入队列、添加到本地歌单或同步网易云喜欢状态。
- **备用音源**　在设置中开启「无版权时自动换源」，网易云无法提供可播放音频时优先尝试酷狗概念版，随后按内置顺序尝试其他可用平台。默认关闭。

只播放当前账号或匿名状态可用的音频，不绕过会员或版权限制。当前播放器未接入第三方解析服务。队列保存歌曲编号与展示信息，不保存登录凭证和临时音频地址。

## 构建与安装

需要 Android 9 或更高版本的 arm64-v8a 设备。正式包名为 `com.obihs2501.melox.miuix`，调试包名带 `.dev` 后缀。开发分支的调试包见 [GitHub Actions](https://github.com/obihs2501/Melox-Miuix/actions/workflows/build.yml)，选择对应提交成功的构建，下载 `Melox-Miuix-debug`。

构建使用 JDK 21 和 Android SDK 37.2。工作流先运行单元测试，再执行 `:app:assembleDebug` 并检查 APK 启动入口与 ABI。当前使用 Maven 发布的 Compose 和 Media3，未导入觅律的定制 AAR、BeatNet 模型和原生预测库。自动混音使用频谱分析后备路径。

## 许可证与致谢

本项目按 GPLv3 发布，保留上游 MeloX-Android 的 LICENSE 与第三方声明。

- [MeloX-Android](https://github.com/MeloX-Third/MeloX-Android) — 弥乐 Android 客户端（GPLv3）
- [Melox](https://github.com/Inefy-03/Melox) — 觅律界面与播放模块，见 [GPLv3](android/milu/LICENSE)
- [Miuix](https://github.com/compose-miuix-ui/miuix) — 界面组件与玻璃效果，见 [Apache-2.0](android/milu/MIUIX-LICENSE)
- [MeloX](https://github.com/youshen2/MeloX) — 原版 iOS / macOS 项目
- [AndroidX Media3](https://developer.android.com/media/media3) — 播放与媒体会话
