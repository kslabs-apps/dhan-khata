package com.ks.expense

import android.app.Instrumentation
import android.content.Intent

/** Catches the page the app opens in the browser, so the test never leaves the app. */
internal class OpenedPage : Instrumentation.ActivityMonitor() {
    @Volatile var url: String? = null
        private set

    override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
        if (intent.action != Intent.ACTION_VIEW) return null
        url = intent.dataString
        return Instrumentation.ActivityResult(0, null)
    }
}
