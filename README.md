# Legacymail

Android 1.5 (API 3) 以降で動く、TLS 1.2対応の軽量テキストメールクライアントです。

## APKの入手
GitHubの **Actions** タブ → 最新の `build` → **Artifacts** の `legacymail-apk` をダウンロードして展開し、
`legacymail.apk` を端末にインストールします (端末側で「提供元不明のアプリ」を許可)。

## 設定
- **Gmail**: 2段階認証を有効にして[アプリパスワード](https://myaccount.google.com/apppasswords)を作り、それを入力します。
- **Yahoo! JAPAN**: Web版の設定でIMAPアクセスを有効にします。ユーザー名はYahoo! JAPAN IDです。
- 端末の**日付と時刻**がずれていると証明書の検証に失敗します。
- 接続テストはハンドシェイクと認証のログを画面下部に表示します。

## キー操作
| 画面 | 操作 |
|---|---|
| 受信トレイ | Menu+R 更新 / Menu+C 新規作成 / Menu+A 設定 |
| 閲覧 | Menu+R 返信 |
| 作成 | Alt+Enter または Menu+S 送信 |

## 仕組み
- TLS: Bouncy Castle の低レベルAPI (TLS 1.2、SNI)。Android内蔵の `org.bouncycastle` と衝突しないよう
  jarjarで `ahahanoda.bc` に移し、ProGuardで未使用コードを削除しています。
- 証明書: `assets/certs/` のルート証明書で独自に検証します (端末の証明書ストアは使いません)。
- IMAP/SMTP/MIMEは自前実装。添付ファイルはダウンロードせず、本文は先頭48KBまで取得します。

## 制限
- 受信トレイ (INBOX) のみ。プッシュ受信、削除、添付の保存はありません。
- パスワードはアプリ専用領域に平文で保存します。root化端末などでは読み取られる可能性があるため、
  アプリパスワードを使い、不要になったら無効化してください。

## ビルド
`build.sh` がSDKツール (aapt / javac / dx / apksigner) を直接使います。
署名鍵を固定したい場合は、リポジトリのSecretsに `KEYSTORE_BASE64` `KEYSTORE_PASSWORD` `KEY_ALIAS` を登録してください。
未登録の場合はデバッグ鍵を生成してActionsのキャッシュに保存します (キャッシュが消えると鍵が変わり、
上書きインストールには一度アンインストールが必要になります)。
