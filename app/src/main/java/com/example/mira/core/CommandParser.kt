package com.example.mira.core

enum class Action {
    REPEAT, HELP, CANCEL, CONFIRM, DENY, REFUSED_TOGGLE,
    SPEECH_ON, SPEECH_OFF, BUBBLE_SHOW, BUBBLE_HIDE, SEARCH_SETTINGS,
    OPEN_APP, FLASH_ON, FLASH_OFF, VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE, ALARM, TIMER,
    BACK, HOME, SCROLL_DOWN, SCROLL_UP, LOCK, TAP, TYPE, READ_SCREEN,
    CALL, ANSWER, REJECT, READ_MESSAGES, REPLY_MESSAGE, DND_ON, DND_OFF, CALENDAR,
    PLAY_VIDEO, SHARE_VIDEO, SCAN, ASK_FILES,
    CARD_ADD, CARD_NEXT, CARD_REVEAL,
    TODO_ADD, TODO_READ, TODO_DONE, NOTE_ADD, NOTE_READ, EXPENSE_ADD, EXPENSE_TODAY, BRIEFING,
    DESCRIBE, PASTE, ASK_ALL, ASK_CONNECTOR, QUESTION
}

data class Command(val action: Action, val arg: String = "", val arg2: String = "")

/**
 * Rule based, offline parser for Bengali, Hindi and English commands. Pure Kotlin so it is unit tested.
 * Anything unmatched becomes [Action.QUESTION] and is answered by AI.
 */
object CommandParser {
    private val cache = HashMap<String, Regex>()
    private fun re(p: String) = cache.getOrPut(p) { Regex(nfc(p), RegexOption.IGNORE_CASE) }

    private class Rule(val action: Action, vararg val patterns: String)

    fun normalize(raw: String): String = asciiDigits(nfc(raw))
        .replace('\n', ' ')
        .trim()
        .trimEnd('.', '।', '?', '!', ',')
        .replace(Regex("\\s+"), " ")
        .trim()

    private const val PLEASE = "(?:please |plz |দয়া করে |कृपया )?"

