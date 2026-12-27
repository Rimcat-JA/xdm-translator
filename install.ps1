# ファイルをユーザーフォルダへ置き、Chromeに中継プログラムを登録する(管理者権限は不要)
param([string]$Destination = (Join-Path $env:USERPROFILE 'xdm-translator'))
$ErrorActionPreference = 'Stop'
$name = 'com.xdm.translator'
$node = (Get-Command node.exe).Source
$id = (Get-Content (Join-Path $PSScriptRoot 'extension-id.txt') -Raw).Trim()

New-Item -ItemType Directory -Force $Destination | Out-Null
if ((Resolve-Path $Destination).Path -ne $PSScriptRoot) {
    foreach ($item in 'host', 'extension', 'extension-id.txt', 'install.ps1', 'uninstall.ps1', 'start-server.ps1', 'README.md') {
        Copy-Item (Join-Path $PSScriptRoot $item) $Destination -Recurse -Force
    }
}
$hostDir = Join-Path $Destination 'host'
$utf8 = New-Object System.Text.UTF8Encoding $false
$bat = Join-Path $hostDir 'run.bat'
[IO.File]::WriteAllText($bat, "@echo off`r`nchcp 65001 >nul`r`n`"$node`" `"%~dp0host.mjs`"`r`n", $utf8)
$manifest = Join-Path $hostDir "$name.json"
$json = @{ name = $name; description = 'X DM translator'; path = $bat; type = 'stdio'; allowed_origins = @("chrome-extension://$id/") } | ConvertTo-Json
[IO.File]::WriteAllText($manifest, $json, $utf8)

$key = "HKCU:\Software\Google\Chrome\NativeMessagingHosts\$name"
New-Item -Path $key -Force | Out-Null
Set-ItemProperty -Path $key -Name '(default)' -Value $manifest
Write-Host "OK: $(Join-Path $Destination 'extension')"
