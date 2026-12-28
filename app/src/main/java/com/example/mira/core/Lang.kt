package com.example.mira.core

import java.text.Normalizer

enum class Lang(val tag: String, val english: String, val native: String) {
    EN("en-IN", "English", "English"),
    BN("bn-IN", "Bengali", "বাংলা"),
    HI("hi-IN", "Hindi", "हिन्दी");

    /** Picks the string matching this language. Forces all three translations at every call site. */
    fun pick(en: String, bn: String, hi: String): String = when (this) { EN -> en; BN -> bn; HI -> hi }

    companion object {
        /** Script-based detection so replies follow the language the user spoke or typed. */
        fun detect(text: String, fallback: Lang = EN): Lang {
            var bn = 0; var hi = 0; var en = 0
            for (c in text) when (c) {
                in '\u0980'..'\u09FF' -> bn++
                '\u0964', '\u0965' -> Unit
                in '\u0900'..'\u097F' -> hi++
                in 'a'..'z', in 'A'..'Z' -> en++
            }
            return when {
                bn == 0 && hi == 0 && en == 0 -> fallback
                bn > 0 && bn >= hi -> BN
                hi > 0 -> HI
                else -> EN
            }
        }
    }
}

fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

/** Converts Bengali and Devanagari digits to ASCII digits. */
fun asciiDigits(s: String): String = buildString {
    for (c in s) append(
        when (c) {
            in '\u09E6'..'\u09EF' -> '0' + (c - '\u09E6')
            in '\u0966'..'\u096F' -> '0' + (c - '\u0966')
            else -> c
        }
    )
}
