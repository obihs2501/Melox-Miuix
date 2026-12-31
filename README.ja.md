<div align="center">

<img src="assets/Melox-icon.png" alt="弥乐 Miuix アイコン" width="96"><br>

# 弥乐 Miuix

#### <a href="https://github.com/Inefy-03/Melox">觅律 Melox</a> をベースにした Android 音楽プレイヤー（<a href="https://github.com/compose-miuix-ui/miuix">Miuix</a> デザイン、NetEase Cloud Music 連携）

![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat&logo=android&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.0-blue?style=flat)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc08-4F6BED?style=flat)
![Media3](https://img.shields.io/badge/Media3-1.12.0--rc01-4F6BED?style=flat)

Language: [中文](./README.md) | [English](./README.en.md) | **日本語**

</div>

---

## 概要

弥乐 Miuix は [觅律 Melox](https://github.com/Inefy-03/Melox) のフォークです。再生画面、歌詞、Miuix UI を引き継ぎ、[弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android) を参考に NetEase Cloud Music のオンライン機能を追加しています。このブランチはオンライン専用プレイヤーであり、ローカル音源のスキャンや再生は含みません。

アプリケーション ID は `com.milu.music` で、元の Melox と別アプリとして共存できます。

## 主な機能

- NetEase Cloud Music オンライン再生：QR / 電話番号 / Web ログイン、検索、毎日のおすすめ、新曲、ランキング、プレイリスト、プライベートローム、レーダー、ポッドキャスト、ラジオ、ハートモード、類似曲
- アルバム詳細とアーティストページ（人気曲、アルバム、全曲のページング読み込み）
- マルチプラットフォーム音源：右上のメニューで切り替え。Bilibili、QQ 音楽、Kugou、Kuwo、Bodian はアプリ内検索と再生に対応（無料曲は直接再生、Bilibili 以外で再生できない場合はインポート済みの LX カスタム音源で解決を試行）。切り替え時は再生を停止し前のキューを消去
- オーディオキャッシュ：上限を設定可能（無制限を含む）、ワンタップで削除
- クラウドプレイリスト管理、プレイリスト選択
- クラウド歌詞（逐語歌詞、翻訳、ルビ）
- LX カスタム音源スクリプト
- Miuix ホーム／再生画面、グラス UI、カスタム背景（性能最適化済み）
- `arm64-v8a` のみ

## 動作環境

- Android 9（API 28）以上
- グラス効果には Android 13 以上

## ダウンロード

- [Releases](https://github.com/obihs2501/Melox-Miuix/releases)
- APK 名：`MiluMiuix-<バージョン>-arm64-v8a-release.apk`
- 現在のバージョン：`2.2.1`

## ビルド

GitHub Actions（`.github/workflows/milu-baseline.yml`）でビルドします。ローカルでは Android SDK 37.2、NDK 30.0.16248370、JDK 21 を用意して：

```bash
./gradlew :app:assembleDebug
```

リリースビルドには `local.properties` の署名設定と、`[milu-release] ` で始まるコミットメッセージが必要です。

## クレジット

- [觅律 Melox](https://github.com/Inefy-03/Melox) - ベースとなるプレイヤーと Miuix UI
- [弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android) - NetEase Cloud Music 連携とホームレイアウトの参考
- [Miuix](https://github.com/compose-miuix-ui/miuix) - UI コンポーネント
- [AndroidX Media3](https://developer.android.com/media/media3) - メディア再生
- [Salt Player](https://github.com/Moriafly/SaltPlayerSource)、[Halcyon](https://github.com/Kifranei/Halcyon)、[MeiloX](https://github.com/MeiloX/MeiloX) / [Bell](https://github.com/6xingyv/bell)、[accompanist-lyrics-ui](https://github.com/6xingyv/accompanist-lyrics-ui) - UI・再生の参考

## ライセンス

AGPL-3.0-or-later（[LICENSE](./LICENSE)）。本プロジェクトは派生フォークであり、上流の公式リリースではありません。プラットフォームのメタデータ／引き継ぎアダプターの一部は AuraPlayer / AliveSmusic の AGPL-3.0-or-later コードを参考にしており、各ファイルと [NOTICE](./NOTICE) に出典を記載しています。アプリ内で再生できるのは現在 NetEase のみで、他のサービスは公式アプリまたはウェブサイトへ引き継ぎます。
