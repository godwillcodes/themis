package codes.godwill.themis

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import codes.godwill.themis.data.AppGraph
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.ingest.ScanScheduler
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.notify.NotificationSettings
import codes.godwill.themis.notify.WeeklySummary

/**
 * Holds the one [AppGraph] of the process and starts the reads that do not depend on a screen:
 * a scan every time the app comes to the foreground (which includes the first run) and the
 * daily background scan. New messages are handled by the SMS receiver. Creates the notification
 * channels, and keeps the weekly summary, the daily update and the balance check scheduled while
 * the owner has them on.
 */
class ThemisApplication : Application(), GraphOwner {

    override val graph: AppGraph by lazy { AppGraph.forDevice(this) }

    override fun onCreate() {
        super.onCreate()
        ScanScheduler.daily(this)
        AndroidPromptPoster.ensureChannels(this)
        val notifications = NotificationSettings.forDevice(this)
        if (notifications.weeklySummaryEnabled()) WeeklySummary.schedule(this, true)
        // The daily update and the balance check are on by default: put their schedules in place (an existing one is kept).
        codes.godwill.themis.notify.DailyUpdateNotice.schedule(this, notifications.dailyUpdateEnabled(), notifications.dailyUpdateMinute())
        codes.godwill.themis.notify.BalanceCheckNotice.schedule(this, notifications.balanceCheckEnabled())
        // The build's digest at every start, not only when a screen opens: the connected build puts its
        // morning schedule back in place; the offline build removes what a connected build left, its schedule included.
        codes.godwill.themis.digest.FlavorDigest.feature(this)
        // The same for the chat: the offline build deletes any conversations a connected build kept.
        codes.godwill.themis.chat.FlavorChat.feature(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ScanScheduler.now(this@ThemisApplication, ScanTrigger.APP_OPEN)
            }
        })
    }
}
