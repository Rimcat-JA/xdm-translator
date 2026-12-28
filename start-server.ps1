# スマホアプリ用のサーバーを起動する。初回やスマホを替えたときは -Pair を付ける
param([switch]$Pair)
$ErrorActionPreference = 'Stop'
$port = 8765
# 二重に起動すると、後から起動した側の終了処理が動作中のサーバーの中継まで消してしまう
if (Get-NetTCPConnection -State Listen -LocalPort $port -LocalAddress 127.0.0.1 -ErrorAction SilentlyContinue) {
    throw 'サーバーはすでに起動しています。起動し直すときは、先に動いているほうの画面で Ctrl+C を押してください。'
}
# 自分のTailscaleネットワーク内だけに中継する。インターネットには公開されない
tailscale serve --bg --tcp=$port "tcp://127.0.0.1:$port" | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Tailscaleの設定に失敗しました。Tailscaleが起動しているか確認してください。' }
Write-Host "スマホに入力するアドレス: $((tailscale ip -4 | Select-Object -First 1).Trim()):$port"
$nodeArgs = @((Join-Path $PSScriptRoot 'host\server.mjs'))
if ($Pair) { $nodeArgs += '--pair' }
try { & node.exe $nodeArgs } finally { tailscale serve --tcp=$port off | Out-Null }