    private val exact = listOf(
        Rule(Action.REPEAT, "repeat( that| it)?", "say (that|it) again", "फिर से बोलो", "फिर से बोलिए", "दोबारा बोलो", "আবার বলো", "আবার বলুন"),
        Rule(Action.HELP, "what can you (say|do)", "help", "commands", "तुम क्या (कर|बोल) सकती हो", "आप क्या (कर|बोल) सकते हैं", "क्या क्या कर सकती हो", "मदद", "তুমি কী (বলতে|করতে) পারো", "তুমি কি (বলতে|করতে) পারো", "আপনি কী করতে পারেন", "সাহায্য"),
        Rule(Action.CANCEL, "cancel( it| that)?", "stop( it| talking| listening)?", "never ?mind", "रद्द करो", "रद्द करें", "कैंसल करो", "रुको", "बंद करो", "বাতিল করো", "বাতিল করুন", "বাতিল", "থামো", "বন্ধ করো"),
        Rule(Action.CONFIRM, "yes", "yeah", "yes send( it)?", "confirm", "ok", "okay", "sure", "do it", "हाँ", "हां", "हाँ भेजो", "ठीक है", "हाँ करो", "হ্যাঁ", "হা", "হ্যাঁ পাঠাও", "ঠিক আছে", "হ্যাঁ করো"),
        Rule(Action.DENY, "no", "nope", "don'?t", "नहीं", "मत करो", "না", "করো না"),
        Rule(Action.SPEECH_OFF, "(turn )?(speech|voice)( output| reply)? off", "turn off (speech|voice)( output)?", "mute yourself", "be quiet", "आवाज़? बंद करो", "बोलना बंद करो", "চুপ করো", "কথা বলা বন্ধ করো", "ভয়েস বন্ধ করো"),
        Rule(Action.SPEECH_ON, "(turn )?(speech|voice)( output| reply)? on", "turn on (speech|voice)( output)?", "speak again", "आवाज़? चालू करो", "बोलना शुरू करो", "ভয়েস চালু করো", "কথা বলা চালু করো"),
        Rule(Action.BUBBLE_HIDE, "hide (the )?(floating )?(logo|bubble)", "(floating )?(logo|bubble) off", "(फ्लोटिंग )?लोगो (छुपाओ|हटाओ|बंद करो)", "(ফ্লোটিং )?লোগো (লুকাও|সরাও|বন্ধ করো)"),
        Rule(Action.BUBBLE_SHOW, "show (the )?(floating )?(logo|bubble)", "(floating )?(logo|bubble) on", "(फ्लोटिंग )?लोगो (दिखाओ|चालू करो)", "(ফ্লোটিং )?লোগো (দেখাও|চালু করো)"),
        Rule(Action.FLASH_ON, "(turn |switch )?on (the )?(flashlight|torch|flash)( light)?", "(flashlight|torch|flash) on", "(टॉर्च|फ्लैशलाइट) (जलाओ|चालू करो|ऑन करो)", "(টর্চ|ফ্ল্যাশলাইট) (জ্বালাও|চালু করো|অন করো)"),
        Rule(Action.FLASH_OFF, "(turn |switch )?off (the )?(flashlight|torch|flash)( light)?", "(flashlight|torch|flash) off", "(टॉर्च|फ्लैशलाइट) (बुझाओ|बंद करो|ऑफ करो)", "(টর্চ|ফ্ল্যাশলাইট) (নেভাও|বন্ধ করো|অফ করো)"),
        Rule(Action.VOLUME_UP, "volume up", "(increase|raise) (the )?volume", "louder", "(आवाज़?|वॉल्यूम) (बढ़ाओ|तेज़? करो)", "(ভলিউম|আওয়াজ|শব্দ) (বাড়াও|বাড়িয়ে দাও)"),
        Rule(Action.VOLUME_DOWN, "volume down", "(decrease|lower|reduce) (the )?volume", "quieter", "(आवाज़?|वॉल्यूम) (घटाओ|कम करो|धीमी करो)", "(ভলিউম|আওয়াজ|শব্দ) (কমাও|কমিয়ে দাও)"),
        Rule(Action.VOLUME_MUTE, "mute( the)?( phone| volume| media)?", "(फोन |वॉल्यूम )?म्यूट करो", "(ফোন |ভলিউম )?মিউট করো"),
        Rule(Action.BACK, "(go )?back", "पीछे( जाओ)?", "वापस( जाओ)?", "পিছনে( যাও)?", "পেছনে( যাও)?", "ব্যাক( করো)?"),
        Rule(Action.HOME, "(go )?(to )?home( screen)?", "होम( स्क्रीन)?( पर)?( जाओ)?", "হোম( স্ক্রিন)?(ে)?( যাও)?"),
        Rule(Action.SCROLL_DOWN, "scroll( down)?", "(नीचे )?स्क्रॉल करो", "नीचे (जाओ|करो)", "(নিচে )?স্ক্রল করো", "নিচে (যাও|নামাও)"),
        Rule(Action.SCROLL_UP, "scroll up", "ऊपर (स्क्रॉल करो|जाओ|करो)", "(উপরে|ওপরে) (স্ক্রল করো|যাও|ওঠাও)"),
        Rule(Action.LOCK, "lock( the| my)? ?(screen|phone)", "(स्क्रीन|फोन) लॉक करो", "(স্ক্রিন|ফোন) লক করো"),
        Rule(Action.READ_SCREEN, "read( the| my)? screen( text)?", "what'?s on (the|my) screen", "स्क्रीन (पढ़ो|पढ़ कर सुनाओ)", "স্ক্রিন (পড়ো|পড়ে শোনাও)"),
        Rule(Action.ANSWER, "(answer|accept|receive|pick up)( the)?( call| phone)?", "(कॉल|फोन) (उठाओ|रिसीव करो)", "(কল|ফোন) (ধরো|রিসিভ করো)"),
        Rule(Action.REJECT, "(reject|decline|hang up|end)( the)?( call| phone)?", "(कॉल|फोन) (काटो|काट दो|रिजेक्ट करो)", "(কল|ফোন) (কাটো|কেটে দাও|রিজেক্ট করো)"),
        Rule(Action.READ_MESSAGES, "read( my| the)?( new)? messages?", "(any )?new messages?", "(मेरे )?(मैसेज|संदेश) (पढ़ो|सुनाओ)", "(আমার )?(মেসেজ|বার্তা)(গুলো)? (পড়ো|শোনাও)"),
        Rule(Action.DND_ON, "(turn on|enable|start) (do not disturb|dnd)( mode)?", "(do not disturb|dnd)( mode)? on", "(डू नॉट डिस्टर्ब|डीएनडी) (चालू|ऑन) करो", "(ডু নট ডিস্টার্ব|ডিএনডি) (চালু|অন) করো"),
        Rule(Action.DND_OFF, "(turn off|disable|stop) (do not disturb|dnd)( mode)?", "(do not disturb|dnd)( mode)? off", "(डू नॉट डिस्टर्ब|डीएनडी) (बंद|ऑफ) करो", "(ডু নট ডিস্টার্ব|ডিএনডি) (বন্ধ|অফ) করো"),
        Rule(Action.SCAN, "(ocr )?scan( (this|the|a))?( text| document| page| paper)?", "open (the )?(ocr )?scanner", "(टेक्स्ट |कागज़? )?स्कैन करो", "(লেখা |কাগজ )?স্ক্যান করো"),
        Rule(Action.CARD_NEXT, "(ask( me)? )?(the )?next (flash )?card", "quiz me", "अगला (कार्ड|सवाल)( पूछो)?", "(পরের|পরবর্তী) (কার্ড|প্রশ্ন)( (করো|জিজ্ঞেস করো))?"),
        Rule(Action.CARD_REVEAL, "(show|reveal|tell)( me)?( the)? answer", "(जवाब|उत्तर) (दिखाओ|बताओ)", "উত্তর (দেখাও|বলো)"),
        Rule(Action.TODO_READ, "(read|show|list|what are)( my| the)?( open| pending)? (tasks|to ?dos?|todo list)", "my tasks", "(मेरे )?(बाकी )?(काम|टास्क) (बताओ|पढ़ो|दिखाओ|सुनाओ)", "मेरे काम", "(আমার )?(বাকি )?(কাজ|টাস্ক)(গুলো)?( (বলো|পড়ো|দেখাও|শোনাও))", "আমার কাজ"),
        Rule(Action.NOTE_READ, "(read|show)( my| the)?( latest| last)? notes?", "my notes", "(मेरे |आखिरी )?नोट(्स)? (पढ़ो|सुनाओ|दिखाओ)", "(আমার |শেষ )?নোট(গুলো)? (পড়ো|শোনাও|দেখাও)"),
        Rule(Action.EXPENSE_TODAY, "(what (did i spend|are my expenses)|how much (did|have) i spen[dt]) today", "today'?s? (total )?(expenses?|spending)", "आज (का|के) (कुल )?(खर्चा?|खर्चे)( बताओ)?", "आज (मैंने )?कितना खर्च (किया|हुआ)", "আজকের (মোট )?খরচ( (কত|বলো))?", "আজ কত খরচ (হলো|হয়েছে|করেছি)"),
        Rule(Action.BRIEFING, "(good morning|(my |give me (my |a )?)?(morning |daily )?briefing)", "सुप्रभात", "(सुबह की )?(ब्रीफिंग|रिपोर्ट)( दो| सुनाओ)?", "সুপ্রভাত", "(সকালের )?(ব্রিফিং|রিপোর্ট)( দাও| শোনাও)?"),
        Rule(Action.PASTE, "paste( it| here)?", "पेस्ट करो", "পেস্ট করো"),
    )

