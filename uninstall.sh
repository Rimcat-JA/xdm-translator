#!/bin/bash
# Mac用。Chromeへの登録だけを外す。ファイルと拡張は手動で削除する
rm -f "$HOME/Library/Application Support/Google/Chrome/NativeMessagingHosts/com.xdm.translator.json"
echo 'OK'
