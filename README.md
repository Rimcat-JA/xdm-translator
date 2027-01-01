# X DM 翻訳

XのDMを日本語に訳し、日本語の返信をロシア語にして入力欄へ入れます。送信は自分で行います。

- **PC(Windows / Mac):** Chrome拡張
- **Android:** Xアプリに重ねて表示するアプリ(試作版)。翻訳はWindows PCで行う

## 注意

- 個人が作った非公式ツールで、X CorpともAnthropicとも関係ない。
- Xは自動操作を規約で制限している。このツールは送信を自動化しないが、アカウントが制限される可能性がないとは言えない。自己責任で使うこと。
- 相手の発言もAnthropicに送られる。相手のプライバシーに配慮すること。
- 翻訳は間違うことがある。送信前に逆翻訳で確認すること。
- 各自のClaudeアカウントでCLIにログインして使う。

## 導入(Windows)

1. Claude Code CLIを入れてログインする
   - `irm https://claude.ai/install.ps1 | iex`
   - `& "$HOME\.local\bin\claude.exe" auth login`
2. `powershell -ExecutionPolicy Bypass -File .\install.ps1` を実行する(Node.jsが必要)
3. Chromeで `chrome://extensions` を開き、「デベロッパー モード」をオンにして「パッケージ化されていない拡張機能を読み込む」で `%USERPROFILE%\xdm-translator\extension` を選ぶ
4. XのDMを開き、ツールバーの「X DM 翻訳」を押す

## 導入(Mac)

Macの実機ではまだ確認していない。

1. [Node.js](https://nodejs.org/) 20以降と、Claude Code CLIを入れてログインする
   - `curl -fsSL https://claude.ai/install.sh | bash`
   - `~/.local/bin/claude auth login`
2. このリポジトリのフォルダで `bash install.sh` を実行する
3. Chromeで `chrome://extensions` を開き、「デベロッパー モード」をオンにして「パッケージ化されていない拡張機能を読み込む」で、ホームフォルダの `xdm-translator/extension` を選ぶ(選択画面で Shift+Command+H を押すとホームに移る)
4. XのDMを開き、ツールバーの「X DM 翻訳」を押す

Node.jsやCLIを入れ直して動かなくなったら、`bash install.sh` をもう一度実行する。

## 導入(Android)

Android 10以降が対象。Windows PCの導入を先に済ませ、使う間はPCの電源を入れておく。

1. PCとスマホの両方に[Tailscale](https://tailscale.com/)を入れ、同じアカウントでログインする
2. PCで `powershell -ExecutionPolicy Bypass -File "$HOME\xdm-translator\start-server.ps1" -Pair` を実行する(2回目からは `-Pair` は不要)
3. [Releases](https://github.com/Rimcat-JA/xdm-translator/releases)のAPKをスマホに入れて開き、表示されたアドレスと8桁のコードを入力する
4. ユーザー補助で「X DM 翻訳」をオンにする。オンにできないときは、アプリ情報の右上メニューから「制限付き設定を許可」を選ぶ
5. Xを開いている間、丸い「訳」ボタンが出る。DMで押すと訳のパネルが開き、✕でボタンに戻る。ボタンは指で動かせる(DMで自動的に開くようにする設定もある)

APKを自分でビルドするには、JDK 21、Gradle、Android SDK 36が要る: `cd android` してから `gradle assembleRelease`

- サーバーは `127.0.0.1` だけで待ち受け、Tailscaleのネットワーク内にだけ中継される。インターネットには公開されない。
- ユーザー補助は強い権限で、仕組みの上では他のアプリの画面も読める。このアプリが発言を読むのは、Xアプリと、ブラウザで開いた x.com だけ。
- 何も出ないときは、アプリ情報でバッテリーの制限をなくし、自動起動をオンにする。Xiaomi系のスマホでは、Xの表示中にこのアプリが止められることがある。
- それでも動かないときは、アプリの「動かないとき」から診断を共有できる。発言の文字は伏せるが、最近表示したアプリの名前は含まれる。
- `host/token.txt` はPCにつなぐための鍵なので、人に渡さない。作り直すには、削除して `-Pair` で起動する。

## 動作

- パネルを開いている間だけ動き、キリル文字を含む発言だけを翻訳する。
- 発言と、返信の翻訳に使う直近8件までの文脈は、CLI経由でAnthropicに送られる。
- 日本語を書いてEnterを押すと、訳文がDMの入力欄に入る。書きかけの文章があるときは確認を出す。
- 訳文はパネルを閉じると消える。保存するのは会話ごとの口調設定、モデルの設定だけ。
- 画像内の文字は翻訳しない。

## 構成

- `extension/content.js`: DM画面の読み取りと入力欄への挿入。XのHTMLが変わったら、ここの `data-testid` を直す
- `extension/panel.js`: サイドパネル
- `host/translator.mjs`: Claude Code CLIを常駐させて翻訳する共通部分
- `host/host.mjs`: Chrome拡張との接続
- `host/server.mjs`: Androidアプリとの接続
- `android/`: Androidアプリ。XアプリのUIが変わったら `ScreenReader.kt` (画面の見分け方) と `RowText.kt` (発言の取り出し方) を直す

ファイルを変更したら `install.ps1`(Macは `bash install.sh`)を再実行し、`chrome://extensions` で拡張を再読み込みする。
登録の解除は `uninstall.ps1`(Macは `bash uninstall.sh`)。

## ライセンス

[MIT](LICENSE)
