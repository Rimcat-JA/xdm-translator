package io.github.rimcatja.xdm

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class ApiException(val code: String, message: String) : Exception(message)

/** PCのサーバーとの通信。結果はメインスレッドに返す。 */
class Api(private val settings: Settings) {
    private val pool = Executors.newFixedThreadPool(6)
    private val main = Handler(Looper.getMainLooper())

    fun post(path: String, body: JSONObject, done: (Result<JSONObject>) -> Unit) {
        val server = settings.server
        val token = settings.token
        pool.execute {
            val result = runCatching { request(server, token, path, body) }
            main.post { done(result) }
        }
    }

    private fun request(server: String, token: String, path: String, body: JSONObject): JSONObject {
        if (server.isBlank()) throw ApiException("UNAUTHORIZED", "PCとのペアリングが必要です")
        val conn = URL("http://$server$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 5_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val stream = if (conn.responseCode < 400) conn.inputStream else conn.errorStream
            val json = JSONObject(stream.use { it.readBytes().decodeToString() })
            if (!json.optBoolean("ok")) throw ApiException(json.optString("code"), json.optString("error"))
            return json.getJSONObject("result")
        } catch (e: IOException) {
            throw ApiException("NO_SERVER", "PCにつながりません。PCのサーバーと、両方のTailscaleが動いているか確認してください。")
        } finally {
            conn.disconnect()
        }
    }

    fun close() = pool.shutdownNow()
}

fun explain(e: Throwable): String = when ((e as? ApiException)?.code) {
    "NO_LOGIN" -> "PCのClaude Code CLIが未ログインです。PCで claude auth login を実行してください。"
    "NO_CLI" -> "PCにClaude Code CLIが見つかりません。"
    "UNAUTHORIZED" -> "PCとのペアリングが必要です。「X DM 翻訳」アプリを開いて設定してください。"
    else -> e.message ?: e.toString()
}
