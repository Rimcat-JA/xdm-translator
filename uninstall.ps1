# Chromeへの登録だけを外す。ファイルと拡張は手動で削除する
$key = 'HKCU:\Software\Google\Chrome\NativeMessagingHosts\com.xdm.translator'
if (Test-Path $key) { Remove-Item $key }
Write-Host 'OK'
