package io.github.rimcatja.xdm

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var api: Api
    private lateinit var status: TextView
    private lateinit var diagnosis: TextView
    private val tick = object : Runnable {
        override fun run() {
            diagnosis.text = Diagnosis.summary(this@MainActivity)
            diagnosis.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        api = Api(settings)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        fun text(s: String, size: Float = 14f) = TextView(this).apply { text = s; textSize = size; setPadding(0, pad / 2, 0, pad / 4); page.addView(this) }
        fun field(hint: String, value: String, type: Int) = EditText(this).apply { this.hint = hint; setText(value); inputType = type; page.addView(this) }

        text("1. PCとつなぐ", 18f)
        text("PCで start-server.ps1 -Pair を実行し、表示されたアドレスとコードを入力します。スマホにもTailscaleが必要です。")
        val server = field("アドレス (例: 100.64.0.1:8765)", settings.server, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val code = field("8桁のコード", "", InputType.TYPE_CLASS_NUMBER)
        page.addView(Button(this).apply { text = "つなぐ"; setOnClickListener { pair(server.text.toString(), code) } })
        status = text("")

        text("2. 翻訳機能をオンにする", 18f)
        text("ユーザー補助の「X DM 翻訳」をオンにします。オンにできないときは、アプリ情報の右上メニューから「制限付き設定を許可」を選んでください。")
        page.addView(Button(this).apply { text = "ユーザー補助を開く"; setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } })

        text("3. 使う", 18f)
        text("Xを開いている間、丸い「訳」ボタンが出ます。DMで押すと訳のパネルが開き、✕でボタンに戻ります。ボタンは指で動かせます。うまく読めないときはボタンを長押しすると、文字を伏せた画面構造を共有できます。")

        page.addView(CheckBox(this).apply {
            text = "ボタンを押さなくても、DMで自動的にパネルを開く"
            isChecked = settings.autoOpen
            setOnCheckedChangeListener { _, on -> settings.autoOpen = on }
        })

        text("動かないとき", 18f)
        text("XのDMで「訳」を押してから、この画面に戻ってください。")
        diagnosis = text("").apply { setTextIsSelectable(true) }
        page.addView(Button(this).apply {
            text = "診断を共有(発言の文字は伏せます)"
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Diagnosis.full(this@MainActivity))
                startActivity(Intent.createChooser(send, null))
            }
        })

        text("口調", 18f)
        choice(page, "相手への話し方", listOf("auto" to "会話に合わせる", "ty" to "ты(親しい)", "vy" to "вы(丁寧)"), settings.address) { settings.address = it }
        val genders = listOf("unknown" to "指定なし", "f" to "女性形", "m" to "男性形")
        choice(page, "自分の語形", genders, settings.myGender) { settings.myGender = it }
        choice(page, "相手の語形", genders, settings.theirGender) { settings.theirGender = it }
        field("口調メモ (例: くだけた感じで)", settings.note, InputType.TYPE_CLASS_TEXT).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) { settings.note = s.toString().take(200) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(page) })
        if (settings.token.isNotEmpty()) check()
    }

    private fun pair(address: String, code: EditText) {
        settings.server = address.trim().removePrefix("http://").trimEnd('/')
        status.text = "接続中…"
        api.post("/pair", JSONObject().put("code", code.text.toString().trim())) { r ->
            r.onSuccess { settings.token = it.getString("token"); code.setText(""); check() }.onFailure { status.text = explain(it) }
        }
    }

    private fun check() = api.post("/ping", JSONObject()) { r -> status.text = r.fold({ "✓ PCとつながっています" }, ::explain) }

    private fun choice(page: LinearLayout, title: String, options: List<Pair<String, String>>, current: String, save: (String) -> Unit) {
        page.addView(TextView(this).apply { text = title })
        page.addView(Spinner(this).apply {
            contentDescription = title
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options.map { it.second })
            setSelection(options.indexOfFirst { it.first == current }.coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = save(options[i].first)
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
    }

    override fun onResume() {
        super.onResume()
        tick.run()
    }

    override fun onPause() {
        diagnosis.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        api.close()
        super.onDestroy()
    }
}
