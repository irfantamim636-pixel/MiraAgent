package com.example.mira.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.reflect.KProperty

enum class Mood { AGENT, CHAT, COMPANION }

/** Non-secret settings. Secrets live in [com.example.mira.security.SecureStore]. */
object Prefs {
    private lateinit var sp: SharedPreferences

    /** Bumped on every write so Compose screens can re-read values. */
    val changes = MutableStateFlow(0)

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences("mira", Context.MODE_PRIVATE)
    }

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        sp.edit().apply(block).apply()
        changes.value++
    }

    private class Bool(val key: String, val def: Boolean) {
        operator fun getValue(o: Any?, p: KProperty<*>) = sp.getBoolean(key, def)
        operator fun setValue(o: Any?, p: KProperty<*>, v: Boolean) = edit { putBoolean(key, v) }
    }

    private class Str(val key: String, val def: String) {
        operator fun getValue(o: Any?, p: KProperty<*>) = sp.getString(key, def) ?: def
        operator fun setValue(o: Any?, p: KProperty<*>, v: String) = edit { putString(key, v) }
    }

    private class Num(val key: String, val def: Int) {
        operator fun getValue(o: Any?, p: KProperty<*>) = sp.getInt(key, def)
        operator fun setValue(o: Any?, p: KProperty<*>, v: Int) = edit { putInt(key, v) }
    }

    var masterOn by Bool("master_on", true)
    var speechOutput by Bool("speech_output", true)
    var maleVoice by Bool("male_voice", false)
    /** 0 = slow, 1 = normal, 2 = fast */
    var speechSpeed by Num("speech_speed", 1)
    var wakeEnabled by Bool("wake_enabled", false)
    var wakeName by Str("wake_name", "Mira")
    var preferOffline by Bool("prefer_offline", false)
    var floatingLogo by Bool("floating_logo", false)
    var bubbleX by Num("bubble_x", 0)
    var bubbleY by Num("bubble_y", 300)
    var voiceLock by Bool("voice_lock", false)
    var appLock by Bool("app_lock", false)
    var customBackground by Str("background", "")
    var updateRepo by Str("update_repo", "")
    var updateBranch by Str("update_branch", "main")
    var textModel by Str("text_model", "gemini-3.5-flash-lite")
    var onboarded by Bool("onboarded", false)

    var mood: Mood
        get() = runCatching { Mood.valueOf(sp.getString("mood", "AGENT")!!) }.getOrDefault(Mood.AGENT)
        set(v) = edit { putString("mood", v.name) }

    /** Language of the UI and of speech recognition. */
    var language: Lang
        get() = runCatching { Lang.valueOf(sp.getString("language", "")!!) }.getOrElse {
            when (java.util.Locale.getDefault().language) { "bn" -> Lang.BN; "hi" -> Lang.HI; else -> Lang.EN }
        }
        set(v) = edit { putString("language", v.name) }

    fun systemVoice(lang: Lang): String = sp.getString("voice_${lang.name}", "") ?: ""
    fun setSystemVoice(lang: Lang, name: String) = edit { putString("voice_${lang.name}", name) }

    var lockedApps: Set<String>
        get() = sp.getStringSet("locked_apps", emptySet())!!.toSet()
        set(v) = edit { putStringSet("locked_apps", v) }

    var extraShieldApps: Set<String>
        get() = sp.getStringSet("shield_apps", emptySet())!!.toSet()
        set(v) = edit { putStringSet("shield_apps", v) }

    fun cooldownUntil(provider: String): Long = sp.getLong("cool_$provider", 0L)
    fun setCooldown(provider: String, until: Long) = edit { putLong("cool_$provider", until) }
    fun clearCooldowns() = edit { sp.all.keys.filter { it.startsWith("cool_") }.forEach { remove(it) } }
}

/** UI translation helper following the selected app language. */
fun t(en: String, bn: String, hi: String): String = Prefs.language.pick(en, bn, hi)
