package com.example.mira.services

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import com.example.mira.R
import com.example.mira.core.Assistant
import com.example.mira.core.Prefs
import com.example.mira.core.t
import com.example.mira.speech.Pulse
import com.example.mira.speech.VoskWake
import com.example.mira.ui.MainActivity
import kotlinx.coroutines.*

private fun Service.notification(channel: String, title: String, stopAction: String): Notification {
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW))
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val stop = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction(stopAction), PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_mira).setContentTitle(title).setContentIntent(open).setOngoing(true)
        .addAction(Notification.Action.Builder(null, t("Turn off", "বন্ধ করুন", "बंद करें"), stop).build()).build()
}

private const val STOP = "com.example.mira.STOP"

/** Keeps the process alive with a microphone foreground service while wake word listening is on. */
class WakeService : Service() {
    companion object {
        /** Must be called while Mira is visible: Android forbids starting microphone services from the background. */
        fun sync(context: Context) {
            val intent = Intent(context, WakeService::class.java)
            val mic = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (Prefs.wakeEnabled && mic) runCatching { context.startForegroundService(intent) }
            else context.stopService(intent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { Prefs.wakeEnabled = false; stopSelf(); return START_NOT_STICKY }
        val n = notification("wake", t("Mira is listening for \"${Prefs.wakeName}\"", "মিরা \"${Prefs.wakeName}\" শোনার অপেক্ষায়", "मीरा \"${Prefs.wakeName}\" सुन रही है"), STOP)
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        Assistant.wakeActive = true
        Assistant.resumeWake(300)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        VoskWake.stop()
        Assistant.pauseWake()
        Assistant.wakeActive = false
        super.onDestroy()
    }
}

/** The Mira face: glow and mouth react to [Pulse]. Used by the floating overlay. */
class FaceView(context: Context) : View(context) {
    var level = 0f
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        val r = c * (0.72f + 0.08f * level)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(c, c, c, intArrayOf(Color.argb((90 + 160 * level).toInt(), 255, 111, 145), Color.TRANSPARENT), floatArrayOf(0.6f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, c, paint)
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), Color.rgb(124, 92, 255), Color.rgb(255, 111, 145), Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, r, paint)
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawCircle(c - r * 0.35f, c - r * 0.2f, r * 0.11f, paint)
        canvas.drawCircle(c + r * 0.35f, c - r * 0.2f, r * 0.11f, paint)
        val h = r * (0.07f + 0.34f * level)
        canvas.drawRoundRect(c - r * 0.32f, c + r * 0.3f - h / 2, c + r * 0.32f, c + r * 0.3f + h / 2, h, h, paint)
    }
}

/** Draggable logo over other apps. Independent of the master switch. */
class BubbleService : Service() {
    companion object {
        /** Returns false when the overlay permission is missing. */
        fun show(context: Context, on: Boolean): Boolean {
            val intent = Intent(context, BubbleService::class.java)
            if (!on) { Prefs.floatingLogo = false; context.stopService(intent); return true }
            if (!Settings.canDrawOverlays(context)) return false
            Prefs.floatingLogo = true
            return runCatching { context.startForegroundService(intent) }.isSuccess
        }
    }

    private var view: FaceView? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { Prefs.floatingLogo = false; stopSelf(); return START_NOT_STICKY }
        val n = notification("bubble", t("Mira floating logo", "মিরা ভাসমান লোগো", "मीरा फ़्लोटिंग लोगो"), STOP)
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(2, n)
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (view == null) addBubble()
        return START_STICKY
    }

    private fun addBubble() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = (68 * resources.displayMetrics.density).toInt()
        val face = FaceView(this)
        face.contentDescription = "Mira"
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = Prefs.bubbleX.coerceIn(0, resources.displayMetrics.widthPixels - size)
        lp.y = Prefs.bubbleY.coerceIn(0, resources.displayMetrics.heightPixels - size)
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false
        face.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        face.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; dragged = false }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(e.rawX - downX) > slop || kotlin.math.abs(e.rawY - downY) > slop) dragged = true
                    if (dragged) {
                        lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt()
                        wm.updateViewLayout(v, lp)
                    }
                }
                MotionEvent.ACTION_UP -> if (dragged) { Prefs.bubbleX = lp.x; Prefs.bubbleY = lp.y } else v.performClick()
            }
            true
        }
        wm.addView(face, lp)
        view = face
        scope.launch { Pulse.level.collect { face.level = it } }
    }

    override fun onDestroy() {
        scope.cancel()
        view?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        view = null
        super.onDestroy()
    }
}

/** Keeps Mira Live active in the background when opening YouTube, Settings, or other apps. */
class LiveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Assistant.stopLive()
            stopSelf()
            return START_NOT_STICKY
        }
        val n = notification(
            "live",
            t("Mira Live is active", "মিরা লাইভ চালু আছে", "मीरा लाइव चालू है"),
            STOP
        )
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(3, n)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }
}
