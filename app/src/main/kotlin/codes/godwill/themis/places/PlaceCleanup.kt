package codes.godwill.themis.places

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.ingest.ScanTrigger
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * The clean-up after a text from a bank: once a fix has waited [PlaceStore.KEEP_UNMATCHED_MS],
 * a scan stores anything still missing and links what it can, and every fix that matched no
 * payment is deleted. Replaced by each new text, so it runs once, after the latest.
 */
object PlaceCleanup {
    const val WORK = "themis.places.cleanup"

    /** A minute past the wait, so every row is past it when the clean-up runs. */
    const val DELAY_MS = PlaceStore.KEEP_UNMATCHED_MS + 60_000L

    fun schedule(context: Context) {
        val request = OneTimeWorkRequestBuilder<PlaceCleanupWorker>()
            .setInitialDelay(DELAY_MS, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }
}

class PlaceCleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as GraphOwner).graph
        // A scan links inside itself; the link after it also runs when the scan could not (no SMS access).
        try {
            graph.ingestor.scan(ScanTrigger.SMS_RECEIVED)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
        graph.places.link()
        return Result.success()
    }
}
