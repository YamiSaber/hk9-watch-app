package com.hk9.watch

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Copies phone notifications to the watch. */
class NotificationForwarder : NotificationListenerService() {

    private val recent = LinkedHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        val prefs = Prefs(this)
        if (!prefs.notificationsOn) return
        val service = WatchService.instance ?: return
        val pkg = sbn.packageName
        if (pkg == packageName) return

        val n = sbn.notification
        // Skip ongoing (music players, downloads), group summaries and silent system stuff.
        if (sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_CALL) return // handled by CallReceiver

        val allowed = prefs.allowedApps
        if (prefs.onlySelectedApps) {
            if (pkg !in allowed) return
        } else if (pkg in SYSTEM_NOISE) return

        if (prefs.followDnd && silencedByDnd(sbn.key, rankingMap)) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        // The normal text is the actual message; big text often repeats it with extra lines.
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        val message = if (title.isNotEmpty() && text.isNotEmpty()) "$title: $text" else title + text

        // Many apps re-post the same notification; don't buzz twice within 10 s.
        val key = "$pkg|$message"
        val now = System.currentTimeMillis()
        recent.entries.removeAll { now - it.value > 10_000 }
        if (recent.containsKey(key)) return
        recent[key] = now

        service.notifyWatch(Protocol.sourceFor(pkg, prefs.extraIcons, prefs.swapFacebook), message)
    }

    /** Do Not Disturb is on and this notification isn't one the user lets through (like a priority contact). */
    private fun silencedByDnd(key: String, map: RankingMap?): Boolean {
        val ranking = Ranking()
        val allowed = map?.getRanking(key, ranking) == true && ranking.matchesInterruptionFilter()
        return dndBlocks(currentInterruptionFilter, allowed)
    }

    companion object {
        /** [filter] = the phone's Do Not Disturb state; unknown counts as off, so nothing is lost by mistake. */
        fun dndBlocks(filter: Int, allowedThrough: Boolean) =
            filter != INTERRUPTION_FILTER_ALL && filter != INTERRUPTION_FILTER_UNKNOWN && !allowedThrough

        val SYSTEM_NOISE = setOf(
            "android", "com.android.systemui", "com.android.providers.downloads",
            "com.google.android.gms", "com.android.vending", "com.android.phone",
            "com.android.server.telecom", "com.samsung.android.incallui", "com.google.android.dialer"
        )
    }
}
