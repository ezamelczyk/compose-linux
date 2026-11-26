/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:OptIn(
    ExperimentalForeignApi::class,
    InternalCoroutinesApi::class,
    ExperimentalCoroutinesApi::class,
)

package androidx.compose.ui.window

import cwl.cwl_wakefd_create
import cwl.cwl_wakefd_drain
import cwl.cwl_wakefd_signal
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable

/**
 * The UI thread's dispatcher: the thread running [application]. Work posted from any thread is
 * queued and the event loop is woken through an eventfd. kotlinx.coroutines has no Dispatchers.Main
 * on Linux, so Compose uses this instead.
 */
object LinuxMainDispatcher : MainCoroutineDispatcher(), Delay {
    private val lock = SynchronizedObject()
    private val queue = ArrayDeque<Runnable>()
    private val timers = ArrayList<Timer>()
    private val clockStart = TimeSource.Monotonic.markNow()
    private var timerSeq = 0L

    /** Polled by the event loop; becomes readable when work is posted. */
    internal val wakeFd: Int = cwl_wakefd_create()

    private class Timer(val deadlineMs: Long, val seq: Long, val block: Runnable) :
        DisposableHandle {
        var cancelled = false

        override fun dispose() {
            cancelled = true
        }
    }

    internal fun nowMs(): Long = clockStart.elapsedNow().inWholeMilliseconds

    override val immediate: MainCoroutineDispatcher
        get() = this

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(lock) { queue.addLast(block) }
        cwl_wakefd_signal(wakeFd)
    }

    private fun schedule(timeMillis: Long, block: Runnable): Timer {
        val timer =
            synchronized(lock) {
                val t = Timer(nowMs() + timeMillis.coerceAtLeast(0), timerSeq++, block)
                // Keep sorted by deadline, FIFO among equal deadlines.
                var i = timers.size
                while (i > 0 && timers[i - 1].deadlineMs > t.deadlineMs) i--
                timers.add(i, t)
                t
            }
        cwl_wakefd_signal(wakeFd)
        return timer
    }

    override fun scheduleResumeAfterDelay(
        timeMillis: Long,
        continuation: CancellableContinuation<Unit>,
    ) {
        val timer =
            schedule(timeMillis, Runnable { with(continuation) { resumeUndispatched(Unit) } })
        continuation.invokeOnCancellation { timer.dispose() }
    }

    override fun invokeOnTimeout(
        timeMillis: Long,
        block: Runnable,
        context: CoroutineContext,
    ): DisposableHandle = schedule(timeMillis, block)

    /** Milliseconds until the next piece of work is due: 0 = now, -1 = nothing scheduled. */
    internal fun nextTimeoutMs(): Int =
        synchronized(lock) {
            if (queue.isNotEmpty()) return@synchronized 0
            timers.removeAll { it.cancelled }
            val next = timers.firstOrNull() ?: return@synchronized -1
            (next.deadlineMs - nowMs()).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        }

    /** Runs the tasks queued so far and the timers that are due. Called by the event loop. */
    internal fun runPending() {
        cwl_wakefd_drain(wakeFd)
        val now = nowMs()
        val due = ArrayList<Runnable>()
        synchronized(lock) {
            while (timers.isNotEmpty() && timers[0].deadlineMs <= now) {
                val t = timers.removeAt(0)
                if (!t.cancelled) due += t.block
            }
            due.addAll(queue)
            queue.clear()
        }
        for (task in due) task.run()
    }

    override fun toString(): String = "LinuxMainDispatcher"
}
