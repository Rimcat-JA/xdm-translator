package io.github.rimcatja.xdm

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var server by text("server", "")
    var token by text("token", "")
    var address by text("address", "auto")
    var myGender by text("myGender", "unknown")
    var theirGender by text("theirGender", "unknown")
    var note by text("note", "")
    var autoOpen: Boolean
        get() = prefs.getBoolean("autoOpen", true)
        set(value) = prefs.edit().putBoolean("autoOpen", value).apply()

    fun style(): JSONObject = JSONObject()
        .put("address", address).put("myGender", myGender).put("theirGender", theirGender).put("note", note)

    private fun text(key: String, default: String) = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getString(key, default)!!
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String) =
            prefs.edit().putString(key, value).apply()
    }
}
