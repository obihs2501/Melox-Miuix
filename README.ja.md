<div align="center">

<img src="assets/Melox-icon.png" alt="弥乐 Miuix アイコン" width="96"><br>

# 弥乐 Miuix

#### <a href="https://github.com/Inefy-03/Melox">觅律 Melox</a> をベースにした Android 音楽プレイヤー（<a href="https://github.com/compose-miuix-ui/miuix">Miuix</a> デザイン、NetEase / QQ / 酷狗コンセプト版 / 酷我 / Bodian / Bilibili マルチプラットフォーム対応）

![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat&logo=android&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.0-blue?style=flat)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc08-4F6BED?style=flat)
![Media3](https://img.shields.io/badge/Media3-1.12.0--rc01-4F6BED?style=flat)

Language: [中文](./README.md) | [English](./README.en.md) | **日本語**

</div>

---

## 概要

弥乐 Miuix は [觅律 Melox](https://github.com/Inefy-03/Melox) のフォークです。再生画面、歌詞、Miuix UI を引き継ぎ、[弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android)、AuraPlayer、AliveSmusic などを参考にマルチプラットフォームのオンライン音楽体験を実装しています。端末内のローカル音源スキャンは行いません（ダウンロード機能とローカルプレイリストは利用可能）。

アプリケーション ID は `com.milu.music` で、元の Melox と別アプリとして共存できます。

## 対応プラットフォーム

右上のプラットフォーム選択メニューで切り替えます。別途 **ASMR スペース**（AList 音源）も利用できます。切り替え時は再生を停止しキューを消去し、選択したプラットフォームは次回起動時にも保持されます。

| プラットフォーム | ログイン | ホーム / 発見 | アカウント再生・VIP | 特徴 |
| --- | --- | --- | --- | --- |
| NetEase Cloud Music | QR / 電話番号 / Web | 日推、新曲、ランキング、プレイリスト、プライベートローム等 | アカウント優先で音源解決 | アルバム・アーティスト詳細、クラウドプレイリスト、いいね、翻訳・逐語歌詞 |
| QQ 音楽 | App QR / Cookie / Web | おすすめ、プレイリスト、ランキング | グリーンダイヤモンド / スーパーVIP 優先 | 「いいね」追加、QQ プレイリストへ追加、アルバム・歌手楽曲ダイアログ |
| 酷狗コンセプト版 | コンセプト版 App QR / Cookie | おすすめ、ランキング、プレイリスト | コンセプト版 VIP 優先 | 毎日無料 VIP 受け取り（自動スイッチ／手動）、いいね、クラウドプレイリスト |
| 酷我音楽 | QR / Cookie | おすすめ、ランキング | VIP バッジ表示 | 検索・再生、VIP 曲の解決 |
| 波点音楽 (Bodian) | QR / Cookie | おすすめ、カテゴリ、ランキング | Bodian 楽曲カタログ | 検索とアプリ内再生 |
| Bilibili | App QR / Cookie / Web | おすすめ、音楽パート、人気 | 大会員バッジ表示 | **複数 P 動画を P ごとの楽曲（P ごとの曲名・アーティスト表示）に自動展開**、CC 字幕・歌詞マッチ、B 站お気に入りフォルダ追加 |

## 主な機能

### 横断検索と厳密なフォールバック
- **統合検索リスト**：NetEase、QQ、酷狗コンセプト版、酷我、Bodian、Bilibili の結果を 1 つのリストに統合し、各行に提供元ラベルを表示。
- **オリジナル音源を優先**：曲名一致度、クロスプラットフォームのアーティスト一致度、バージョンマーカーでスコアリングし、「女声版」「童声」「ピアノ版」「DJ」「Live」「カバー」などの派生バージョンを下位に配置。
- **厳密なクロスプラットフォーム回退**：権利の都合で再生できない場合、他の音楽プラットフォームから**同曲名・同アーティスト・近い尺**の原曲を検索（別歌手やカバーでの代替はしません）。見つからない場合のみ、ユーザーがインポートした **LX カスタム音源** を試します。

### オンライン楽曲の「その他（⋮）」メニュー
再生画面右下の `⋮` と検索結果行の `⋮` から利用できます（AliveSmusic / AuraPlayer の楽曲メニューを参考に実装）：
- **プラットフォームのいいね**：QQ 音楽「我喜欢」、酷狗コンセプト版「我喜欢」。
- **プラットフォーム歌単・B 站お気に入り追加**：QQ プレイリスト、酷狗クラウドプレイリスト、Bilibili お気に入りフォルダ。
- **ローカル歌単・キュー**：ローカルプレイリストへ追加（内蔵ピッカー＆新規作成対応、NetEase ログイン不要）、キューに追加、次に再生。ローカル歌単内のオンライン曲もそのまま再生可能。
- **ダウンロード**：MediaStore 経由で `Music/Melox` に保存（Android 10 以降はストレージ権限不要）、同名 `.lrc` 歌詞も保存。
- **アルバム・アーティスト表示**：QQ 音楽はアプリ内ダイアログでアルバム収録曲や人気曲を表示して再生可能。その他のプラットフォームはアーティスト検索を表示。
- **歌詞オフセット調整**：±100 ms / ±500 ms 単位で歌詞タイミングを調整（リセット可）。曲ごとに保存され、再生画面の歌詞に即時反映されます（Bilibili CC 字幕やマッチ歌詞のズレ解消に便利）。
- **歌詞コピー・曲情報・公式ページを開く・共有**。

### アカウントと会員ステータス
- 設定の「プラットフォームとアカウント」に、各プラットフォームのニックネームと**会員バッジ**（QQ グリーンダイヤ／スーパーVIP、NetEase 黒胶 VIP / SVIP、Bilibili 大会員、酷狗コンセプト版 VIP / SVIP と有効期限、酷我 VIP）を表示。
- プラットフォーム行をタップするとアカウントダイアログが開き、会員状態の詳細・再ログイン・Cookie インポート・ログアウトができます。
- **酷狗コンセプト版の毎日 VIP 受け取り** スイッチは酷狗アカウントダイアログ内に配置（デフォルト OFF、「今すぐ受け取る」ボタン付き）。

### 再生・UI
- オーディオキャッシュ（上限設定・「無制限」オプション・ワンタップ削除）。
- 歌詞：クラウド歌詞、Bilibili CC 字幕・歌詞マッチ、逐語歌詞、翻訳・音訳、曲別歌詞オフセット。
- Miuix `0.9.5-rc08` のホーム・再生画面、リキッドグラス、カスタム背景、フローティングミニプレイヤー上部の安全余白。
- `arm64-v8a` のみ。

## 動作環境

- Android 9（API 28）以上
- グラス効果には Android 13 以上

## ダウンロード

- リリース：[Releases](https://github.com/obihs2501/Melox-Miuix/releases)（`[milu-release] ` で始まるコミットで署名付き `MiluMiuix-<バージョン>-arm64-v8a-release.apk` を生成）
- CI ビルド：`main` への push で `.github/workflows/milu-baseline.yml` が実行され、Actions Run の Artifacts に **`MiluMiuix-main-<短いコミットID>-debug`** が出力されます。
- 現在のバージョン：`2.2.1`

## ビルド

GitHub Actions でビルドします（JVM 単体テスト、保護ツリー検証、APK ABI/manifest/署名チェックを含む）。ローカルでは Android SDK 37.2、NDK 30.0.16248370、JDK 21 を用意して：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

リリースビルドには `local.properties` の署名設定と、`[milu-release] ` で始まるコミットメッセージが必要です。

## コンプライアンス

- DRM の回避や有料・会員制限の突破コードは含みません。VIP 曲はユーザー自身のログイン済み会員アカウントで再生します。
- 署名付きの一時再生 URL はメモリ上にのみ保持し、キューの永続化データには書き込みません。Cookie・トークン・署名付き URL をログに出力しません。

## クレジット

- [觅律 Melox](https://github.com/Inefy-03/Melox) - ベースとなるプレイヤーと Miuix UI
- [弥乐 MeloX](https://github.com/MeloX-Third/MeloX-Android) - NetEase Cloud Music 連携とホームレイアウトの参考
- [AuraPlayer](https://github.com/ColdP/AuraPlayer) / [AliveSmusic](https://github.com/1989930042-pixel/AliveSmusic) - マルチプラットフォーム音源プロトコル、酷狗コンセプト版、QQ / 酷我 / Bodian アダプタ、楽曲メニューの参考（AGPL-3.0-or-later）
- [MeiloB](https://github.com/Alittlejelly/MeiloB) - Bilibili 再生・複数 P 対応の参考
- [HyperSona](https://github.com/TerryMifan0406/HyperSona-bdmusic) - 右上のプラットフォーム切り替えの参考
- [Miuix](https://github.com/compose-miuix-ui/miuix) - UI コンポーネント
- [AndroidX Media3](https://developer.android.com/media/media3) - メディア再生
- [Salt Player](https://github.com/Moriafly/SaltPlayerSource)、[Halcyon](https://github.com/Kifranei/Halcyon)、[MeiloX](https://github.com/MeiloX/MeiloX) / [Bell](https://github.com/6xingyv/bell)、[accompanist-lyrics-ui](https://github.com/6xingyv/accompanist-lyrics-ui) - UI・再生の参考

## ライセンス

AGPL-3.0-or-later（[LICENSE](./LICENSE)）。本プロジェクトは派生フォークであり、上流の公式リリースではありません。プラットフォームアダプターの一部は AuraPlayer / AliveSmusic などの AGPL-3.0-or-later コードを参考・改変しており、各ファイルと [NOTICE](./NOTICE) に出典を記載しています。