    /** Rules with one or two captured arguments. Order matters: specific before generic. */
    private val withArgs = listOf(
        Rule(Action.SEARCH_SETTINGS, "search (in )?settings?(?: for)? (.+)", "(?:सेटिंग्स?) में (?:खोजो|ढूंढो|सर्च करो) (.+)", "(?:সেটিংস)(?:ে| এ)? (?:খোঁজো|খুঁজো|সার্চ করো) (.+)"),
        Rule(Action.ASK_ALL, "ask all(?: (?:of them|connectors|ai))?(?: (?:about|to))?[:,]? (.+)", "सब(?:से| से) पूछो[:,]? (.+)", "সবাইকে (?:জিজ্ঞেস|জিজ্ঞাসা) করো[:,]? (.+)"),
        Rule(Action.CARD_ADD, "(?:add |new )?(?:flash ?)?card[:,]? (.+?)\\s*=\\s*(.+)", "(?:नया )?(?:फ्लैश ?)?कार्ड(?: जोड़ो)?[:,]? (.+?)\\s*=\\s*(.+)", "(?:নতুন )?(?:ফ্ল্যাশ ?)?কার্ড(?: যোগ করো)?[:,]? (.+?)\\s*=\\s*(.+)"),
        Rule(Action.ASK_FILES, "(?:search|ask) (?:in )?(?:my )?files?(?: for| about)?[:,]? (.+)", "(?:मेरी )?(?:फ़ाइल|फाइल)(?:ों|्स)? (?:में|से) (?:खोजो|पूछो|ढूंढो)[:,]? (.+)", "(?:আমার )?ফাইল(?:ে|ে থেকে| থেকে|গুলোতে)? (?:খোঁজো|খুঁজো|জিজ্ঞেস করো)[:,]? (.+)"),
        Rule(Action.TODO_ADD, "(?:add|create|new) (?:a )?(?:task|to ?do)[:,]? (.+)", "add (.+) to (?:my )?(?:tasks|to ?do(?: list)?)", "(?:काम|टास्क) (?:जोड़ो|जोड़ें|लिखो)[:,]? (.+)", "(.+?) (?:काम|टास्क) (?:में )?(?:जोड़ो|जोड़ दो)", "(?:কাজ|টাস্ক) (?:যোগ করো|যুক্ত করো|লেখো)[:,]? (.+)", "(.+?) (?:কাজে|কাজ হিসেবে|টাস্কে) (?:যোগ করো|যুক্ত করো)"),
        Rule(Action.TODO_DONE, "(?:complete|finish|check off) (?:task |to ?do )?(.+)", "mark (?:task )?(.+?) (?:as )?(?:done|complete[d]?)", "(?:काम|टास्क) (.+?) (?:पूरा करो|पूरा हुआ|हो गया)", "(?:কাজ|টাস্ক) (.+?) (?:শেষ|সম্পন্ন|হয়ে গেছে)(?: করো)?"),
        Rule(Action.NOTE_ADD, "(?:add|take|make|create|new) (?:a )?note(?: that)?[:,]? (.+)", "note(?: down)?[:,] ?(.+)", "note down (.+)", "नोट (?:करो|लिखो|जोड़ो|बनाओ)[:,]? (.+)", "নোট (?:করো|লেখো|যোগ করো|নাও)[:,]? (.+)"),
        Rule(Action.EXPENSE_ADD, "(?:add |log )?(?:an )?expense[:,]? (?:of )?(?:rs\\.? |₹ ?|৳ ?)?(\\d+(?:\\.\\d+)?) ?(?:rupees |taka )?(?:for |on )?(.*)", "i? ?spent (?:rs\\.? |₹ ?|৳ ?)?(\\d+(?:\\.\\d+)?) ?(?:rupees |taka )?(?:for |on )?(.*)", "खर्चा? (?:जोड़ो |लिखो )?(\\d+(?:\\.\\d+)?) ?(?:रुपये|रुपए|टका)? ?(.*)", "(\\d+(?:\\.\\d+)?) ?(?:रुपये|रुपए|टका) (?:का )?खर्चा?(?: जोड़ो| लिखो)?[:,]? ?(.*)", "খরচ (?:যোগ করো |লেখো )?(\\d+(?:\\.\\d+)?) ?(?:টাকা|রুপি)? ?(.*)", "(\\d+(?:\\.\\d+)?) ?(?:টাকা|রুপি) খরচ(?: যোগ করো| লেখো)?[:,]? ?(.*)"),
        Rule(Action.REPLY_MESSAGE, "reply to (.+?) (?:saying|with|that)[:,]? (.+)", "reply(?: saying| with)?[:,]? ()(.+)", "(.+?) को (?:जवाब|रिप्लाई) (?:दो|भेजो|करो)[:,]? (.+)", "(?:जवाब|रिप्लाई) (?:दो|भेजो|करो)[:,]? ()(.+)", "(.+?)[ -]?কে (?:উত্তর|রিপ্লাই) (?:দাও|পাঠাও|করো)[:,]? (.+)", "(?:উত্তর|রিপ্লাই) (?:দাও|পাঠাও|করো)[:,]? ()(.+)"),
        Rule(Action.SHARE_VIDEO, "share (?:the )?video(?: named| called)? (.+)", "share (.+?) video", "(.+?) (?:वाली )?वीडियो (?:शेयर करो|भेजो)", "वीडियो (.+?) शेयर करो", "(.+?) (?:ভিডিও(?:টা|টি)?) (?:শেয়ার করো)", "ভিডিও (.+?) শেয়ার করো"),
        Rule(Action.PLAY_VIDEO, "play (?:the )?video(?: named| called)? (.+)", "play (.+?)(?: video)?(?: in mx player)?", "(.+?) (?:वाली )?वीडियो (?:चलाओ|प्ले करो)", "वीडियो (?:चलाओ|प्ले करो) (.+)", "(.+?) (?:ভিডিও(?:টা|টি)?) (?:চালাও|প্লে করো)", "ভিডিও (?:চালাও|প্লে করো) (.+)"),
        Rule(Action.DESCRIBE, "(?:write|make|create|generate) (?:a )?(?:video )?(?:description|caption)(?: and hashtags)? (?:for|about) (.+)", "(.+?) (?:के लिए|के बारे में) (?:वीडियो )?(?:डिस्क्रिप्शन|कैप्शन) (?:लिखो|बनाओ)", "(.+?) (?:এর জন্য|নিয়ে) (?:ভিডিও )?(?:ডেসক্রিপশন|ক্যাপশন) (?:লেখো|বানাও|তৈরি করো)"),
        Rule(Action.CALENDAR, "(?:add|create|schedule) (?:a |an )?(?:calendar )?(?:event|meeting|appointment)[:,]? (.+)", "(?:कैलेंडर (?:में )?)?(?:इवेंट|मीटिंग) (?:जोड़ो|बनाओ)[:,]? (.+)", "(?:ক্যালেন্ডারে )?(?:ইভেন্ট|মিটিং) (?:যোগ করো|বানাও|তৈরি করো)[:,]? (.+)"),
        Rule(Action.ALARM, "(?:set |create )?(?:an? )?alarm(?: for| at)? (.+)", "wake me (?:up )?at (.+)", "(.+?) (?:का |पर |बजे का )?अलार्म (?:लगाओ|लगा दो|सेट करो)", "अलार्म (?:लगाओ|सेट करो) (.+)", "(.+?) (?:অ্যালার্ম|এলার্ম) (?:দাও|সেট করো|লাগাও)", "(?:অ্যালার্ম|এলার্ম) (?:দাও|সেট করো) (.+)"),
        Rule(Action.TIMER, "(?:set |start )?(?:a )?timer(?: for| of)? (.+)", "(?:set |start )?(?:a )?(\\d+ ?(?:seconds?|minutes?|mins?|hours?)) timer", "(.+?) (?:का )?टाइमर (?:लगाओ|लगा दो|सेट करो|शुरू करो)", "(.+?)(?:ের| এর)? টাইমার (?:দাও|সেট করো|লাগাও|চালু করো)"),
        Rule(Action.CALL, "(?:call|phone|dial|ring) (.+)", "(.+?) को (?:कॉल|फोन) (?:करो|लगाओ|करें)", "(.+?)[ -]?কে (?:কল|ফোন) (?:করো|দাও|লাগাও)"),
        Rule(Action.TAP, "(?:tap|click|press)(?: on)? (.+)", "(.+?) (?:पर )?(?:टैप|क्लिक) करो", "(.+?)(?: এ|-এ)? (?:ট্যাপ|ক্লিক) করো"),
        Rule(Action.TYPE, "(?:type|enter text)[:,]? (.+)", "(?:टाइप करो|लिखो)[:,]? (.+)", "(?:টাইপ করো|লেখো)[:,]? (.+)", "(.+?) (?:टाइप करो)", "(.+?) (?:টাইপ করো)"),
        Rule(Action.OPEN_APP, "(?:open|launch|start) (.+?)(?: app)?", "(.+?) (?:ऐप )?(?:खोलो|खोलें|खोल दो|ओपन करो)", "(.+?) (?:অ্যাপ )?(?:খোলো|খুলুন|খুলে দাও|ওপেন করো)"),
    )

