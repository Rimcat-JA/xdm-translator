package io.github.rimcatja.xdm

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Xアプリの上に「訳」ボタンとパネルを重ねる。送信ボタンには触れない。 */
class OverlayService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var api: Api
    private lateinit var wm: WindowManager
    private lateinit var ui: ContextThemeWrapper

    private var bubble: View? = null
    private var panel: Panel? = null
    private var title: String? = null
    private var messages: List<Message> = emptyList()

    private val cache = object : LinkedHashMap<Message, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Message, String>?) = size > 500
    }
    private val busy = HashSet<Message>()
    private val failed = HashSet<Message>()
    private var job = 0
    private var lastInserted: String? = null
    private var dismissed: String? = null // ✕で閉じた会話。DMを離れるまで自動では開かない
    private var openedByTap = false
    private var missingSince = 0L
    private var handlerSet = false
    private var unsent = "" // パネルが閉じても、書きかけの日本語を残す

    override fun onServiceConnected() {
        Diagnosis.clearError(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (!handlerSet) {
            handlerSet = true
            val app = applicationContext
            Thread.setDefaultUncaughtExceptionHandler { t, e -> Diagnosis.error(app, e); previous?.uncaughtException(t, e) }
        }
        Diagnosis.start()
        settings = Settings(this)
        api = Api(settings)
        wm = getSystemService(WindowManager::class.java)
        ui = ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_DayNight)
        schedule()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName == packageName) return // 自分のパネルの変化で読み直しを繰り返さない
        event.packageName?.let { Diagnosis.sawApp(it.toString(), false); lastApp = it.toString() }
        retries = 0
        if (event.packageName == ScreenReader.X_PACKAGE) {
            xEvents++
            xEventAt = SystemClock.uptimeMillis()
            xWindow = event.windowId
            event.source?.let { xSources++; xSource = it }
        }
        schedule()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        main.removeCallbacksAndMessages(null)
        Diagnosis.running = false
        xSource = null
        scheduled = false // オンに戻したとき、同じインスタンスが使われることがある
        closePanel()
        removeBubble()
        if (::api.isInitialized) api.close() // 接続が済む前にオフにされることがある
        return super.onUnbind(intent)
    }

    private var scheduled = false
    private var blocked = false
    private var retries = 0
    private var lastApp = ""
    private var xEvents = 0
    private var xSources = 0
    private var xEventAt = -10_000L
    private var xWindow = -1
    private var xSource: AccessibilityNodeInfo? = null
    private fun schedule() {
        if (scheduled) return
        scheduled = true
        main.postDelayed({ scheduled = false; update() }, 300)
    }

    private fun xRoot(): AccessibilityNodeInfo? {
        fromWindows()?.let { return it }
        if (SystemClock.uptimeMillis() - xEventAt > 5_000 && xSource == null) return null
        // Xの通知は来ているのに一覧に無い。一覧の控えが古いことがあるので、捨てて取り直す
        if (Build.VERSION.SDK_INT >= 33) {
            clearCache()
            fromWindows()?.let { return it }
        }
        val root = fromSource()
        Diagnosis.addProbe(probe(root))
        return root
    }

    private fun fromWindows(): AccessibilityNodeInfo? {
        val shown = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val screens = shown.mapNotNull { w -> w.root?.let { it to w.title } }.toMutableList()
        blocked = screens.size < shown.size
        // 機種によっては一覧から画面を取れないことがある
        rootInActiveWindow?.let { r -> if (screens.none { it.first == r }) screens += r to null }
        screens.forEach { (r, _) -> r.packageName?.let { if (it != packageName) Diagnosis.sawApp(it.toString(), true) } }
        return screens.firstOrNull { (r, title) -> ScreenReader.isX(r, title) }?.first
    }

    /** 画面一覧を使わず、Xの通知に付いていた部品から親をたどって画面全体を得る。 */
    private fun fromSource(): AccessibilityNodeInfo? {
        var node = xSource ?: return null
        // Xを離れると見えなくなるので、そこで手放す
        if (!node.refresh() || !node.isVisibleToUser) {
            xSource = null
            return null
        }
        repeat(100) { node = node.parent ?: return node.takeIf { it.packageName == ScreenReader.X_PACKAGE } }
        return null
    }

    /** 画面の文字は含めない。 */
    private fun probe(root: AccessibilityNodeInfo?) = buildString {
        append("直前の通知: ").append(lastApp).append(" / Xの通知: ").append(xEvents).append("件、うち部品つき ").append(xSources).append("件、画面番号 ").append(xWindow)
        append("\n通知からたどった画面: ").append(root?.let { "${it.className} 子${it.childCount}" } ?: "なし")
        append("\n操作中の画面: ").append(rootInActiveWindow?.packageName ?: "なし")
        append("\n画面一覧:")
        val all = if (Build.VERSION.SDK_INT >= 30) windowsOnAllDisplays else null
        if (all == null) windows.forEach { append("\n ").append(describe(it)) }
        else for (d in 0 until all.size()) all.valueAt(d).forEach { append("\n 表示").append(all.keyAt(d)).append(' ').append(describe(it)) }
    }

    private fun describe(w: AccessibilityWindowInfo) =
        "番号${w.id} 種類${w.type} ${w.root?.packageName ?: "中身なし"}${if (w.isActive) " 操作中" else ""} ${Rect().also(w::getBoundsInScreen).toShortString()}"

    private fun update() {
        val root = xRoot()
        if (root == null) {
            if (blocked) {
                Diagnosis.unreadable++
                // 表示直後は中身を取れないことがある。次の通知が来ないまま止まらないよう、少しだけ試し直す
                if (retries++ < 5) schedule()
            }
            closePanel()
            removeBubble()
            return
        }
        // ボタンのままの間は、Xの中身を読まない
        if (panel == null && !settings.autoOpen) {
            Diagnosis.screen = "Xの画面: 見つかりました (「訳」を押すとDMを読みます)"
            showBubble()
            return
        }
        val chat = ScreenReader.read(root)
        if (chat != null) {
            Diagnosis.screen = "XのDM: 読めました (発言${chat.messages.size}件、ロシア語${chat.messages.count(::needs)}件)"
            if (Diagnosis.structure.isEmpty() || chat.title != title) Diagnosis.structure = ScreenReader.describe(root)
            missingSince = 0
            openedByTap = false
            if (panel == null && chat.title != dismissed) showPanel()
        } else {
            // 画面の切り替わりで一瞬読めないだけのことがあるので、少し待ってから閉じる
            val now = SystemClock.uptimeMillis()
            if (missingSince == 0L) missingSince = now
            if (now - missingSince < 1_000) {
                schedule()
                return
            }
            dismissed = null
            Diagnosis.screen = "Xの画面: 見つかりましたが、DMの入力欄が見当たりません"
            Diagnosis.structure = ScreenReader.describe(root)
            if (panel != null && !openedByTap) closePanel()
        }
        val p = panel
        if (p == null) {
            showBubble()
            return
        }
        if (chat?.title != title) {
            title = chat?.title
            job++
            busy.clear()
            failed.clear()
            p.clearResult()
            p.notice(null)
        }
        messages = chat?.messages?.takeLast(30).orEmpty()
        p.render()
        translateIncoming()
    }

    // ---- 翻訳 ----

    /** ロシア語を含む発言だけをPCに送る。 */
    private fun needs(m: Message) = m.text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC }

    private fun toJson(list: List<Message>) = JSONArray().apply {
        list.forEachIndexed { i, m -> put(JSONObject().put("id", i).put("from", m.from).put("text", m.text)) }
    }

    private fun translateIncoming() {
        val conversation = title ?: return
        val foreign = messages.filter(::needs).distinct()
        val todo = foreign.filter { it !in cache && it !in busy && it !in failed }
        busy += todo
        // 新しい発言から先に出す
        todo.reversed().chunked(CHUNK).map { it.reversed() }.forEach { part ->
            val at = foreign.indexOf(part.first())
            val body = JSONObject().put("type", "incoming").put("conversation", conversation)
                .put("messages", toJson(part)).put("context", toJson(foreign.subList(maxOf(0, at - 4), at)))
            api.post("/translate", body) { result ->
                busy -= part.toSet()
                result.onSuccess { json ->
                    val items = json.getJSONArray("items")
                    part.forEachIndexed { i, m ->
                        val item = items.getJSONObject(i)
                        if (item.isNull("text")) failed += m else cache[m] = item.getString("text")
                    }
                }.onFailure { e ->
                    if ((e as? ApiException)?.code != "STALE" && title == conversation) {
                        failed += part
                        panel?.notice(explain(e) + "\n失敗した発言をタップすると再試行します。")
                    }
                }
                panel?.render()
            }
        }
    }

    private fun translateOutgoing(text: String) {
        val conversation = title ?: return
        val p = panel ?: return
        val mine = ++job
        p.clearResult()
        p.notice(null)
        p.working(true)
        val context = toJson(messages.filter(::needs).takeLast(8))
        val body = JSONObject().put("type", "outgoing").put("conversation", conversation)
            .put("text", text).put("style", settings.style()).put("context", context)
        api.post("/translate", body) { result ->
            if (panel !== p) return@post
            p.working(false)
            if (mine != job) return@post
            result.onSuccess { json ->
                val ru = json.getString("text")
                p.keep(ru)
                insert(ru, text, false)
                val back = JSONObject().put("type", "back").put("conversation", conversation).put("text", ru)
                api.post("/translate", back) { r ->
                    if (panel === p && mine == job) p.showBack(r.fold({ "相手に伝わる内容: ${it.getString("text")}" }, { "伝わる内容を確認できませんでした: ${explain(it)}" }))
                }
            }.onFailure { p.notice(explain(it)) }
        }
    }

    private fun insert(ru: String, source: String?, overwrite: Boolean) {
        val p = panel ?: return
        val chat = xRoot()?.let(ScreenReader::read)
        if (chat == null || chat.title != title) {
            p.notice("DMの画面が変わったため、入れませんでした。")
            return
        }
        val draft = ScreenReader.draftOf(chat.composer)
        if (draft.isNotBlank() && draft != lastInserted && !overwrite) {
            p.askOverwrite()
            p.notice("DMの入力欄に書きかけの文章があります。")
            return
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, ru) }
        val accepted = chat.composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        // 入ったことを確かめてから成功と伝える
        main.postDelayed({
            if (panel !== p || title != chat.title) return@postDelayed
            chat.composer.refresh()
            if (accepted && ScreenReader.draftOf(chat.composer).trim() == ru.trim()) {
                lastInserted = ScreenReader.draftOf(chat.composer)
                p.inserted(source)
            } else {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("訳文", ru))
                p.notice("入力欄に入れられませんでした。コピーしたので、長押しで貼り付けてください。")
            }
        }, 250)
    }

    // ---- 重ねて表示する部品 ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun box(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun params(w: Int, h: Int, flags: Int) =
        WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val view = TextView(ui).apply {
            text = "訳"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = box(ACCENT, 24)
            contentDescription = "DMの翻訳を開く"
        }
        val lp = params(dp(48), dp(48), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
            gravity = Gravity.TOP or Gravity.END
            // 画面の向きが変わっても外に出ないようにする
            val screen = resources.displayMetrics
            x = (if (settings.bubbleX < 0) dp(8) else settings.bubbleX).coerceIn(0, maxOf(0, screen.widthPixels - dp(48)))
            y = (if (settings.bubbleY < 0) dp(140) else settings.bubbleY).coerceIn(0, maxOf(0, screen.heightPixels - dp(48)))
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        view.setOnClickListener { openPanel() }
        view.setOnLongClickListener { shareStructure(); true }
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) { moved = true; v.cancelLongPress(); v.isPressed = false }
                    if (moved) {
                        lp.x = maxOf(0, startX - (e.rawX - downX).toInt())
                        lp.y = maxOf(0, startY + (e.rawY - downY).toInt())
                        wm.updateViewLayout(v, lp)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP -> if (moved) {
                    settings.bubbleX = lp.x
                    settings.bubbleY = lp.y
                    return@setOnTouchListener true
                }
            }
            false
        }
        wm.addView(view, lp)
        bubble = view
    }

    private fun removeBubble() {
        bubble?.let(wm::removeView)
        bubble = null
    }

    /** 不具合調査用。文字を伏せた画面構造を、利用者が選んだ相手に渡す。 */
    private fun shareStructure() {
        val text = xRoot()?.let(ScreenReader::describe) ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, "画面の構造(文字は伏せています)").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openPanel() {
        dismissed = null
        openedByTap = true
        showPanel()
        update()
    }

    private fun showPanel() {
        removeBubble()
        title = null
        panel = Panel()
    }

    private fun closePanel() {
        panel?.close()
        panel = null
        job++
        busy.clear()
        failed.clear()
    }

    @SuppressLint("ClickableViewAccessibility")
    private inner class Panel {
        private val fg = if (dark) 0xFFECEFF1.toInt() else 0xFF15191C.toInt()
        private val dim = if (dark) 0xFF9AA5AF.toInt() else 0xFF5B6670.toInt()
        private val name = label(16f, fg)
        private val notice = label(13f, fg).apply { background = box(if (dark) 0xFF473A16.toInt() else 0xFFFFF3D6.toInt(), 8); setPadding(dp(10), dp(6), dp(10), dp(6)); visibility = View.GONE }
        private val log = LinearLayout(ui).apply { orientation = LinearLayout.VERTICAL }
        private var stick = true // 最下部を見ている間は新着に追従する
        private val scroll = ScrollView(ui).apply {
            addView(log)
            defaultFocusHighlightEnabled = false
            setOnScrollChangeListener { _, _, y, _, old -> if (y != old) stick = y + height >= log.height - dp(24) }
            // 通知や訳文の表示で高さが変わっても、最下部を保つ
            val follow = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (stick) post { scrollTo(0, log.height) } }
            addOnLayoutChangeListener(follow)
            log.addOnLayoutChangeListener(follow)
        }
        private val back = label(12f, dim).apply { visibility = View.GONE }
        private val overwrite = Button(ui).apply { text = "下書きを上書きして入れる"; visibility = View.GONE }
        private val go = Button(ui).apply { text = "入れる" }
        private val input = EditText(ui).apply {
            hint = "日本語で入力"
            maxLines = 4
            // 複数行を表示しつつ、Enterを「決定」として受け取る
            setRawInputType(InputType.TYPE_CLASS_TEXT)
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setHorizontallyScrolling(false)
        }
        private var shown: List<Any>? = null
        private var ru = ""

        private lateinit var lp: WindowManager.LayoutParams

        // 入力中だけキー操作を受け取り、それ以外はXに任せる。戻る操作やXでの入力を妨げないため
        private val view = object : LinearLayout(ui) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP) takeKeys(false)
                return true
            }

            override fun onWindowFocusChanged(hasFocus: Boolean) {
                super.onWindowFocusChanged(hasFocus)
                if (hasFocus) getSystemService(InputMethodManager::class.java).showSoftInput(input, 0) else takeKeys(false)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = box(if (dark) 0xFF171C20.toInt() else 0xFFFFFFFF.toInt(), 16)
            elevation = dp(8).toFloat()
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(LinearLayout(ui).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(name, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(label(20f, fg).apply {
                    text = "✕"; contentDescription = "閉じる"; gravity = Gravity.CENTER
                    minWidth = dp(48); minHeight = dp(40)
                    setOnClickListener { dismissed = title; closePanel(); schedule() }
                })
            })
            addView(notice, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(back)
            addView(overwrite, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(LinearLayout(ui).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(go)
            })
        }

        init {
            input.setText(unsent)
            input.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { unsent = s.toString() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            input.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) takeKeys(true); false }
            go.setOnClickListener { submit() }
            input.setOnEditorActionListener { _, action, event ->
                val enter = event != null && event.action == KeyEvent.ACTION_DOWN
                if (action == EditorInfo.IME_ACTION_SEND || enter) submit()
                true
            }
            overwrite.setOnClickListener { overwrite.visibility = View.GONE; insert(ru, null, true) }
            val m = resources.displayMetrics
            // キーボードと最新の発言を隠さないよう、画面の上側に置く
            val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            lp = params(m.widthPixels - dp(12), (m.heightPixels * 0.46).toInt(), flags).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            }
            wm.addView(view, lp)
        }

        private fun label(size: Float, color: Int) = TextView(ui).apply { textSize = size; setTextColor(color) }

        private fun takeKeys(on: Boolean) {
            val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val flags = if (on) lp.flags and flag.inv() else lp.flags or flag
            if (flags == lp.flags || !view.isAttachedToWindow) return
            lp.flags = flags
            if (on) input.requestFocus()
            wm.updateViewLayout(view, lp)
        }

        private fun submit() {
            val text = input.text.toString().trim()
            if (text.isNotEmpty() && go.isEnabled) translateOutgoing(text)
        }

        fun working(on: Boolean) { go.isEnabled = !on && title != null; go.text = if (on) "翻訳中…" else "入れる" }

        fun notice(text: String?) { notice.text = text; notice.visibility = if (text == null) View.GONE else View.VISIBLE }

        fun clearResult() {
            listOf(back, overwrite).forEach { it.visibility = View.GONE }
            working(false)
        }

        fun keep(text: String) { ru = text }
        fun showBack(text: String) { back.text = text; back.visibility = View.VISIBLE }
        fun askOverwrite() { overwrite.visibility = View.VISIBLE }

        fun inserted(source: String?) {
            // 翻訳を待つ間に次の文を書き始めていたら消さない
            if (source == null || input.text.toString().trim() == source) input.setText("")
            val done = "入力欄に入れました。確認してXの画面で送信してください。"
            notice(done)
            main.postDelayed({ if (notice.text.toString() == done) notice(null) }, 4_000)
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            takeKeys(false)
        }

        fun render() {
            name.text = when (title) { null -> "X DM 翻訳"; "" -> "DM"; else -> title }
            if (go.text == "入れる") go.isEnabled = title != null
            val rows: List<Any> = if (title == null) listOf("XのDMで会話を開くと、ここに訳が出ます。") else messages.map { m ->
                Triple(m, if (needs(m)) cache[m] ?: if (m in failed) "(翻訳できませんでした。タップで再試行)" else "翻訳中…" else null, m in failed)
            }
            if (rows == shown) return
            shown = rows
            log.removeAllViews()
            for (row in rows) {
                if (row !is Triple<*, *, *>) { log.addView(label(14f, dim).apply { text = row.toString() }); continue }
                val m = row.first as Message
                val ja = row.second as String?
                val mine = m.from == "me"
                val bubble = LinearLayout(ui).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    background = box(if (mine) (if (dark) 0xFF14344C else 0xFFE2F1FD).toInt() else (if (dark) 0xFF242B31 else 0xFFF0F2F3).toInt(), 10)
                    addView(label(14f, fg).apply { text = ja ?: m.text })
                    if (row.third == true) setOnClickListener { failed -= m; notice(null); translateIncoming(); render() }
                }
                log.addView(bubble, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    gravity = if (mine) Gravity.END else Gravity.START
                    topMargin = dp(5)
                    if (mine) marginStart = dp(36) else marginEnd = dp(36)
                })
            }
        }

        fun close() = wm.removeView(view)
    }

    private companion object {
        const val CHUNK = 6
        const val ACCENT = 0xFF0F6FB8.toInt()
    }
}
