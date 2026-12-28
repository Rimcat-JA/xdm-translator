package io.github.rimcatja.xdm

import android.content.Context
import android.os.SystemClock

/** 動かないときに原因を見分けるための記録。エラー以外は端末に保存しない。 */
object Diagnosis {
    @Volatile var running = false
    @Volatile var since = 0L
    @Volatile var unreadable = 0 // 表示されているのに中身を取得できなかった回数
    @Volatile var screen = "Xの画面はまだ見つかっていません"
    @Volatile var structure = ""
    private val probes = ArrayDeque<String>() // Xの通知は来たのに画面が見つからないときの、画面一覧の状態
    private val apps = LinkedHashMap<String, Boolean>() // 値は、画面の中身を取得できたか

    @Synchronized fun sawApp(name: String, readable: Boolean) {
        val known = apps.remove(name) == true
        apps[name] = known || readable
        if (apps.size > 8) apps.remove(apps.keys.first())
    }

    @Synchronized fun start() {
        running = true
        since = SystemClock.elapsedRealtime()
        unreadable = 0
        apps.clear()
        screen = "Xの画面はまだ見つかっていません"
        structure = ""
        probes.clear()
    }

    /** Xを離れた後の状態で上書きされないよう、Xからの通知で調べた分を優先して3回分残す。 */
    @Synchronized fun addProbe(text: String) {
        val x = "直前の通知: ${ScreenReader.X_PACKAGE} "
        if (!text.startsWith(x) && probes.any { it.startsWith(x) }) return
        probes.addLast(text)
        if (probes.size > 3) probes.removeFirst()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("diagnosis", Context.MODE_PRIVATE)

    fun error(context: Context, e: Throwable) {
        // 直後にプロセスが終わることがあるので、その場で書き込む
        prefs(context).edit().putString("error", e.stackTraceToString().take(3000)).commit()
    }

    fun clearError(context: Context) = prefs(context).edit().remove("error").apply()

    @Synchronized fun summary(context: Context): String = buildString {
        append("翻訳機能: ").append(if (running) "動作中 (${(SystemClock.elapsedRealtime() - since) / 60_000}分前から)" else "停止中").append('\n')
        append(screen).append('\n')
        append("最近見えたアプリ: ").append(if (apps.isEmpty()) "なし" else apps.entries.reversed().joinToString(", ") { if (it.value) it.key else "${it.key}(中身を取得できず)" })
        if (unreadable > 0) append("\n中身を取得できなかった回数: ").append(unreadable)
        prefs(context).getString("error", null)?.let { append("\nエラー: ").append(it.lineSequence().take(3).joinToString("\n")) }
    }

    @Synchronized fun full(context: Context): String = buildString {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        append("v").append(info.versionName).append(" / ").append(android.os.Build.MODEL).append(" / Android ").append(android.os.Build.VERSION.RELEASE).append('\n')
        append(summary(context)).append('\n')
        prefs(context).getString("error", null)?.let { append(it).append('\n') }
        probes.forEach { append(it).append("\n\n") }
        append(structure)
    }
}
