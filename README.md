# X DM 翻訳

PCのChromeで開いたXのDMを日本語に訳し、日本語の返信をロシア語にして入力欄へ入れます。送信は自分で行います。

## 注意

- 個人が作った非公式ツールで、X CorpともAnthropicとも関係ない。
- Xは自動操作を規約で制限している。このツールは送信を自動化しないが、アカウントが制限される可能性がないとは言えない。自己責任で使うこと。
- 相手の発言もAnthropicに送られる。相手のプライバシーに配慮すること。
- 翻訳は間違うことがある。送信前に逆翻訳で確認すること。
- 各自のClaudeアカウントでCLIにログインして使う。

## 導入

1. Claude Code CLIを入れてログインする
   - `irm https://claude.ai/install.ps1 | iex`
   - `& "$HOME\.local\bin\claude.exe" auth login`
2. `powershell -ExecutionPolicy Bypass -File .\install.ps1` を実行する(Node.jsが必要)
3. Chromeで `chrome://extensions` を開き、「デベロッパー モード」をオンにして「パッケージ化されていない拡張機能を読み込む」で `%USERPROFILE%\xdm-translator\extension` を選ぶ
4. XのDMを開き、ツールバーの「X DM 翻訳」を押す

## 動作

- パネルを開いている間だけ動き、キリル文字を含む発言だけを翻訳する。
- 発言と、返信の翻訳に使う直近8件までの文脈は、CLI経由でAnthropicに送られる。
- 日本語を書いてEnterを押すと、訳文がDMの入力欄に入る。書きかけの文章があるときは確認を出す。
- 訳文はパネルを閉じると消える。保存するのは会話ごとの口調設定、モデルの設定だけ。
- 画像内の文字は翻訳しない。

## 構成

- `extension/content.js`: DM画面の読み取りと入力欄への挿入。XのHTMLが変わったら、ここの `data-testid` を直す
- `extension/panel.js`: サイドパネル
- `host/host.mjs`: Claude Code CLIを常駐させる中継プログラム

ファイルを変更したら `install.ps1` を再実行し、`chrome://extensions` で拡張を再読み込みする。
登録の解除は `uninstall.ps1`。

## ライセンス

[MIT](LICENSE)
