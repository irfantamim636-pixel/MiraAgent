package com.example.mira

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.mira.core.*
import com.example.mira.data.LocalStore
import com.example.mira.files.Library
import com.example.mira.security.AppLockActivity
import com.example.mira.security.LockScreenActivity
import com.example.mira.security.VerifyActivity
import com.example.mira.services.*
import com.example.mira.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Runs the real app code on a simulated Android framework (no device or emulator needed). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class AppSmokeTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun idle() { shadowOf(android.os.Looper.getMainLooper()).idle(); compose.waitForIdle() }
    private fun say(text: String): String { compose.runOnUiThread { Assistant.handle(text, false) }; idle(); return Assistant.feed.value.last().text }
    private fun tab(name: String) { compose.onAllNodesWithText(name).onLast().performClick(); idle() }

    @Test fun everyScreenRenders() {
        Prefs.language = Lang.EN
        idle()
        compose.onNodeWithText("Mira Agent").assertExists()
        compose.onNodeWithText("Start Live voice").performClick(); idle()
        compose.onNodeWithText("Choose a mood for Live").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("History").performClick(); idle()
        compose.onNodeWithText("Chat history").assertExists()
        compose.onNodeWithText("New conversation").performClick(); idle()

        tab("Daily")
        for (s in listOf("To-do", "Notes", "Expenses", "Flashcards", "Briefing")) { compose.onNodeWithText(s).performScrollTo().performClick(); idle() }
        tab("Create")
        for (s in listOf("Scheduler", "Text to Voice", "Description")) { compose.onNodeWithText(s).performScrollTo().performClick(); idle() }
        tab("Files")
        for (s in listOf("Cloud files", "Private notes", "My Files")) { compose.onNodeWithText(s).performScrollTo().performClick(); idle() }
        tab("Settings")
        compose.onNodeWithText("Voice & Language").assertExists()
        // Dialogs without text fields. (Compose text fields inside dialogs never report idle under Robolectric.)
        for (row in listOf("Voice gender", "Speech speed", "Conversation mood", "Future Connectors", "Commands Mira understands", "Not available in Mira", "Privacy & security")) {
            compose.onNodeWithText(row).performScrollTo().performClick(); idle()
            compose.onAllNodesWithText("Close").onLast().performClick(); idle()
        }
    }

    @Test fun settingsToggleRedrawsImmediately() {
        compose.runOnUiThread { Prefs.language = Lang.EN; Prefs.speechOutput = true }; idle()
        tab("Settings")
        compose.onNodeWithText("Speech output").assert(hasAnyDescendant(hasText("On")) or hasText("On", substring = true))
        compose.onNodeWithText("Speech output").performClick(); idle()
        assertFalse(Prefs.speechOutput)
        compose.onNodeWithText("Speech output").assert(hasText("Off", substring = true))
    }

    @Test fun uiSwitchesToBengaliAndHindi() {
        compose.runOnUiThread { Prefs.language = Lang.BN }; idle()
        compose.onNodeWithText("সেটিংস").performClick(); idle()
        compose.onNodeWithText("ভয়েস ও ভাষা").assertExists()
        compose.runOnUiThread { Prefs.language = Lang.HI }; idle()
        compose.onNodeWithText("आवाज़ और भाषा").assertExists()
    }

    @Test fun voiceSettingsSearch() {
        Prefs.language = Lang.EN
        say("search settings speed")
        compose.onNodeWithText("Speech speed").assertExists()
        compose.onNodeWithText("Gemini API key").assertDoesNotExist()
    }

    @Test fun offlineCommandsWork() {
        Prefs.language = Lang.EN; Prefs.speechOutput = false
        assertTrue(say("add task buy milk").contains("buy milk"))
        assertTrue(say("my tasks").contains("1. buy milk"))
        say("complete task 1")
        assertTrue(LocalStore.todos().all { it.done })
        assertTrue(say("spent 50 on tea").contains("50"))
        assertTrue(say("আজকের খরচ").contains("50"))
        say("add note remember the keys")
        assertTrue(say("good morning").contains("remember the keys"))
        say("card capital of India = Delhi")
        assertEquals("capital of India", say("next card"))
        assertEquals("Delhi", say("show answer"))
        assertEquals("Delhi", say("repeat"))
        assertTrue(say("what can you say").contains("flashlight"))
        assertTrue(say("turn off voice lock").contains("can't be changed by voice"))
        say("speech on"); assertTrue(Prefs.speechOutput)
        Prefs.masterOn = false
        assertTrue(say("turn on flashlight").contains("turned off"))
        Prefs.masterOn = true
        assertTrue(say("scroll down").contains("Accessibility"))
        assertTrue(say("set alarm").isNotEmpty())
        // Standalone commands and questions never enter chat history.
        assertTrue(LocalStore.sessions().all { it.lines.isEmpty() })
    }

    @Test fun privateDataIsNeverUsedAsAiContext() {
        Prefs.language = Lang.EN; Prefs.speechOutput = false; Prefs.mood = Mood.CHAT
        say("add note my door code is 4711")
        assertTrue(say("read notes").contains("4711"))
        assertFalse(Assistant.contextPrompt("hello").contains("4711"))
        Assistant.remember("what is a moon", "A natural satellite")
        assertTrue(Assistant.contextPrompt("tell me more").contains("natural satellite"))
        compose.runOnUiThread { Assistant.clearFeed() }
        assertEquals("hello", Assistant.contextPrompt("hello"))
        Prefs.mood = Mood.AGENT
    }

    @Test fun documentsAreExtractedAndSearchable() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun zip(name: String, vararg entries: Pair<String, String>) = File(context.cacheDir, name).also { f ->
            ZipOutputStream(f.outputStream()).use { z -> entries.forEach { z.putNextEntry(ZipEntry(it.first)); z.write(it.second.toByteArray()); z.closeEntry() } }
        }
        val docx = zip("a.docx", "word/document.xml" to """<w:document xmlns:w="x"><w:body><w:p><w:r><w:t>The warranty expires in March 2027.</w:t></w:r></w:p></w:body></w:document>""")
        val xlsx = zip("b.xlsx",
            "xl/sharedStrings.xml" to "<sst><si><t>Rent</t></si></sst>",
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="s"><v>0</v></c><c><v>12000</v></c></row></sheetData></worksheet>""")
        val txt = File(context.cacheDir, "c.txt").apply { writeText("আমার পাসপোর্ট নম্বর আলমারিতে আছে।") }
        runBlocking {
            Library.index(context, docx, "a.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
            Library.index(context, xlsx, "b.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
            Library.index(context, txt, "c.txt", "text/plain")
        }
        assertTrue(Library.answer("when does the warranty expire").first().second.contains("March 2027"))
        assertTrue(Library.answer("how much is rent").first().second.contains("12000"))
        assertEquals("c.txt", Library.answer("পাসপোর্ট কোথায়").first().first)
    }

    @Test fun secondaryComponentsStart() {
        Robolectric.buildActivity(ScanActivity::class.java).setup()
        Robolectric.buildActivity(ShareActivity::class.java, Intent(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/com.example.mira/x"))).setup()
        Robolectric.buildActivity(VerifyActivity::class.java).setup()
        Robolectric.buildActivity(AppLockActivity::class.java, Intent().putExtra(AppLockActivity.EXTRA_PACKAGE, "com.whatsapp")).setup()
        Robolectric.buildActivity(LockScreenActivity::class.java).setup()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        BriefingWidget.refresh(context)
        Robolectric.buildService(WakeService::class.java).create().startCommand(0, 1).destroy()
        Robolectric.buildService(BubbleService::class.java).create().startCommand(0, 1).destroy()
        idle()
    }
}
