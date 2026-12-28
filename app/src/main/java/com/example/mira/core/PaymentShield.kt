package com.example.mira.core

/** Decides which apps are off limits to Mira's Accessibility reading, tapping and typing. */
object PaymentShield {
    private val known = setOf(
        "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel", "net.one97.paytm",
        "com.phonepe.app", "in.org.npci.upiapp", "in.amazon.mShop.android.shopping", "com.bKash.customerapp",
        "com.konasl.nagad", "com.dbbl.mbs.apps.main", "com.paypal.android.p2pmobile", "com.binance.dev",
        "com.coinbase.android", "com.wallet.crypto.trustapp", "io.metamask", "com.csam.icici.bank.imobile",
        "com.snapwork.hdfc", "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.axis.mobile",
        "com.msf.kbank.mobile", "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android",
        "com.idlc.islamicfinance", "com.thecitybank.citytouch", "com.ebl.skybanking", "com.samsung.android.spay",
        "com.samsung.android.samsungpay.gear", "com.squareup.cash", "com.venmo", "com.transferwise.android",
        "com.revolut.revolut", "com.kubi.kucoin", "com.bybit.app", "com.okinc.okex.gp", "com.bitget.exchange"
    )
    private val words = listOf(
        "bank", "wallet", "payment", "paytm", "phonepe", "bkash", "nagad", "upay", "paisa", "crypto", "bitcoin",
        "binance", "coinbase", "metamask", "paypal", "finance", "money", "trading", "broker", "loan",
        "ব্যাংক", "ওয়ালেট", "পেমেন্ট", "বিকাশ", "নগদ", "बैंक", "वॉलेट", "भुगतान"
    )
    private val payToken = Regex("(^|[._ -])(pay|gpay|spay|coin|bhim|upi)($|[._ -])|pay$|^pay", RegexOption.IGNORE_CASE)

    fun isBlocked(pkg: String, label: String = "", extra: Set<String> = emptySet()): Boolean {
        if (pkg == "com.example.mira") return false
        if (pkg in known || pkg in extra) return true
        val hay = nfc("$pkg $label").lowercase()
        if (words.any { hay.contains(nfc(it)) }) return true
        return pkg.split('.').any { payToken.containsMatchIn(it) } || label.split(' ').any { payToken.containsMatchIn(it) }
    }

    /** Text that must never be tapped on the user's behalf without a fresh confirmation. */
    private val risky = Regex(nfc("\\b(send|pay|buy|purchase|transfer|delete|remove|confirm|order|checkout)\\b|পাঠান|পাঠাও|কিনুন|মুছুন|भेजें|भेजो|खरीदें|हटाएं|ডিলিট|डिलीट"), RegexOption.IGNORE_CASE)
    private val publish = Regex(nfc("\\b(publish|post|upload)\\b|প্রকাশ|পোস্ট|পাবলিশ|प्रकाशित|पोस्ट|पब्लिश"), RegexOption.IGNORE_CASE)

    fun isRisky(label: String) = risky.containsMatchIn(nfc(label))
    /** Publishing is always left to the user. */
    fun isPublish(label: String) = publish.containsMatchIn(nfc(label))
}
