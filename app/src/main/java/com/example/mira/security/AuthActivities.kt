package com.example.mira.security

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.mira.core.Assistant
import com.example.mira.core.Prefs
import com.example.mira.core.t
import com.example.mira.speech.Pulse
import com.example.mira.speech.Recorder
import com.example.mira.ui.MiraLogo
import com.example.mira.ui.MiraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared voice-passphrase verification UI used by command verification and app lock. */
abstract class VoiceAuthActivity : FragmentActivity() {
    protected val message = mutableStateOf("")
    protected val busy = mutableStateOf(false)

    protected fun verifyVoice(onResult: (Boolean) -> Unit) {
        if (busy.value) return
        if (!VoiceLock.enrolled()) { message.value = t("Voice is not enrolled yet.", "ভয়েস এখনও নথিভুক্ত হয়নি।", "आवाज़ अभी दर्ज नहीं है।"); return }
        busy.value = true
        message.value = t("Say your passphrase now…", "এখন আপনার পাসফ্রেজ বলুন…", "अब अपना पासफ़्रेज़ बोलें…")
        Assistant.holdMic()
        lifecycleScope.launch {
            var ok = false
            try {
                val pcm = Recorder.record()
                ok = withContext(Dispatchers.Default) { VoiceLock.verify(pcm) }
                if (!ok) message.value = t("Not recognised. Try again.", "চেনা গেল না। আবার চেষ্টা করুন।", "पहचान नहीं हुई। फिर कोशिश करें।")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "Microphone error"
            } finally {
                busy.value = false
                // Release before the callback so a follow-up can listen immediately.
                Assistant.releaseMic()
            }
            onResult(ok)
        }
    }

    @Composable
    protected fun AuthScreen(title: String, content: @Composable ColumnScope.() -> Unit) {
        val level by Pulse.level.collectAsStateWithLifecycle()
        MiraTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().systemBarsPadding().padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    MiraLogo(level, Modifier.size(140.dp))
                    Spacer(Modifier.height(20.dp))
                    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(message.value, Modifier.padding(12.dp), textAlign = TextAlign.Center)
                    content()
                }
            }
        }
    }

    @Composable
    protected fun PinFallback(onSuccess: () -> Unit) {
        var pin by remember { mutableStateOf("") }
        if (!SecureStore.hasPin()) return
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, label = { Text("PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        TextButton({
            if (SecureStore.checkPin(pin)) onSuccess() else { message.value = t("Wrong PIN", "ভুল পিন", "गलत पिन"); pin = "" }
        }) { Text(t("Use PIN", "পিন ব্যবহার করুন", "पिन इस्तेमाल करें")) }
    }
}

/** Verifies the owner's voice before a pending command runs. */
class VerifyActivity : VoiceAuthActivity() {
    private var reported = false

    private fun finishWith(ok: Boolean) {
        if (reported) return
        reported = true
        finish()
        // Let this window close first so screen actions reach the app underneath.
        Handler(Looper.getMainLooper()).postDelayed({ Assistant.onVerified(ok) }, 600)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            AuthScreen(t("Voice verification", "ভয়েস যাচাই", "आवाज़ सत्यापन")) {
                Button({ verifyVoice { if (it) finishWith(true) } }, enabled = !busy.value) { Text(t("Speak again", "আবার বলুন", "फिर बोलें")) }
                PinFallback { finishWith(true) }
                TextButton({ finishWith(false) }) { Text(t("Cancel", "বাতিল", "रद्द करें")) }
            }
        }
        verifyVoice { if (it) finishWith(true) }
    }

    override fun onDestroy() {
        if (isFinishing && !reported) { reported = true; Assistant.onVerified(false) }
        super.onDestroy()
    }
}

class AppLockActivity : VoiceAuthActivity() {
    companion object { const val EXTRA_PACKAGE = "pkg" }
    private var target = ""
    private var prompting = false

    private fun unlock() { AppLock.success(target); finish() }

    private fun leave() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK

    private fun hasBiometric() = BiometricManager.from(this).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    private fun biometric() {
        if (prompting || !hasBiometric()) return
        prompting = true
        val prompt = BiometricPrompt(this, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { prompting = false; unlock() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false; message.value = errString.toString() }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle(t("Unlock app", "অ্যাপ আনলক করুন", "ऐप अनलॉक करें"))
            .setNegativeButtonText(t("Use voice or PIN", "ভয়েস বা পিন", "आवाज़ या पिन"))
            .setAllowedAuthenticators(authenticators).build())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        target = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(target, 0)).toString() }.getOrDefault(target)
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
        setContent {
            AuthScreen(t("$label is locked", "$label লক করা আছে", "$label लॉक है")) {
                if (hasBiometric()) Button(::biometric) { Text(t("Fingerprint / biometric", "ফিঙ্গারপ্রিন্ট / বায়োমেট্রিক", "फ़िंगरप्रिंट / बायोमेट्रिक")) }
                if (VoiceLock.enrolled()) OutlinedButton({ verifyVoice { if (it) unlock() } }, enabled = !busy.value) { Text(t("Unlock with Mira voice", "মিরা ভয়েসে আনলক", "मीरा आवाज़ से अनलॉक")) }
                PinFallback(::unlock)
                TextButton(::leave) { Text(t("Cancel", "বাতিল", "रद्द करें")) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(EXTRA_PACKAGE) != target) { setIntent(intent); recreate() }
    }

    override fun onResume() {
        super.onResume()
        if (message.value.isEmpty()) biometric()
    }
}

/** Shown over the keyguard after the wake word. Commands run only after voice verification. */
class LockScreenActivity : VoiceAuthActivity() {
    companion object { const val EXTRA_TEXT = "text" }
    private var command = ""

    private fun proceed() {
        val text = command
        command = ""
        message.value = t("Verified", "যাচাই হয়েছে", "सत्यापित")
        if (text.isBlank()) Assistant.startListening() else Assistant.handle(text, true)
    }

    private fun begin() {
        if (Prefs.voiceLock && VoiceLock.enrolled()) { VoiceLock.revoke(); verifyVoice { if (it) proceed() } } else proceed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        command = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        setContent {
            val feed by Assistant.feed.collectAsStateWithLifecycle()
            AuthScreen("Mira") {
                feed.lastOrNull { !it.fromUser }?.let { Text(it.text, Modifier.padding(8.dp), textAlign = TextAlign.Center, maxLines = 6) }
                Button(::begin, enabled = !busy.value) { Text(t("Speak a command", "কমান্ড বলুন", "कमांड बोलें")) }
                TextButton({ finish() }) { Text(t("Close", "বন্ধ করুন", "बंद करें")) }
            }
        }
        window.decorView.post { begin() }
    }
}
