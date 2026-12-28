package io.github.rimcatja.xdm

/**
 * Xアプリは1つの発言を「名前: 本文。時刻。既読。」という読み上げ用の1文にまとめて渡してくる。
 * そこから本文だけを取り出す。Xの文言が変わったら、ここを直す。
 */
object RowText {
    // 新しい発言では、時刻の代わりに「9分」のような経過時間になることがある
    private const val AGE = "(?:たった今|今|just now|now|\\d{1,3}\\s?(?:秒|分|時間|日|週間|か月|ヶ月|年|[smhdwy]|min|hr)(?:間)?\\s?(?:前|ago)?)"
    private const val TIME = "(?:[^。\\n]{0,20}\\d{1,2}:\\d{2}[^。\\n]{0,6}|$AGE)"
    private const val READERS = "(?:既読ユーザー|既読者|Read by|Seen by)"
    private val NAMED = Regex("^([^\\n]{1,60}?): (.*)$", RegexOption.DOT_MATCHES_ALL)
    // 続けて送った発言では時刻が空になり、「。。」だけが残る
    private val TAIL = Regex("。(?:$TIME)?。(?:\\s*(?!$TIME。)[^。\\n]{1,20}。?)?\\s*$")
    private val READERS_TAIL = Regex("(?<=。)\\s*$READERS[^\\n]{0,200}$")
    private val READERS_LABEL = Regex("^(?:$READERS.*|(?:既読|Read|Seen)\\s*[:：、,・·(（].*)$", RegexOption.DOT_MATCHES_ALL)
    private val AGE_LABEL = Regex("^$AGE$")
    private val REPLY = Regex("^(.*?)「.*」に対して「(.*)」で[^「」\\n]{0,30}に返信しました.*$", RegexOption.DOT_MATCHES_ALL)
    private val CYRILLIC = Regex("\\p{IsCyrillic}")
    private val ME = Regex("^(あなた|You)(さん)?\\s*([:はが、]|$)")
    private val LABEL = Regex("^(既読|未読|送信済み|送信中.*|Read|Seen|Sent|Delivered|今日|昨日|Today|Yesterday|[月火水木金土日]曜日|(\\d{4}年)?\\d{1,2}月\\d{1,2}日.{0,12}|.{0,12}\\d{1,2}:\\d{2}.{0,6})$")

    /** 読み上げ用の1文でなければ null。 */
    fun parse(text: String): Message? {
        if (READERS_LABEL.matches(text)) return null
        REPLY.find(text)?.let { return Message(from(it.groupValues[1]), it.groupValues[2].trim()) }
        val (name, all) = NAMED.find(text)?.destructured ?: return null
        val readers = READERS_TAIL.find(all)
        val rest = if (readers == null) all else all.substring(0, readers.range.first)
        val tail = TAIL.find(rest) ?: if (readers == null) return null else return Message(from(name), rest.removeSuffix("。").trim())
        return Message(from(name), rest.substring(0, tail.range.first).trim())
    }

    /** 単独で表示される時刻・日付・既読など。 */
    fun isLabel(text: String) = LABEL.matches(text) || READERS_LABEL.matches(text) || AGE_LABEL.matches(text)

    /** 読み上げ用の文として解釈できなくても、発言かもしれないもの。発言を黙って消さないために残す。 */
    fun mayBeMessage(text: String) = NAMED.matches(text) || CYRILLIC.containsMatchIn(text)

    private fun from(prefix: String) = if (ME.containsMatchIn(prefix)) "me" else "them"
}