    private val forbiddenToggle = listOf(
        "(turn|switch) (on|off) .*(accessibility|voice ?lock).*", "(enable|disable|toggle) .*(accessibility|voice ?lock).*",
        "(accessibility|voice ?lock).* (on|off)", ".*(एक्सेसिबिलिटी|वॉइस लॉक).*(चालू|बंद|ऑन|ऑफ).*",
        ".*(অ্যাক্সেসিবিলিটি|ভয়েস লক).*(চালু|বন্ধ|অন|অফ).*"
    )

    /** Removes a leading wake word ("Mira, ...", "hey Mira ...", custom name). Returns null if absent. */
    fun stripWake(text: String, wakeName: String): String? {
        val names = linkedSetOf("mira", "meera", "মীরা", "মিরা", "मीरा", "मिरा")
        if (wakeName.isNotBlank()) names.add(wakeName.trim())
        val alt = names.joinToString("|") { Regex.escape(nfc(it)) }
        val m = Regex("(?:^|\\s)(?:(?:hey|hi|ok|okay|হেই|এই|हे|अरे)\\s+)?(?:$alt)(?![\\p{L}\\p{M}])[,.!।]?\\s*(.*)$", RegexOption.IGNORE_CASE)
            .find(normalize(text)) ?: return null
        return m.groupValues[1].trim()
    }

