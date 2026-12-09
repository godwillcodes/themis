package codes.godwill.themis.ingest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.places.PlaceTrigger
import java.util.concurrent.TimeUnit

/**
 * Hears that an SMS arrived and nothing more. It never reads the message from the broadcast:
 * it asks for the same inbox scan every other trigger uses, a few seconds later, so the message
 * gets the one identity the inbox gives it and a long message arrives already joined. A second
 * check follows about a minute after that scan, because the default SMS app writes the message
 * to the inbox itself and can be slower than the first scan.
 *
 * When the owner has turned on "Where you paid", a text from an allowed sender (its sender's
 * address only is read, never its text) also starts a location fix ([PlaceTrigger]).
 */
class SmsReceivedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        ScanScheduler.afterSms(context)
        PlaceTrigger.onSms(context, intent, ::goAsync)
    }
}

/** Every way a scan is requested. All of them run [ScanWorker], which runs [Ingestor.scan]. */
object ScanScheduler {
    const val WORK_AFTER_SMS = "themis.scan.after-sms"
    const val WORK_NOW = "themis.scan.now"
    const val WORK_DAILY = "themis.scan.daily"
    const val WORK_SMS_FOLLOW_UP = "themis.scan.sms-follow-up"
    const val KEY_TRIGGER = "trigger"
    const val KEY_FOLLOW_UP = "follow_up"

    /** Long enough for the phone to store every part of a long message before it is read. */
    const val AFTER_SMS_DELAY_SECONDS = 5L

    /**
     * The second look after a new SMS, counted from the end of the first scan. The receiver
     * fires when the message reaches the phone; the default SMS app writes it to the inbox on
     * its own schedule, which on a busy or dozing phone can take longer than the first delay.
     */
    const val FOLLOW_UP_DELAY_SECONDS = 60L

    /**
     * A new SMS. Replacing any scan already waiting gives a burst of messages one scan; a scan
     * already running is replaced too (it ends as CANCELLED), which is safe because every scan
     * writes in transactions and the replacement reads the inbox afresh, so a message that
     * arrived after the running scan read the inbox is not missed.
     */
    fun afterSms(context: Context) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setInitialDelay(AFTER_SMS_DELAY_SECONDS, TimeUnit.SECONDS)
            .setInputData(workDataOf(KEY_TRIGGER to ScanTrigger.SMS_RECEIVED.name))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_AFTER_SMS, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * First run, every app open, a manual refresh or a granted permission. An app open keeps a
     * scan already waiting or running ([ExistingWorkPolicy.KEEP]); a granted permission passes
     * [ExistingWorkPolicy.APPEND_OR_REPLACE], so its scan runs after any scan that started
     * before the permission was there.
     */
    fun now(context: Context, trigger: ScanTrigger, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setInputData(workDataOf(KEY_TRIGGER to trigger.name))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NOW, policy, request)
    }

    /**
     * The check after a scan for a new SMS. Unique and replaced, so a burst of messages leaves
     * one follow-up, timed from the latest scan. It is a scan like any other and schedules nothing.
     */
    fun followUpAfterSms(context: Context) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setInitialDelay(FOLLOW_UP_DELAY_SECONDS, TimeUnit.SECONDS)
            .setInputData(workDataOf(KEY_TRIGGER to ScanTrigger.SMS_RECEIVED.name, KEY_FOLLOW_UP to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_SMS_FOLLOW_UP, ExistingWorkPolicy.REPLACE, request)
    }

    /** Once a day in the background. Kept across app updates and restarts by WorkManager. */
    fun daily(context: Context) {
        val request = PeriodicWorkRequestBuilder<ScanWorker>(1, TimeUnit.DAYS)
            .setInputData(workDataOf(KEY_TRIGGER to ScanTrigger.DAILY.name))
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val trigger = inputData.getString(ScanScheduler.KEY_TRIGGER)
            ?.let { name -> ScanTrigger.entries.firstOrNull { it.name == name } } ?: ScanTrigger.MANUAL
        val graph = (applicationContext as GraphOwner).graph
        val result = graph.ingestor.scan(trigger)
        if (trigger == ScanTrigger.SMS_RECEIVED && !inputData.getBoolean(ScanScheduler.KEY_FOLLOW_UP, false)) {
            ScanScheduler.followUpAfterSms(applicationContext)
        }
        return when {
            result.transient && runAttemptCount < MAX_ATTEMPTS -> Result.retry()
            else -> Result.success()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
