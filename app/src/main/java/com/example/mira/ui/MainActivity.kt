package com.example.mira.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mira.R
import com.example.mira.core.Assistant
import com.example.mira.core.Prefs
import com.example.mira.core.t
import com.example.mira.services.BubbleService
import com.example.mira.services.WakeService

class MainActivity : FragmentActivity() {
    companion object { const val ACTION_LISTEN = "com.example.mira.LISTEN" }

    private var listenOnResume = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Prefs.changes.value++
        WakeService.sync(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) listenOnResume = intent?.action == ACTION_LISTEN
        if (!Prefs.onboarded) {
            Prefs.onboarded = true
            val first = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) first.add(Manifest.permission.POST_NOTIFICATIONS)
            permissionLauncher.launch(first.toTypedArray())
        }
        setContent {
            MiraTheme {
                val wanted by Assistant.permissions.collectAsStateWithLifecycle()
                LaunchedEffect(wanted) {
                    if (wanted.isNotEmpty()) { permissionLauncher.launch(wanted.toTypedArray()); Assistant.permissions.value = emptyList() }
                }
                Root()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_LISTEN) listenOnResume = true
    }

    override fun onResume() {
        super.onResume()
        Prefs.changes.value++ // permissions may have changed in system settings
        WakeService.sync(this)
        if (Prefs.floatingLogo) BubbleService.show(this, true)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (listenOnResume) {
            listenOnResume = false
            window.decorView.postDelayed({ Assistant.startListening() }, 500)
        }
    }

    override fun onStop() {
        super.onStop()
        // Live holds the microphone without a foreground service, so it ends when Mira leaves the screen.
        if (!isChangingConfigurations) Assistant.stopLive()
    }
}

private enum class Tab { TALK, DAILY, CREATE, FILES, SETTINGS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root() {
    val context = LocalContext.current
    val prefsVersion by Prefs.changes.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TALK) }
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    val nav by Assistant.nav.collectAsStateWithLifecycle()
    val notice by Assistant.notice.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(nav) {
        nav?.let { n ->
            tab = when (n.tab) { "settings" -> Tab.SETTINGS; "files" -> Tab.FILES; else -> Tab.TALK }
            settingsQuery = n.query
            Assistant.nav.value = null
        }
    }
    LaunchedEffect(notice) {
        notice?.let { Assistant.notice.value = null; snackbar.showSnackbar(it, withDismissAction = true) }
    }
    BackHandler(tab != Tab.TALK) { tab = Tab.TALK }

    val background = remember(prefsVersion) { Prefs.customBackground }
    val image = remember(background) {
        if (background.isEmpty()) null else runCatching {
            com.example.mira.files.Ocr.load(java.io.File(background))?.asImageBitmap()
        }.getOrNull()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)))
        }
        Scaffold(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onBackground,
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    NavigationBar {
                        val version = prefsVersion
                        val labels = remember(version) {
                            listOf(t("Talk", "কথা", "बात"), t("Daily", "দৈনিক", "रोज़"), t("Create", "তৈরি", "बनाएँ"), t("Files", "ফাইল", "फ़ाइलें"), t("Settings", "সেটিংস", "सेटिंग्स"))
                        }
                        Tab.entries.forEachIndexed { i, item ->
                            NavigationBarItem(tab == item, { tab = item; if (item != Tab.SETTINGS) settingsQuery = "" }, {
                                when (item) {
                                    Tab.TALK -> Icon(painterResource(R.drawable.ic_mic), null)
                                    Tab.DAILY -> Icon(Icons.Default.DateRange, null)
                                    Tab.CREATE -> Icon(Icons.Default.Create, null)
                                    Tab.FILES -> Icon(painterResource(R.drawable.ic_folder), null)
                                    Tab.SETTINGS -> Icon(Icons.Default.Settings, null)
                                }
                            }, label = { Text(labels[i], maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                    // A language change rebuilds the whole page so no nested label stays in the old language.
                    key(Prefs.language) {
                        when (tab) {
                            Tab.TALK -> TalkScreen(prefsVersion)
                            Tab.DAILY -> DailyScreen(prefsVersion)
                            Tab.CREATE -> CreateScreen(prefsVersion)
                            Tab.FILES -> FilesScreen(prefsVersion)
                            Tab.SETTINGS -> SettingsScreen(prefsVersion, settingsQuery, { settingsQuery = it }) { tab = Tab.FILES }
                        }
                    }
                }
            }
    }
}
