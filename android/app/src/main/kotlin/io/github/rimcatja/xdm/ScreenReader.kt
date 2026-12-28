package io.github.rimcatja.xdm

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class Message(val from: String, val text: String)

class Chat(val title: String, val messages: List<Message>, val composer: AccessibilityNodeInfo)

/**
 * XアプリのDM画面を読む。アプリの内部構造は公開されていないため、IDに頼らず位置と役割で判断する。
 * Xの更新で動かなくなったら、まずここを直す。
 */
object ScreenReader {
    const val X_PACKAGE = "com.twitter.android"
    private val BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "org.mozilla.firefox", "com.brave.browser", "com.microsoft.emmx",
        "com.sec.android.app.sbrowser", "com.mi.globalbrowser", "com.opera.browser", "com.vivaldi.browser",
    )
    private val URL_BARS = listOf("url_bar", "mozac_browser_toolbar_url_view", "location_bar_edit_text", "url_field")
    private val X_URL = Regex("^(https?://)?(www\\.|mobile\\.)?(x|twitter)\\.com(/.*)?$", RegexOption.IGNORE_CASE)
    private val X_TITLE = Regex("^(\\(\\d+\\+?\\) )?(.* / )?X$")
    private const val MAX_NODES = 3000
    private val COMPOSER = Regex("message|メッセージ|сообщени|dm|chat", RegexOption.IGNORE_CASE)
    private val NOT_COMPOSER = Regex("search|検索|поиск|tweet|post|ポスト|返信", RegexOption.IGNORE_CASE)

    private class Item(val node: AccessibilityNodeInfo, val rect: Rect, val text: String, val inList: Boolean)

    /** Xアプリか、x.com を開いているブラウザなら true。ブラウザの他のページは読まない。 */
    fun isX(root: AccessibilityNodeInfo, windowTitle: CharSequence?): Boolean {
        val pkg = root.packageName?.toString() ?: return false
        if (pkg == X_PACKAGE) return true
        if (pkg !in BROWSERS && !pkg.startsWith("org.chromium.webapk.")) return false
        val url = URL_BARS.firstNotNullOfOrNull { root.findAccessibilityNodeInfosByViewId("$pkg:id/$it").firstOrNull() }
        if (url != null) return X_URL.matches(url.text?.toString()?.trim().orEmpty())
        // ホーム画面に追加したXにはアドレス欄が無いので、題名で見分ける
        return listOfNotNull(windowTitle, webTitle(root, 0)).any { X_TITLE.matches(it.trim()) }
    }

    private fun webTitle(node: AccessibilityNodeInfo, depth: Int): CharSequence? {
        if (node.className == "android.webkit.WebView") return node.text ?: node.contentDescription
        if (depth > 15) return null
        for (i in 0 until node.childCount) node.getChild(i)?.let { c -> webTitle(c, depth + 1)?.let { return it } }
        return null
    }

    private fun walk(root: AccessibilityNodeInfo): List<Item> {
        val out = ArrayList<Item>()
        var seen = 0
        fun visit(node: AccessibilityNodeInfo, inList: Boolean) {
            if (++seen > MAX_NODES || !node.isVisibleToUser) return
            val rect = Rect().also(node::getBoundsInScreen)
            // 吹き出しは中に部品を持つことがあるので、発言の読み上げ文なら子の有無によらず使う
            val desc = node.contentDescription?.takeIf { node.childCount == 0 || RowText.parse(it.toString().trim()) != null }
            val text = node.text ?: desc
            out += Item(node, rect, text?.toString()?.trim().orEmpty(), inList)
            // Webページ全体は一覧とみなさない。相手の名前もその中にあるため
            val list = inList || (node.isScrollable && !node.isEditable && node.className != "android.webkit.WebView")
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, list) }
        }
        visit(root, false)
        return out
    }

    private fun looksLikeComposer(item: Item, window: Rect): Boolean {
        val n = item.node
        if (!n.isEditable || item.rect.centerY() < window.top + window.height() * 0.3) return false
        val hint = listOfNotNull(n.hintText, n.contentDescription, n.viewIdResourceName?.substringAfter('/'), if (n.isShowingHintText) n.text else null)
            .joinToString(" ")
        if (hint.isNotEmpty()) return COMPOSER.containsMatchIn(hint) && !NOT_COMPOSER.containsMatchIn(hint)
        // Xアプリの入力欄は目印を持たず、空のときだけ中の別の部品に「メッセージ」と出る
        val placeholder = innerText(n, 0)
        if (placeholder.isNotEmpty()) return COMPOSER.containsMatchIn(placeholder) && !NOT_COMPOSER.containsMatchIn(placeholder)
        return false
    }

    private fun innerText(node: AccessibilityNodeInfo, depth: Int): String {
        if (depth > 4) return ""
        return (0 until node.childCount).mapNotNull(node::getChild).joinToString(" ") { c ->
            listOfNotNull(c.text, c.contentDescription, innerText(c, depth + 1).ifEmpty { null }).joinToString(" ")
        }.trim()
    }

    /** 書きかけの文があると目印が消えるので、DM画面の形 (上に会話メニュー、入力欄の左に添付ボタン) で見分ける。 */
    private fun looksLikeDraft(item: Item, items: List<Item>, window: Rect): Boolean {
        val n = item.node
        if (!n.isEditable || n.text.isNullOrEmpty() || n.packageName != X_PACKAGE) return false
        if (item.rect.centerY() < window.top + window.height() * 0.3 || !n.hintText.isNullOrEmpty()) return false
        val menu = items.any { it.node.viewIdResourceName?.substringAfter('/') == "more_menu_button" && it.rect.bottom < window.top + window.height() * 0.2 }
        return menu && items.any { it.node.className?.endsWith("Button") == true && it.rect.right <= item.rect.left && it.rect.bottom > item.rect.top && it.rect.top < item.rect.bottom }
    }

    /** 「戻る」などのボタンやアドレス欄を、相手の名前と取り違えないため。 */
    private fun isControl(n: AccessibilityNodeInfo) =
        n.className?.endsWith("Button") == true || n.parent?.className?.endsWith("Button") == true ||
            n.viewIdResourceName?.substringAfter('/') in URL_BARS

    fun read(root: AccessibilityNodeInfo): Chat? {
        val window = Rect().also(root::getBoundsInScreen)
        val items = walk(root)
        val composer = items.lastOrNull { looksLikeComposer(it, window) } ?: items.lastOrNull { looksLikeDraft(it, items, window) } ?: return null
        val texts = items.filter { it.text.isNotEmpty() && !it.node.isEditable && it.rect.bottom <= composer.rect.top + 8 }
        // スクロールで上端に来た発言を相手の名前と取り違えないよう、一覧の外から探す
        val hasList = texts.any { it.inList }
        val tops = texts.filter { !it.inList && it.rect.top < window.top + window.height() * 0.2 && it.node.text != null && !isControl(it.node) }
        // 一覧と分からないときは、発言の上に重なって後から描かれるほうを名前とみなす
        val header = if (hasList) tops.minByOrNull { it.rect.top } else tops.lastOrNull()
        val rows = ArrayList<Pair<Rect, Message>>()
        // Xアプリの発言はどれも読み上げ用の文になっている。1件でもあれば、そうでない文字は既読の相手や経過時間などの飾りとみなす。
        // 発言は新しい順に渡されるので、先に全体を調べる
        val parsed = texts.filter { it !== header && (!hasList || it.inList) && RowText.parse(it.text) != null }.map { it.rect }
        var last: Item? = null
        for (item in texts) {
            if (item === header || (hasList && !item.inList)) continue
            // 一覧と分からないときは、上の帯にある「戻る」などの絵やボタンが混ざらないようにする
            if (!hasList && (isControl(item.node) || (item.node.text == null && header != null && item.rect.top < header.rect.bottom))) continue
            // 親と子が同じ文字を持つ場合は1件とみなす
            if (last != null && last.text == item.text && Rect.intersects(last.rect, item.rect)) continue
            last = item
            // 自分の吹き出しは右に寄る
            val mine = item.rect.left - window.left > window.right - item.rect.right + 8
            val row = RowText.parse(item.text)
            if (row == null) {
                if (RowText.isLabel(item.text) || parsed.any { it.contains(item.rect) }) continue
                if (parsed.isNotEmpty() && (item.text == header?.text || !RowText.mayBeMessage(item.text))) continue
            }
            val message = row ?: Message(if (mine) "me" else "them", item.text)
            if (message.text.isNotEmpty()) rows += item.rect to message
        }
        // Xアプリは新しい発言から順に渡してくるので、画面の上からの順に並べ直す
        rows.sortWith(compareBy({ it.first.top }, { it.first.bottom }))
        return Chat(header?.text.orEmpty(), rows.map { it.second }, composer.node)
    }

    fun draftOf(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString().orEmpty()
        return if (node.isShowingHintText || text == node.hintText?.toString()) "" else text
    }

    /** 対応に必要な構造だけを書き出す。文字は種類だけを残して伏せる。 */
    fun describe(root: AccessibilityNodeInfo): String {
        fun mask(s: CharSequence?) = s?.toString()?.take(40)
            ?.replace(Regex("\\p{IsCyrillic}"), "я")?.replace(Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]"), "あ")
            ?.replace(Regex("[a-zA-Z]"), "a")?.replace(Regex("\\d"), "0")
        val out = StringBuilder()
        var count = 0
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (++count > MAX_NODES) return
            val r = Rect().also(n::getBoundsInScreen)
            val plain = n.viewIdResourceName == null && !n.isEditable && !n.isScrollable && n.text == null && n.contentDescription == null
            if (!plain) {
                out.append(depth).append(' ').append(n.className?.toString()?.substringAfterLast('.')).append(' ').append(r.toShortString())
                n.viewIdResourceName?.let { out.append(" id=").append(it.substringAfter('/')) }
                if (n.isEditable) out.append(" EDIT hint=").append(n.hintText)
                if (n.isScrollable) out.append(" SCROLL")
                if (!n.isVisibleToUser) out.append(" hidden")
                n.text?.let { out.append(" text=").append(mask(it)) }
                n.contentDescription?.let { out.append(" desc=").append(mask(it)) }
                out.append('\n')
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        return out.toString()
    }
}