    /** "[connector name] do [task]" in the three languages. */
    private fun connector(text: String, names: List<String>): Command? {
        for (name in names.sortedByDescending { it.length }) {
            if (name.isBlank()) continue
            val n = Regex.escape(nfc(name))
            val m = Regex("^(?:(?:ask|use) )?$n[,:]? (?:do|দিয়ে|से)[,:]? (.+)$", RegexOption.IGNORE_CASE).find(text) ?: continue
            val task = m.groupValues[1].removeSuffix(" করো").removeSuffix(" करो")
            return Command(Action.ASK_CONNECTOR, name, task)
        }
        return null
    }

    fun parse(raw: String, connectorNames: List<String> = emptyList()): Command {
        val _raw = nfc(raw).lowercase().trim().trimEnd('.', '?', '!', '।')
        if (Regex("^(?:press|hit)? ?enter$|^submit$|^এন্টার(?: চাপো| দাও)?$|^সার্চ(?: চাপো| দাও)?$|^(?:एंटर|सर्च) दबाओ$").matches(_raw))
            return Command(Action.TYPE, "__ENTER__")
        Regex("^(?:search(?: for)?|find) (.+)$").find(_raw)?.let { return Command(Action.TYPE, "__SUBMIT__:" + it.groupValues[1].trim()) }
        Regex("^(.+?) (?:লিখে )?সার্চ (?:দাও|করো|দিন|করে দাও)$").find(_raw)?.let { return Command(Action.TYPE, "__SUBMIT__:" + it.groupValues[1].trim()) }
        Regex("^(.+?) (?:लिखकर )?(?:सर्च|खोज)(?: करो| दो)?$").find(_raw)?.let { return Command(Action.TYPE, "__SUBMIT__:" + it.groupValues[1].trim()) }
        if (Regex("^(?:play (?:the )?(?:first|this|top) video|(?:প্রথম )?ভিডিও(?:টা|টি)? (?:প্লে করো|চালাও)|(?:पहली|पहला|यह) वीडियो (?:चलाओ|प्ले करो))$").matches(_raw))
            return Command(Action.PLAY_VIDEO, "__FIRST__")
        Regex("^(?:কল|ফোন) (?:করো|দাও|লাগাও|দিন) (.+?)(?:[ -]?কে)?$").find(_raw)?.let {
            return Command(Action.CALL, it.groupValues[1].trim())
        }
        if (Regex("^(?:who is calling|who's calling|whose call|who called|কে কল করছে|কে ফোন করছে|কার কল(?: আসছে)?|কোন নাম্বার থেকে কল|कौन कॉल कर रहा|किसका कॉल).*$").matches(_raw))
            return Command(Action.TAP, "__WHO_CALLING__")
        if (Regex("^(?:open |pull down |show )?(?:notification(?:s| bar| shade| panel)?|নোটিফিকেশন(?: বার)?(?: নামাও| খোলো| দেখাও)?)$").matches(_raw))
            return Command(Action.TAP, "__NOTIF__")
        if (Regex("^(?:open |pull down |show )?(?:quick settings|control center|কুইক সেটিংস(?: নামাও| খোলো)?|উপরের সেটিংস(?: নামাও| খোলো)?)$").matches(_raw))
            return Command(Action.TAP, "__QS__")
        if (Regex("^(?:turn (?:on|off) |toggle |open )?(?:wi-?fi|mobile data|data|internet|bluetooth|hotspot|airplane mode|flight mode|location|gps|ওয়াইফাই|ডাটা|ব্লুটুথ|হটস্পট|এয়ারপ্লেন মোড|লোকেশন)(?: (?:on|off|চালু|বন্ধ|খোলো|করো))?$").matches(_raw))
            return Command(Action.TAP, "__PANEL__:" + _raw)
        Regex("^(?:whatsapp|হোয়াটসঅ্যাপ(?:ে)?|व्हाट्सएप(?: पर)?) (?:video )?call (.+)$").find(_raw)?.let {
            val tag = if (_raw.contains("video")) "__WAVID__:" else "__WA__:"
            return Command(Action.CALL, tag + it.groupValues[1].trim())
        }
        Regex("^(?:call|video call) (.+?) (?:on|in) whatsapp$").find(_raw)?.let {
            val tag = if (_raw.contains("video")) "__WAVID__:" else "__WA__:"
            return Command(Action.CALL, tag + it.groupValues[1].trim())
        }
        Regex("^(?:হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপ থেকে) (.+?)(?:[ -]?কে)? (ভিডিও )?কল (?:দাও|করো|লাগাও|দিন)$").find(_raw)?.let {
            val tag = if (it.groupValues[2].isNotBlank()) "__WAVID__:" else "__WA__:"
            return Command(Action.CALL, tag + it.groupValues[1].trim())
        }
        Regex("^(?:व्हाट्सएप पर) (.+?) को (वीडियो )?कॉल (?:करो|लगाओ|दो)$").find(_raw)?.let {
            val tag = if (it.groupValues[2].isNotBlank()) "__WAVID__:" else "__WA__:"
            return Command(Action.CALL, tag + it.groupValues[1].trim())
        }
        Regex("^(?:tap|click) (?:at )?(\\d{1,3})%?[,\\s]+(\\d{1,3})%?$").find(_raw)?.let {
            return Command(Action.TAP, "__XY__:" + it.groupValues[1] + "," + it.groupValues[2])
        }
        Regex("^swipe (\\d{1,3})%?[,\\s]+(\\d{1,3})%?[,\\s]+(\\d{1,3})%?[,\\s]+(\\d{1,3})%?$").find(_raw)?.let {
            return Command(Action.TAP, "__SWIPE__:" + it.groupValues[1] + "," + it.groupValues[2] + "," + it.groupValues[3] + "," + it.groupValues[4])
        }
        var text = normalize(raw)
        text = text.replace(re("^$PLEASE"), "")
        if (forbiddenToggle.any { re("^$it$").matches(text) }) return Command(Action.REFUSED_TOGGLE)
        for (rule in exact) if (rule.patterns.any { re("^(?:$it)$").matches(text) }) return Command(rule.action)
        connector(text, connectorNames)?.let { return it }
        for (rule in withArgs) for (p in rule.patterns) {
            val m = re("^(?:$p)$").find(text) ?: continue
            // The optional "(in )?" group of settings search is not an argument.
            val groups = m.groupValues.drop(1).let { if (rule.action == Action.SEARCH_SETTINGS && it.size > 1) listOf(it.last()) else it }
            val a = groups.getOrElse(0) { "" }.trim()
            val b = groups.getOrElse(1) { "" }.trim()
            return Command(rule.action, a, b)
        }
        return Command(Action.QUESTION, raw.trim())
    }

