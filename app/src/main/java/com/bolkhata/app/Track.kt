package com.bolkhata.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.google.android.play.core.review.ReviewManagerFactory
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Two small signals for growing the app. Firebase Analytics sends "first_entry" the first time someone saves an entry,
 * so Google Ads can look for people who really use the app instead of plain installs. Google Play's own review card is
 * asked for once, after the app has been used for a while. Nothing from the entries (names, amounts, words) is sent.
 */
object Track {
    private const val PREFS = "track"
    /** The review card waits for this many saved entries and this many days since install. */
    private const val REVIEW_AFTER_ENTRIES = 10
    private const val REVIEW_AFTER_DAYS = 3

    /** Called whenever the entries change: counts the new ones and sends "first_entry" once. */
    fun saved(context: Context, before: List<Entry>, after: List<Entry>) {
        if (after.size <= before.size) return
        val old = before.mapTo(HashSet()) { it.id }
        val added = after.count { it.id !in old }
        if (added == 0) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.edit().putInt("entries", p.getInt("entries", 0) + added).apply()
        if (!p.getBoolean("first", false)) {
            runCatching { FirebaseAnalytics.getInstance(context).logEvent("first_entry", null) }
            p.edit().putBoolean("first", true).apply()
        }
        context.activity()?.let { askReview(it) }
    }

    /** Google Play's review card, once, in the Play build only; Play itself decides whether it really shows. */
    private fun askReview(activity: Activity) {
        if (!BuildConfig.PLAY) return
        val p = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getBoolean("reviewAsked", false) || p.getInt("entries", 0) < REVIEW_AFTER_ENTRIES) return
        val installed = runCatching { activity.packageManager.getPackageInfo(activity.packageName, 0).firstInstallTime }.getOrDefault(0L)
        if (System.currentTimeMillis() - installed < REVIEW_AFTER_DAYS * 86_400_000L) return
        p.edit().putBoolean("reviewAsked", true).apply()
        runCatching {
            val manager = ReviewManagerFactory.create(activity)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (task.isSuccessful) manager.launchReviewFlow(activity, task.result)
            }
        }
    }

    private fun Context.activity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
