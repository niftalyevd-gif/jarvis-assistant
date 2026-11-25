package com.user.jarvis

import android.content.Context
import android.content.Intent

/**
 * Opens apps by matching spoken text against installed apps' display names.
 * "Closing" another app isn't something Android lets a normal app do to a
 * different app (no API for it, by design, since Android 5 — otherwise any
 * app could kill any other app). The closest honest equivalents are listed
 * in closeApp()'s comment below.
 */
class AppLauncher(private val context: Context) {

    private val packageManager = context.packageManager

    /** Returns true if it found and launched something matching [spokenName]. */
    fun openApp(spokenName: String): Boolean {
        val apps = packageManager.getInstalledApplications(0)
        val match = apps.firstOrNull {
            packageManager.getApplicationLabel(it).toString()
                .contains(spokenName, ignoreCase = true)
        } ?: return false

        val launchIntent = packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return true
    }

    /**
     * True "close this other app" is intentionally blocked by Android for all
     * normal (non-system) apps — it's a security boundary, not a missing
     * feature we can code around. Two honest options instead:
     *  1. Bring the user to the system Recent Apps / App Info screen so they
     *     swipe it away themselves (one line: context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ...))).
     *  2. If this is YOUR OWN app's background task/service, you can stop
     *     that directly — see stopOwnBackgroundWork() below as a placeholder.
     */
    fun stopOwnBackgroundWork() {
        // Example: context.stopService(Intent(context, SomeBackgroundService::class.java))
    }
}
