package codes.godwill.themis.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import codes.godwill.themis.data.GraphOwner
import java.util.concurrent.TimeUnit

/** Asks for the prompt pass to run again at a moment: when a waiting entry settles, or when quiet hours end. */
fun interface PromptScheduler {
    fun checkAt(atMs: Long, nowMs: Long)
}

/**
 * One unique WorkManager job, replaced by each request, so there is only ever the next check.
 * The pass it runs reads the stored ledger and rebuilds nothing.
 */
class WorkManagerPromptScheduler(context: Context) : PromptScheduler {
    private val context = context.applicationContext

    override fun checkAt(atMs: Long, nowMs: Long) {
        val request = OneTimeWorkRequestBuilder<PromptCheckWorker>()
            .setInitialDelay((atMs - nowMs).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        const val WORK_NAME = "themis.prompts.check"
    }
}

class PromptCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            (applicationContext as GraphOwner).graph.prompts?.check()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // check() books a later pass after a failure of its own; nothing else to do here.
        }
        return Result.success()
    }
}
