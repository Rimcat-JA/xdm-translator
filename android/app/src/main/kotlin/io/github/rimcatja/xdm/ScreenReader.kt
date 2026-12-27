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
    private const val MAX_NODES = 3000
    private val COMPOSER = Regex("message|メッセージ|сообщени|dm|chat", RegexOption.IGNORE_CASE)
    private val NOT_COMPOSER = Regex("search|検索|поиск|tweet|post|ポスト|返信", RegexOption.IGNORE_CASE)

    private class Item(val node: AccessibilityNodeInfo, val rect: Rect, val text: String, val inList: Boolean)

    private fun walk(root: AccessibilityNodeInfo): List<Item> {
        val out = ArrayList<Item>()
        var seen = 0
        fun visit(node: AccessibilityNodeInfo, inList: Boolean) {
            if (++seen > MAX_NODES || !node.isVisibleToUser) return
            val rect = Rect().also(node::getBoundsInScreen)
            val text = node.text ?: if (node.childCount == 0) node.contentDescription else null
            out += Item(node, rect, text?.toString()?.trim().orEmpty(), inList)
            val list = inList || (node.isScrollable && !node.isEditable)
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
        return COMPOSER.containsMatchIn(hint) && !NOT_COMPOSER.containsMatchIn(hint)
    }

    fun read(root: AccessibilityNodeInfo): Chat? {
        val window = Rect().also(root::getBoundsInScreen)
        val items = walk(root)
        val composer = items.lastOrNull { looksLikeComposer(it, window) } ?: return null
        val texts = items.filter { it.text.isNotEmpty() && !it.node.isEditable && it.rect.bottom <= composer.rect.top + 8 }
        // スクロールで上端に来た発言を相手の名前と取り違えないよう、一覧の外から探す
        val header = texts.filter { !it.inList && it.rect.top < window.top + window.height() * 0.2 && it.node.text != null }
            .minByOrNull { it.rect.top }
        val hasList = texts.any { it.inList }
        val messages = ArrayList<Message>()
        var last: Item? = null
        for (item in texts) {
            if (item === header || (hasList && !item.inList)) continue
            // 親と子が同じ文字を持つ場合は1件とみなす
            if (last != null && last.text == item.text && Rect.intersects(last.rect, item.rect)) continue
            last = item
            // 自分の吹き出しは右に寄る
            val mine = item.rect.left - window.left > window.right - item.rect.right + 8
            messages += Message(if (mine) "me" else "them", item.text)
        }
        return Chat(header?.text.orEmpty(), messages, composer.node)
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
            out.append(" ".repeat(depth)).append(n.className?.toString()?.substringAfterLast('.')).append(' ').append(r.toShortString())
            n.viewIdResourceName?.let { out.append(" id=").append(it.substringAfter('/')) }
            if (n.isEditable) out.append(" EDIT hint=").append(n.hintText)
            if (n.isScrollable) out.append(" SCROLL")
            if (!n.isVisibleToUser) out.append(" hidden")
            n.text?.let { out.append(" text=").append(mask(it)) }
            n.contentDescription?.let { out.append(" desc=").append(mask(it)) }
            out.append('\n')
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        return out.toString()
    }
}
