#!/bin/bash
# Mac用。ファイルをホームフォルダへ置き、Chromeに中継プログラムを登録する(管理者権限は不要)
# macOS標準の bash 3.2 で動くように書くこと
set -euo pipefail
name='com.xdm.translator'
src="$(cd "$(dirname "$0")" && pwd -P)"
dest="${1:-$HOME/xdm-translator}"

if [ "$(uname)" != Darwin ]; then
  echo 'これはMac用です。Windowsでは install.ps1 を使ってください。' >&2
  exit 1
fi
node="$(command -v node || true)"
if [ -z "$node" ]; then
  echo 'Node.jsが見つかりません。https://nodejs.org/ から入れて、ターミナルを開き直してください。' >&2
  exit 1
fi
# fnmのリンクはターミナルを閉じると消えるので、実体の場所を使う。Homebrewの実体は更新で消えるので、リンクのまま使う
case "$node" in *fnm_multishells*) node="$("$node" -p process.execPath)" ;; esac
if ! "$node" -e 'process.exit(Number(process.versions.node.split(".")[0]) >= 20 ? 0 : 1)'; then
  echo "Node.js 20以降が必要です(今は $("$node" -v))。" >&2
  exit 1
fi

mkdir -p "$dest"
dest="$(cd "$dest" && pwd -P)"
if [ "$dest" != "$src" ]; then
  for item in host extension extension-id.txt install.sh uninstall.sh README.md; do
    cp -R "$src/$item" "$dest/"
  done
fi

# Chromeから起動されるとターミナルのPATHは引き継がれないので、今見つかった場所を書き込んでおく
dirs="$(dirname "$node")"
claude="$(PATH="$PATH:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin" command -v claude || true)"
if [ -n "$claude" ]; then dirs="$dirs:$(dirname "$claude")"; fi
run="$dest/host/run.sh"
{
  echo '#!/bin/bash'
  printf 'export PATH=%q:"$PATH"\n' "$dirs"
  printf 'exec %q %q\n' "$node" "$dest/host/host.mjs"
} > "$run"
chmod 755 "$run"

hosts="$HOME/Library/Application Support/Google/Chrome/NativeMessagingHosts"
mkdir -p "$hosts"
"$node" -e '
  const [file, name, path, id] = process.argv.slice(1);
  const manifest = { name, description: "X DM translator", path, type: "stdio", allowed_origins: [`chrome-extension://${id}/`] };
  require("fs").writeFileSync(file, JSON.stringify(manifest, null, 2));
' "$hosts/$name.json" "$name" "$run" "$(tr -d '[:space:]' < "$src/extension-id.txt")"

echo "OK: $dest/extension"
if [ -z "$claude" ]; then
  echo 'Claude Code CLIが見つかりません。入れてログインしたあと、もう一度このスクリプトを実行してください。' >&2
fi
