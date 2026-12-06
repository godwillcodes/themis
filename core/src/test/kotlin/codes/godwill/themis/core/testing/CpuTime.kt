package codes.godwill.themis.core.testing

import java.lang.management.ManagementFactory

/**
 * Time for tests that bound how long something takes, measured so a busy machine cannot fail
 * them: the CPU time of the calling thread, not the wall clock. A parallel test run, a build in
 * the background or another process on the same cores slows the wall clock but not this
 * thread's own CPU time. Garbage collection and JIT compilation run on other threads and are
 * not counted either. Falls back to the wall clock only on a JVM that cannot measure thread CPU
 * time (HotSpot, which the build uses, can).
 */
object CpuTime {
    private val threads = ManagementFactory.getThreadMXBean()
    private val supported = threads.isCurrentThreadCpuTimeSupported &&
        (threads.isThreadCpuTimeEnabled || runCatching { threads.isThreadCpuTimeEnabled = true }.isSuccess)

    private fun nowNs(): Long = if (supported) threads.currentThreadCpuTime else System.nanoTime()

    /** [block]'s result and the CPU time it took, in milliseconds. */
    fun <T> measure(block: () -> T): Pair<T, Long> {
        val t0 = nowNs()
        val result = block()
        return result to (nowNs() - t0) / 1_000_000
    }

    /** The CPU time [block] took, in milliseconds. */
    fun ms(block: () -> Unit): Long = measure(block).second

    /** The fastest of [runs] runs of [block], in milliseconds of CPU time. */
    fun bestMs(runs: Int = 5, block: () -> Unit): Long = (1..runs).minOf {
        System.gc()
        ms(block)
    }
}
