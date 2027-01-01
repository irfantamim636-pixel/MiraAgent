package com.example.mira.phone

import android.Manifest
import android.app.NotificationManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import com.example.mira.core.nfc

object PhoneControl {
    fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Starts an activity, preferring the accessibility context which is allowed to do so from the background. */
    fun start(context: Context, intent: Intent): Boolean = runCatching {
        (MiraAccessibilityService.instance ?: context).startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    private val aliases = mapOf(
        "ইউটিউব" to "youtube", "यूट्यूब" to "youtube", "হোয়াটসঅ্যাপ" to "whatsapp", "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp",
        "ফেসবুক" to "facebook", "फेसबुक" to "facebook", "মেসেঞ্জার" to "messenger", "मैसेंजर" to "messenger", "ইনস্টাগ্রাম" to "instagram",
        "इंस्टाग्राम" to "instagram", "ক্যামেরা" to "camera", "कैमरा" to "camera", "ক্রোম" to "chrome", "क्रोम" to "chrome",
        "ম্যাপ" to "maps", "मैप" to "maps", "জিমেইল" to "gmail", "जीमेल" to "gmail", "সেটিংস" to "settings", "सेटिंग्स" to "settings",
        "গ্যালারি" to "gallery", "गैलरी" to "gallery", "ইমো" to "imo", "इमो" to "imo", "ক্যালকুলেটর" to "calculator", "कैलकुलेटर" to "calculator",
        "প্লে স্টোর" to "play store", "प्ले स्टोर" to "play store", "ঘড়ি" to "clock", "घड़ी" to "clock"
    ).mapKeys { nfc(it.key) }

    data class App(val pkg: String, val label: String)

    fun launchableApps(context: Context): List<App> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { App(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    fun openApp(context: Context, spoken: String): String? {
        val raw = nfc(spoken).lowercase().trim()
        val wanted = aliases[raw] ?: raw
        val apps = launchableApps(context)
        fun flat(s: String) = nfc(s).lowercase().replace(" ", "")
        val hit = apps.firstOrNull { flat(it.label) == flat(wanted) }
            ?: apps.firstOrNull { flat(it.label).startsWith(flat(wanted)) }
            ?: apps.firstOrNull { wanted.length > 2 && flat(it.label).contains(flat(wanted)) }
            ?: return null
        val intent = context.packageManager.getLaunchIntentForPackage(hit.pkg) ?: return null
        return if (start(context, intent)) hit.label else null
    }

    fun torch(context: Context, on: Boolean): Boolean = runCatching {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on)
    }.isSuccess

    fun volume(context: Context, direction: Int): Boolean = runCatching {
        context.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }.isSuccess

    fun alarm(context: Context, hour: Int, minute: Int) = start(context, Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, "Mira").putExtra(AlarmClock.EXTRA_SKIP_UI, true))

    fun timer(context: Context, seconds: Int) = start(context, Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_MESSAGE, "Mira")
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true))

    fun hasDndAccess(context: Context) = context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    fun dnd(context: Context, on: Boolean): Boolean {
        if (!hasDndAccess(context)) {
            start(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return false
        }
        context.getSystemService(NotificationManager::class.java).setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return true
    }

    /** Opens a pre-filled event; the user reviews and saves it in the calendar app. */
    fun calendarDraft(context: Context, title: String, beginMillis: Long?): Boolean {
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
        if (beginMillis != null) intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, beginMillis + 3_600_000)
        return start(context, intent)
    }

    data class Contact(val name: String, val number: String)

    fun findContact(context: Context, spoken: String): Contact? {
        val query = spoken.trim()
        if (query.replace(Regex("[+\\-() ]"), "").let { it.length >= 3 && it.all(Char::isDigit) }) return Contact(query, query)
        if (!granted(context, Manifest.permission.READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(query))
        val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        val found = ArrayList<Contact>()
        context.contentResolver.query(uri, columns, null, null, null)?.use {
            while (it.moveToNext() && found.size < 20) found.add(Contact(it.getString(0) ?: query, it.getString(1) ?: continue))
        }
        return found.firstOrNull { it.name.equals(query, true) } ?: found.firstOrNull()
    }

    fun call(context: Context, number: String): Boolean {
        if (!granted(context, Manifest.permission.CALL_PHONE)) return false
        return start(context, Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)))
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("MissingPermission") // checked with granted() below
    fun answerCall(context: Context): Boolean {
        if (!granted(context, Manifest.permission.ANSWER_PHONE_CALLS)) return false
        return runCatching { context.getSystemService(TelecomManager::class.java).acceptRingingCall() }.isSuccess
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("MissingPermission") // checked with granted() below
    fun rejectCall(context: Context): Boolean {
        if (!granted(context, Manifest.permission.ANSWER_PHONE_CALLS)) return false
        return runCatching { context.getSystemService(TelecomManager::class.java).endCall() }.getOrDefault(false)
    }

    val videoPermission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun findVideo(context: Context, name: String): Pair<String, Uri>? {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(collection, arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?", arrayOf("%${name.trim()}%"), "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use {
            if (it.moveToFirst()) return it.getString(1) to ContentUris.withAppendedId(collection, it.getLong(0))
        }
        return null
    }

    /** Plays in MX Player (free or Pro). Returns false when MX Player is not installed. */
    fun playInMx(context: Context, uri: Uri, title: String): Boolean =
        listOf("com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.ad").any { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess &&
                start(context, Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").setPackage(pkg)
                    .putExtra("title", title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }

    fun share(context: Context, uri: Uri, mime: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri("", uri)
        return start(context, Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** Opens YouTube directly on the search results page (bypasses flaky search-bar Enter). */
    fun youtubeSearch(context: Context, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return false
        val direct = Intent(Intent.ACTION_SEARCH)
            .setPackage("com.google.android.youtube")
            .putExtra(android.app.SearchManager.QUERY, q)
        if (start(context, direct)) return true
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
        return start(context, web)
    }

    /** Places a direct WhatsApp voice or video call using the contact's WhatsApp Data row. */
    fun whatsappCall(context: Context, spoken: String, video: Boolean = false): Pair<Boolean, String?> {
        if (!granted(context, Manifest.permission.READ_CONTACTS)) return false to null
        val q = spoken.trim()
        val mime = if (video) "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            else "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        var rowId: Long? = null
        var display: String? = null
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DISPLAY_NAME),
            "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.Data.DISPLAY_NAME} LIKE ?",
            arrayOf(mime, "%$q%"),
            null
        )?.use {
            if (it.moveToFirst()) { rowId = it.getLong(0); display = it.getString(1) }
        }
        if (rowId != null) {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, rowId!!), mime)
                .setPackage("com.whatsapp")
            return start(context, intent) to (display ?: q)
        }
        // Fallback: open WhatsApp chat for that number if VoIP row isn't exposed
        val c = findContact(context, q) ?: return false to null
        val digits = c.number.filter(Char::isDigit)
        if (digits.length < 7) return false to c.name
        val chat = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits")).setPackage("com.whatsapp")
        return start(context, chat) to c.name
    }

    /** Opens Android Quick Settings / Internet / Wi-Fi / Bluetooth / Hotspot / Airplane Mode panels. */
    fun openSystemPanel(context: Context, kind: String): Boolean {
        val k = kind.lowercase()
        val intent = when {
            k.contains("wifi") || k.contains("wi-fi") || k.contains("ওয়াইফাই") ->
                if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
            k.contains("data") || k.contains("internet") || k.contains("ডাটা") || k.contains("নেট") ->
                if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
            k.contains("bluetooth") || k.contains("ব্লুটুথ") -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            k.contains("airplane") || k.contains("flight") || k.contains("এয়ারপ্লেন") || k.contains("ফ্লাইট") -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            k.contains("hotspot") || k.contains("হটস্পট") -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            k.contains("location") || k.contains("gps") || k.contains("লোকেশন") -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            else -> if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_SETTINGS)
        }
        return start(context, intent)
    }

    /** Opens a pre-filled WhatsApp message chat directly for the contact. */
    fun whatsappMessage(context: Context, spoken: String, text: String): Pair<Boolean, String?> {
        if (!granted(context, Manifest.permission.READ_CONTACTS)) return false to null
        val c = findContact(context, spoken) ?: return false to null
        val digits = c.number.filter(Char::isDigit)
        if (digits.length < 7) return false to c.name
        val url = "https://api.whatsapp.com/send?phone=$digits&text=" + Uri.encode(text)
        return start(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.whatsapp")) to c.name
    }

    val audioPermission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun findAudio(context: Context, name: String): Pair<String, Uri>? {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME),
            "${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?", arrayOf("%${name.trim()}%"), "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use {
            if (it.moveToFirst()) return it.getString(1) to ContentUris.withAppendedId(collection, it.getLong(0))
        }
        return null
    }

    fun playAudioInMx(context: Context, uri: Uri, title: String): Boolean =
        listOf("com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.ad").any { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess &&
                start(context, Intent(Intent.ACTION_VIEW).setDataAndType(uri, "audio/*").setPackage(pkg)
                    .putExtra("title", title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } || start(context, Intent(Intent.ACTION_VIEW).setDataAndType(uri, "audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}
