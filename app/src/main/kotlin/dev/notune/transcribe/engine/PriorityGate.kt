package dev.notune.transcribe.engine

import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Lets one job run at a time, the most urgent first (a smaller number is more
 * urgent). A hold keeps less urgent jobs waiting, also while nothing urgent
 * runs, and asks a running one to stop.
 */
internal class PriorityGate {
    private class Job(val priority: Int, val order: Long, val onPreempt: () -> Unit) {
        val granted = CompletableDeferred<Unit>()
    }

    private val lock = Any()
    private val waiting = mutableListOf<Job>()
    private val holds = mutableListOf<Int>()
    private var running: Job? = null
    private var counter = 0L

    suspend fun <T> run(priority: Int, onPreempt: () -> Unit, block: suspend () -> T): T {
        val job = synchronized(lock) {
            Job(priority, counter++, onPreempt).also {
                waiting += it
                grantNext()
            }
        }
        try {
            job.granted.await()
        } catch (e: CancellationException) {
            synchronized(lock) { if (!waiting.remove(job)) finish() }
            throw e
        }
        try {
            return block()
        } finally {
            synchronized(lock) { finish() }
        }
    }

    /** Until closed, only jobs of this priority or more urgent ones start. */
    fun hold(priority: Int): Closeable {
        val preempted = synchronized(lock) {
            holds += priority
            running?.takeIf { it.priority > priority }
        }
        preempted?.onPreempt?.invoke()
        var open = true
        return Closeable {
            synchronized(lock) {
                if (open) {
                    open = false
                    holds.remove(priority)
                    grantNext()
                }
            }
        }
    }

    private fun finish() {
        running = null
        grantNext()
    }

    private fun grantNext() {
        if (running != null) return
        val limit = holds.minOrNull() ?: Int.MAX_VALUE
        val next = waiting.filter { it.priority <= limit }.minWithOrNull(compareBy({ it.priority }, { it.order })) ?: return
        waiting.remove(next)
        running = next
        next.granted.complete(Unit)
    }
}
