package io.github.rimcatja.xdm

/**
 * Xアプリは1つの発言を「名前: 本文。時刻。既読。」という読み上げ用の1文にまとめて渡してくる。
 * そこから本文だけを取り出す。Xの文言が変わったら、ここを直す。
 */
object RowText {
    private const val TIME = "[^。\\n]{0,20}\\d{1,2}:\\d{2}[^。\\n]{0,6}"
    private val NAMED = Regex("^([^\\n]{1,60}?): (.*)$", RegexOption.DOT_MATCHES_ALL)
    // 続けて送った発言では時刻が空になり、「。。」だけが残る
    private val TAIL = Regex("。(?:$TIME)?。(?:\\s*[^。\\n]{1,20}。?)?\\s*$")
    private val REPLY = Regex("^(.*?)「.*」に対して「(.*)」で[^「」\\n]{0,30}に返信しました.*$", RegexOption.DOT_MATCHES_ALL)
    private val ME = Regex("^(あなた|You)(さん)?\\s*([:はが、]|$)")
    private val LABEL = Regex("^(既読|未読|送信済み|送信中.*|Read|Seen|Sent|Delivered|今日|昨日|Today|Yesterday|[月火水木金土日]曜日|(\\d{4}年)?\\d{1,2}月\\d{1,2}日.{0,12}|.{0,12}\\d{1,2}:\\d{2}.{0,6})$")

    /** 読み上げ用の1文でなければ null。 */
    fun parse(text: String): Message? {
        REPLY.find(text)?.let { return Message(from(it.groupValues[1]), it.groupValues[2].trim()) }
        val (name, rest) = NAMED.find(text)?.destructured ?: return null
        val tail = TAIL.find(rest) ?: return null
        return Message(from(name), rest.substring(0, tail.range.first).trim())
    }

    /** 単独で表示される時刻・日付・既読など。 */
    fun isLabel(text: String) = LABEL.matches(text)

    private fun from(prefix: String) = if (ME.containsMatchIn(prefix)) "me" else "them"
}
