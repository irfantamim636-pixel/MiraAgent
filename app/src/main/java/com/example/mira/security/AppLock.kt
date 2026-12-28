package com.example.mira.security

import android.content.Context
import android.content.Intent
import com.example.mira.core.Prefs

/** Requires authentication before user selected apps; a success stays valid for 30 seconds. */
object AppLock {
    private const val GRACE = 30_000L
    private val unlockedUntil = HashMap<String, Long>()
    private var passed: String? = null

    fun onForeground(context: Context, pkg: String) {
        if (!Prefs.appLock || pkg == context.packageName || pkg == "com.android.systemui") return
        if (pkg != passed) passed = null
        if (pkg !in Prefs.lockedApps || pkg == passed) return
        if (System.currentTimeMillis() < (unlockedUntil[pkg] ?: 0)) { passed = pkg; return }
        context.startActivity(Intent(context, AppLockActivity::class.java)
            .putExtra(AppLockActivity.EXTRA_PACKAGE, pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
    }

    fun success(pkg: String) {
        unlockedUntil[pkg] = System.currentTimeMillis() + GRACE
        passed = pkg
    }

    fun reset() { passed = null; unlockedUntil.clear() }
}
