package com.example.mira

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.mira.core.Assistant
import com.example.mira.core.Prefs
import com.example.mira.core.t
import com.example.mira.data.LocalStore
import com.example.mira.security.AppLock
import com.example.mira.security.SecureStore
import com.example.mira.security.VoiceLock
import com.example.mira.services.BriefingWidget
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class MiraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        SecureStore.init(this)
        LocalStore.init(this)
        LocalStore.onChanged = { BriefingWidget.refresh(this) }
        PDFBoxResourceLoader.init(this)
        Assistant.init(this)

        val events = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> { AppLock.reset(); VoiceLock.revoke() }
                    TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                        val ringing = intent.getStringExtra(TelephonyManager.EXTRA_STATE) == TelephonyManager.EXTRA_STATE_RINGING
                        if (ringing && !Assistant.ringing && Prefs.wakeEnabled && Prefs.masterOn)
                            Assistant.speakText(t("Incoming call. Say answer or reject.", "কল আসছে। বলুন: কল ধরো বা কল কাটো।", "कॉल आ रही है। कहें: कॉल उठाओ या कॉल काटो।"))
                        Assistant.ringing = ringing
                    }
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED) }
        ContextCompat.registerReceiver(this, events, filter, ContextCompat.RECEIVER_EXPORTED)
    }
}
