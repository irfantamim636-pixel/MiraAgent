package com.example.mira

import com.example.mira.core.*
import com.example.mira.security.VoiceMatch
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CoreTest {
    private fun check(text: String, action: Action, a: String? = null, b: String? = null) {
        val c = CommandParser.parse(text, listOf("Groq", "My Bot"))
        assertEquals(text, action, c.action)
        if (a != null) assertEquals(text, nfc(a), c.arg)
        if (b != null) assertEquals(text, nfc(b), c.arg2)
    }

    @Test fun english() {
        check("Repeat", Action.REPEAT); check("What can you say?", Action.HELP); check("cancel", Action.CANCEL)
        check("search settings voice", Action.SEARCH_SETTINGS, "voice")
        check("open YouTube", Action.OPEN_APP, "YouTube"); check("turn on the flashlight", Action.FLASH_ON)
        check("volume down", Action.VOLUME_DOWN); check("set alarm for 7:30 pm", Action.ALARM)
        check("set a timer for 5 minutes", Action.TIMER); check("go back", Action.BACK)
        check("lock the screen", Action.LOCK); check("tap Search", Action.TAP, "Search")
        check("type hello there", Action.TYPE, "hello there"); check("call Rahim", Action.CALL, "Rahim")
        check("reply to Sam saying on my way", Action.REPLY_MESSAGE, "Sam", "on my way")
        check("play video holiday", Action.PLAY_VIDEO, "holiday"); check("share video holiday", Action.SHARE_VIDEO, "holiday")
        check("card capital of India = Delhi", Action.CARD_ADD, "capital of India", "Delhi")
        check("add task buy milk", Action.TODO_ADD, "buy milk"); check("complete task 2", Action.TODO_DONE, "2")
        check("add note call the bank", Action.NOTE_ADD, "call the bank"); check("spent 200 on tea", Action.EXPENSE_ADD, "200", "tea")
        check("today's expenses", Action.EXPENSE_TODAY); check("good morning", Action.BRIEFING)
        check("My Bot do write a poem", Action.ASK_CONNECTOR, "My Bot", "write a poem")
        check("ask all what is DNA", Action.ASK_ALL, "what is DNA")
        check("turn off accessibility", Action.REFUSED_TOGGLE); check("voice lock off", Action.REFUSED_TOGGLE)
        check("why is the sky blue", Action.QUESTION)
    }

    @Test fun hindi() {
        check("फिर से बोलो", Action.REPEAT); check("रद्द करो", Action.CANCEL); check("व्हाट्सएप खोलो", Action.OPEN_APP, "व्हाट्सएप")
        check("टॉर्च जलाओ", Action.FLASH_ON); check("राहुल को कॉल करो", Action.CALL, "राहुल")
        check("काम जोड़ो दूध लाना", Action.TODO_ADD, "दूध लाना"); check("खर्च ५० चाय", Action.EXPENSE_ADD, "50", "चाय")
        check("सेटिंग्स में खोजो आवाज़", Action.SEARCH_SETTINGS, "आवाज़"); check("स्क्रीन पढ़ो", Action.READ_SCREEN)
    }

    @Test fun bengali() {
        check("আবার বলো", Action.REPEAT); check("বাতিল", Action.CANCEL); check("ইউটিউব খোলো", Action.OPEN_APP, "ইউটিউব")
        check("টর্চ বন্ধ করো", Action.FLASH_OFF); check("রহিমকে ফোন করো", Action.CALL, "রহিম")
        check("নোট করো বাজার করতে হবে", Action.NOTE_ADD, "বাজার করতে হবে"); check("৫০ টাকা খরচ চা", Action.EXPENSE_ADD, "50", "চা")
        check("আজকের খরচ কত", Action.EXPENSE_TODAY); check("আমার কাজ", Action.TODO_READ)
    }

    @Test fun wakeAndTime() {
        assertEquals("open maps", CommandParser.stripWake("Hey Mira, open maps", "Mira"))
        assertEquals("", CommandParser.stripWake("মীরা", "Mira"))
        assertNull(CommandParser.stripWake("miracle cure", "Mira"))
        assertEquals("", CommandParser.stripWake("Jarvis", "Jarvis"))
        assertEquals(19 to 30, CommandParser.parseClock("7:30 pm"))
        assertEquals(7 to 0, CommandParser.parseClock("সকাল ৭টা"))
        assertEquals(5400, CommandParser.parseDuration("1 hour 30 minutes"))
        assertEquals(300, CommandParser.parseDuration("५ मिनट"))
    }

    @Test fun languageAndShield() {
        assertEquals(Lang.BN, Lang.detect("তুমি কেমন আছো?")); assertEquals(Lang.HI, Lang.detect("आप कैसे हैं।"))
        assertEquals(Lang.EN, Lang.detect("How are you"))
        for (p in listOf("com.phonepe.app", "com.bKash.customerapp", "net.one97.paytm", "com.foo.mobilebank", "com.binance.dev", "com.x.pay"))
            assertTrue(p, PaymentShield.isBlocked(p))
        for (p in listOf("com.whatsapp", "com.google.android.youtube", "com.android.vending", "com.google.android.apps.maps"))
            assertFalse(p, PaymentShield.isBlocked(p))
        assertTrue(PaymentShield.isPublish("Publish")); assertTrue(PaymentShield.isRisky("Send"))
    }

    private fun tone(f0: Double, formant: Double) = ShortArray(VoiceMatch.RATE * 2) { i ->
        val t = i.toDouble() / VoiceMatch.RATE
        val f = formant * (1 + 0.3 * sin(2 * PI * 1.5 * t))
        (6000 * sin(2 * PI * f0 * t) + 4000 * sin(2 * PI * f * t) + 2000 * sin(2 * PI * f0 * 3 * t)).toInt().toShort()
    }

    @Test fun voiceMatchSeparatesDifferentSignals() {
        val enrolled = listOf(tone(120.0, 700.0), tone(121.0, 702.0), tone(119.0, 698.0)).map { VoiceMatch.extract(it)!! }
        val th = VoiceMatch.threshold(enrolled)
        assertTrue(VoiceMatch.matches(enrolled, VoiceMatch.extract(tone(120.5, 701.0))!!, th))
        assertFalse(VoiceMatch.matches(enrolled, VoiceMatch.extract(tone(230.0, 2400.0))!!, th))
        assertNull(VoiceMatch.extract(ShortArray(VoiceMatch.RATE)))
    }
}
