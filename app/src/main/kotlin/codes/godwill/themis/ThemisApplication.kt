package codes.godwill.themis

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import codes.godwill.themis.data.AppGraph
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.ingest.ScanScheduler
import codes.godwill.themis.ingest.ScanTrigger

/**
 * Holds the one [AppGraph] of the process and starts the reads that do not depend on a screen:
 * a scan every time the app comes to the foreground (which includes the first run) and the
 * daily background scan. New messages are handled by the SMS receiver.
 */
class ThemisApplication : Application(), GraphOwner {

    override val graph: AppGraph by lazy { AppGraph.forDevice(this) }

    override fun onCreate() {
        super.onCreate()
        ScanScheduler.daily(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ScanScheduler.now(this@ThemisApplication, ScanTrigger.APP_OPEN)
            }
        })
    }
}