    private val pmWords = listOf("pm", "p.m", "evening", "night", "afternoon", "রাত", "সন্ধ্যা", "বিকেল", "বিকাল", "দুপুর", "शाम", "रात", "दोपहर")
    private val amWords = listOf("am", "a.m", "morning", "সকাল", "ভোর", "सुबह")

    /** Returns hour (0-23) and minute, or null. */
    fun parseClock(input: String): Pair<Int, Int>? {
        val s = normalize(input).lowercase()
        val m = Regex("(\\d{1,2})(?:[:. ](\\d{2}))?").find(s) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (h > 23 || min > 59) return null
        fun has(w: String) = if (w.all { it.code < 128 }) Regex("(?<![a-z])${Regex.escape(w)}(?![a-z])").containsMatchIn(s) else s.contains(nfc(w))
        if (pmWords.any(::has)) {
            val midnight = h == 12 && (has("night") || has("রাত") || has("रात"))
            if (midnight) h = 0 else if (h < 12) h += 12
        } else if (amWords.any(::has) && h == 12) h = 0
        return h to min
    }

    /** Parses durations like "1 hour 30 minutes" or "৫ মিনিট" into seconds. */
    fun parseDuration(input: String): Int? {
        val s = normalize(input).lowercase()
        val units = listOf(
            nfc("hours?|hrs?|ঘণ্টা|ঘন্টা|घंटे|घंटा|घण्टे") to 3600,
            nfc("minutes?|mins?|মিনিট|मिनट") to 60,
            nfc("seconds?|secs?|সেকেন্ড|सेकंड|सेकेंड") to 1
        )
        var total = 0
        for ((u, mult) in units) Regex("(\\d+) ?(?:$u)").findAll(s).forEach { total += it.groupValues[1].toInt() * mult }
        if (total == 0) total = (s.toIntOrNull() ?: 0) * 60
        return total.takeIf { it in 1..86_400 }
    }
}
