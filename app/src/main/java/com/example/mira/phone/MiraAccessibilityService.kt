package com.example.mira.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.example.mira.core.PaymentShield
import com.example.mira.core.Prefs
import com.example.mira.core.nfc
import com.example.mira.core.t
import com.example.mira.security.AppLock

enum class UiResult { OK, BLOCKED, NOT_FOUND, PUBLISH, PROTECTED }

class MiraAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: MiraAccessibilityService? = null
            private set
    }

    private var pasteBar: LinearLayout? = null

    override fun onServiceConnected() { instance = this }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        removePasteBar()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Only the foreground package name is needed for app lock; content is never read from events.
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (event.className?.toString()?.startsWith("android.inputmethodservice") == true) return
        AppLock.onForeground(this, pkg)
    }

    private fun label(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("")

    private fun shielded(pkg: String) = PaymentShield.isBlocked(pkg, label(pkg), Prefs.extraShieldApps)

    /**
     * The root of the app window Mira may act on. Returns null and flags [blocked] when any visible window
     * belongs to a protected financial app (split screen and pop-ups included).
     */
    private fun safeRoot(): Pair<AccessibilityNodeInfo?, Boolean> {
        val roots = windows.orEmpty().mapNotNull { it.root }
        val active = rootInActiveWindow
        for (root in roots + listOfNotNull(active)) {
            val pkg = root.packageName?.toString() ?: continue
            if (shielded(pkg)) return null to true
        }
        if (active != null && active.packageName != packageName) return active to false
        return (roots.firstOrNull { it.packageName != packageName && it.packageName != "com.android.systemui" } ?: active) to false
    }

    private fun walk(node: AccessibilityNodeInfo?, depth: Int = 0, visit: (AccessibilityNodeInfo) -> Unit) {
        if (node == null || depth > 40) return
        visit(node)
        for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1, visit)
    }

    fun foregroundPackage(): String = safeRoot().first?.packageName?.toString().orEmpty()


    private val iconAliases = mapOf(
        "search" to listOf("search", "find", "explore", "সার্চ", "খুঁজুন", "खोज", "magnifying"),
        "send" to listOf("send", "send message", "submit", "পাঠাও", "পাঠান", "সেন্ড", "भेजें"),
        "call" to listOf("call", "voice call", "audio call", "dial", "phone", "কল", "कॉल"),
        "video call" to listOf("video call", "video", "ভিডিও কল", "वीडियो कॉल"),
        "mic" to listOf("mic", "microphone", "voice search", "voice message", "record", "মাইক", "ভয়েস"),
        "like" to listOf("like", "thumbs up", "heart", "favorite", "লাইক", "পছন্দ", "लाइक"),
        "comment" to listOf("comment", "comments", "reply", "কমেন্ট", "মন্তব্য", "कमेंट"),
        "share" to listOf("share", "forward", "send to", "শেয়ার", "शेयर"),
        "play" to listOf("play", "play video", "watch", "resume", "প্লে", "চালাও", "चलाएँ"),
        "pause" to listOf("pause", "pause video", "stop", "পজ", "থামাও", "रोकें"),
        "back" to listOf("back", "navigate up", "close", "ব্যাক", "ফিরে যান", "वापस"),
        "menu" to listOf("menu", "more options", "options", "settings", "সেটিংস", "মেনু", "सेटिंग")
    )

    private fun expandAliases(wanted: String): List<String> {
        val group = iconAliases.values.firstOrNull { list -> list.any { wanted == it || wanted.contains(it) } }
        return if (group != null) (listOf(wanted) + group).distinct() else listOf(wanted)
    }

    private fun find(root: AccessibilityNodeInfo, name: String): AccessibilityNodeInfo? {
        val wanted = nfc(name).lowercase().trim()
        val candidates = expandAliases(wanted)
        val tokens = wanted.split(Regex("\\s+")).filter { it.length > 1 }
        var exact: AccessibilityNodeInfo? = null
        var partial: AccessibilityNodeInfo? = null
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        walk(root) { n ->
            if (!n.isVisibleToUser) return@walk
            for (s in listOfNotNull(n.text, n.contentDescription, n.hintText)) {
                val v = nfc(s.toString()).lowercase().trim()
                if (candidates.any { v == it } && exact == null) exact = n
                else if (candidates.any { it.length > 1 && v.contains(it) } && partial == null) partial = n
                else if (tokens.size >= 2) {
                    val score = tokens.count { v.contains(it) }
                    if (score > bestScore) { bestScore = score; best = n }
                }
            }
        }
        return exact ?: partial ?: (if (bestScore >= 1) best else null)
    }

    fun labelOfMatch(name: String): String? {
        val root = safeRoot().first ?: return null
        val n = find(root, name) ?: return null
        return (n.text ?: n.contentDescription ?: n.hintText)?.toString()
    }

    /** System screens that control Accessibility or Mira itself are never operated by voice. */
    private fun protectedScreen(root: AccessibilityNodeInfo): Boolean {
        val pkg = root.packageName?.toString().orEmpty()
        if (!pkg.contains("settings", true) && !pkg.contains("permissioncontroller", true) && !pkg.contains("accessibility", true)) return false
        val sensitive = listOf("mira", "accessibility", "অ্যাক্সেসিবিলিটি", "सुलभता", "एक्सेसिबिलिटी").map(::nfc)
        var hit = false
        walk(root) { n ->
            val s = nfc("${n.text ?: ""} ${n.contentDescription ?: ""}").lowercase()
            if (sensitive.any { s.contains(it) }) hit = true
        }
        return hit
    }

    fun tap(name: String): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        if (root != null && protectedScreen(root)) return UiResult.PROTECTED
        val node = root?.let { find(it, name) } ?: return UiResult.NOT_FOUND
        val text = listOfNotNull(node.text, node.contentDescription).joinToString(" ")
        if (PaymentShield.isPublish(text) || PaymentShield.isPublish(name)) return UiResult.PUBLISH
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return UiResult.OK
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.isEmpty) return UiResult.NOT_FOUND
        return if (gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)) UiResult.OK else UiResult.NOT_FOUND
    }

    fun type(text: String, submit: Boolean = false): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        root ?: return UiResult.NOT_FOUND
        var field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field == null || !field.isEditable) {
            field = null
            walk(root) { if (field == null && it.isEditable && it.isVisibleToUser) field = it }
        }
        val f = field ?: return UiResult.NOT_FOUND
        if (f.isPassword) return UiResult.BLOCKED
        val existing = if (f.isShowingHintText) "" else f.text?.toString().orEmpty()
        val value = if (submit || existing.isBlank()) text else "$existing $text"
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        val ok = f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val hintDesc = nfc("${f.hintText ?: ""} ${f.contentDescription ?: ""}").lowercase()
        val isSearchBox = hintDesc.contains("search") || hintDesc.contains("সার্চ") || hintDesc.contains("খুঁজুন") || hintDesc.contains("खोज")
        val fgPkg = root.packageName?.toString().orEmpty().lowercase()
        if (ok && fgPkg.contains("youtube") && isSearchBox) {
            PhoneControl.youtubeSearch(this, text)
            return UiResult.OK
        }
        if (ok && (submit || isSearchBox)) {
            Handler(Looper.getMainLooper()).postDelayed({ submitSearch() }, 250)
        }
        return if (ok) UiResult.OK else UiResult.NOT_FOUND
    }

    fun submitSearch(): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        root ?: return UiResult.NOT_FOUND
        var field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field == null || !field.isEditable) {
            field = null
            walk(root) { if (field == null && it.isEditable && it.isVisibleToUser) field = it }
        }
        if (field != null && Build.VERSION.SDK_INT >= 30) {
            if (field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return UiResult.OK
        }
        val keys = listOf("search", "go", "enter", "submit", "সার্চ", "খুঁজুন", "खोजें", "सर्च")
        var btn: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (btn != null || !n.isVisibleToUser || n.isEditable) return@walk
            val lbl = nfc("${n.text ?: ""} ${n.contentDescription ?: ""}").lowercase().trim()
            if (lbl.isNotEmpty() && keys.any { lbl == it || lbl.contains(it) }) btn = n
        }
        var target: AccessibilityNodeInfo? = btn
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return UiResult.OK
        btn?.let {
            val r = Rect().also { b -> it.getBoundsInScreen(b) }
            if (!r.isEmpty && gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)) return UiResult.OK
        }
        val imeRoot = windows.orEmpty().firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.root
        if (imeRoot != null) {
            var imeKey: AccessibilityNodeInfo? = null
            walk(imeRoot) { n ->
                if (imeKey != null || !n.isVisibleToUser) return@walk
                val lbl = nfc("${n.text ?: ""} ${n.contentDescription ?: ""}").lowercase().trim()
                if (lbl.isNotEmpty() && keys.any { lbl == it || lbl.contains(it) }) imeKey = n
            }
            if (imeKey != null) {
                var t: AccessibilityNodeInfo? = imeKey
                while (t != null && !t.isClickable) t = t.parent
                if (t?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return UiResult.OK
                val r = Rect().also { imeKey!!.getBoundsInScreen(it) }
                if (!r.isEmpty && gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)) return UiResult.OK
            }
        }
        return UiResult.NOT_FOUND
    }

    fun playFirstOnScreen(): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        root ?: return UiResult.NOT_FOUND
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        var candidate: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (candidate != null || !n.isVisibleToUser || n.isEditable) return@walk
            val r = Rect().also { n.getBoundsInScreen(it) }
            val desc = "${n.text ?: ""} ${n.contentDescription ?: ""}".trim()
            val bigCard = r.width() >= w * 0.5 && r.height() >= 180 && r.top > h * 0.14 && r.bottom < h * 0.85
            if (bigCard && (n.isClickable || desc.length >= 10)) candidate = n
        }
        if (candidate != null) {
            var target: AccessibilityNodeInfo? = candidate
            while (target != null && !target.isClickable) target = target.parent
            if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return UiResult.OK
            val r = Rect().also { candidate!!.getBoundsInScreen(it) }
            if (!r.isEmpty && gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)) return UiResult.OK
        }
        return if (gesture(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.30f, 60)) UiResult.OK else UiResult.NOT_FOUND
    }

    /** Invisible mouse tap by screen percentage (0..100). Respects PaymentShield and protected system screens. */
    fun tapPercent(px: Float, py: Float): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        if (root != null && protectedScreen(root)) return UiResult.PROTECTED
        val dm = resources.displayMetrics
        val x = (px.coerceIn(1f, 99f) / 100f) * dm.widthPixels
        val y = (py.coerceIn(1f, 99f) / 100f) * dm.heightPixels
        return if (gesture(x, y, x, y, 60)) UiResult.OK else UiResult.NOT_FOUND
    }

    /** Invisible mouse swipe by screen percentages (0..100). Respects PaymentShield and protected system screens. */
    fun swipePercent(x1p: Float, y1p: Float, x2p: Float, y2p: Float): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        if (root != null && protectedScreen(root)) return UiResult.PROTECTED
        val dm = resources.displayMetrics
        val x1 = (x1p.coerceIn(1f, 99f) / 100f) * dm.widthPixels
        val y1 = (y1p.coerceIn(1f, 99f) / 100f) * dm.heightPixels
        val x2 = (x2p.coerceIn(1f, 99f) / 100f) * dm.widthPixels
        val y2 = (y2p.coerceIn(1f, 99f) / 100f) * dm.heightPixels
        return if (gesture(x1, y1, x2, y2, 280)) UiResult.OK else UiResult.NOT_FOUND
    }

    fun readScreen(): Pair<UiResult, String> {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED to ""
        val lines = LinkedHashSet<String>()
        walk(root) { n ->
            if (n.isVisibleToUser && !n.isPassword) {
                (n.text ?: n.contentDescription)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            }
        }
        val text = lines.joinToString(". ").take(1800)
        return (if (text.isEmpty()) UiResult.NOT_FOUND else UiResult.OK) to text
    }

    fun scroll(forward: Boolean): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        val pkg = root?.packageName?.toString().orEmpty().lowercase()
        val m = resources.displayMetrics
        val x = m.widthPixels * 0.45f
        val (from, to) = if (forward) 0.78f to 0.20f else 0.25f to 0.80f
        // Always perform a clean vertical center swipe on video feeds & general screens so ViewPager never swipes sideways into Profile.
        if (gesture(x, m.heightPixels * from, x, m.heightPixels * to, 280)) return UiResult.OK
        if (pkg.contains("musically") || pkg.contains("tiktok") || pkg.contains("trill")) return UiResult.NOT_FOUND
        var scrollable: AccessibilityNodeInfo? = null
        walk(root) { if (scrollable == null && it.isScrollable && it.isVisibleToUser) scrollable = it }
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (scrollable?.performAction(action) == true) UiResult.OK else UiResult.NOT_FOUND
    }

    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null)
    }

    /**
     * Shows a floating "Paste here" bar over other apps. The user focuses the caption field and taps it.
     * Mira only fills the text; publishing is always a manual tap by the user.
     */
    fun offerPaste(text: String) {
        removePasteBar()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bar = LinearLayout(this)
        bar.addView(Button(this).apply {
            this.text = t("Paste here", "এখানে পেস্ট করুন", "यहाँ पेस्ट करें")
            setOnClickListener {
                val result = type(text)
                val message = when (result) {
                    UiResult.OK -> t("Pasted. Review it and tap Publish yourself.", "পেস্ট হয়েছে। দেখে নিজে Publish চাপুন।", "पेस्ट हो गया। देखकर खुद Publish दबाएँ।")
                    UiResult.BLOCKED -> t("Blocked by payment shield", "পেমেন্ট শিল্ড আটকেছে", "पेमेंट शील्ड ने रोका")
                    else -> t("Tap a text field first", "আগে একটি লেখার ঘরে ট্যাপ করুন", "पहले टेक्स्ट बॉक्स पर टैप करें")
                }
                Toast.makeText(this@MiraAccessibilityService, message, Toast.LENGTH_LONG).show()
                if (result == UiResult.OK) removePasteBar()
            }
        })
        bar.addView(Button(this).apply { this.text = "✕"; setOnClickListener { removePasteBar() } })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; y = 160 }
        wm.addView(bar, lp)
        pasteBar = bar
        Handler(Looper.getMainLooper()).postDelayed({ if (pasteBar === bar) removePasteBar() }, 5 * 60_000L)
    }

    private fun removePasteBar() {
        pasteBar?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        pasteBar = null
    }

    private fun tapMatchingButton(keywords: List<String>): UiResult {
        val (root, blocked) = safeRoot()
        if (blocked) return UiResult.BLOCKED
        root ?: return UiResult.NOT_FOUND
        var hit: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (hit != null || !n.isVisibleToUser || n.isEditable) return@walk
            val lbl = nfc("${n.text ?: ""} ${n.contentDescription ?: ""}").lowercase().trim()
            if (lbl.isNotEmpty() && keywords.any { lbl == it || lbl.contains(it) }) hit = n
        }
        val node = hit ?: return UiResult.NOT_FOUND
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return UiResult.OK
        val r = Rect().also { node.getBoundsInScreen(it) }
        return if (!r.isEmpty && gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)) UiResult.OK else UiResult.NOT_FOUND
    }

    /** Ends an active WhatsApp, Messenger, IMO, Instagram, or Telegram audio/video call. */
    fun endVoipCall(): UiResult = tapMatchingButton(
        listOf("end call", "hang up", "decline", "reject", "leave call", "disconnect", "cut call", "কল কাটুন", "কেটে দিন", "কॉल काटें", "काट दो")
    )

    /** Answers an incoming WhatsApp, Messenger, IMO, Instagram, or Telegram audio/video call. */
    fun answerVoipCall(): UiResult = tapMatchingButton(
        listOf("answer", "accept", "pick up", "receive", "ধরুন", "রিসিভ", "उठाएँ", "रिसीव")
    )

    /** Reads all visible text, button labels, and video titles across the active screen (including Mira itself). Still blocked on PaymentShield apps. */
    fun readScreenFull(): Pair<UiResult, String> {
        val roots = windows.orEmpty().mapNotNull { it.root }
        val active = rootInActiveWindow
        for (root in roots + listOfNotNull(active)) {
            val pkg = root.packageName?.toString() ?: continue
            if (shielded(pkg)) return UiResult.BLOCKED to ""
        }
        val target = active ?: roots.firstOrNull { it.packageName != "com.android.systemui" } ?: return UiResult.NOT_FOUND to ""
        val lines = LinkedHashSet<String>()
        walk(target) { n ->
            if (!n.isVisibleToUser || n.isPassword) return@walk
            val txt = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val hint = n.hintText?.toString()?.trim().orEmpty()
            val picked = listOf(txt, desc, hint).firstOrNull { it.isNotEmpty() }.orEmpty()
            if (picked.isNotEmpty()) lines.add(picked)
        }
        val result = lines.joinToString(" | ").take(2500)
        return (if (result.isEmpty()) UiResult.NOT_FOUND else UiResult.OK) to result
    }
}
