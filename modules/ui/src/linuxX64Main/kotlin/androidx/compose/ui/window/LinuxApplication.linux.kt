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

@file:OptIn(ExperimentalForeignApi::class, InternalComposeUiApi::class)

package androidx.compose.ui.window

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cwl.cwl_fd
import cwl.cwl_prepare
import cwl.cwl_process
import cwl.cwl_timeout
import cwl.cwl_wakefd_signal
import kotlin.time.TimeSource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import platform.posix.EINTR
import platform.posix.POLLIN
import platform.posix.errno
import platform.posix.poll
import platform.posix.pollfd

/** Receiver of [application]'s content. */
interface ApplicationScope {
    /** Closes all windows and returns from [application]. */
    fun exitApplication()
}

/** Receiver of a [Window]'s content. */
interface WindowScope {
    val window: LinuxWindow
}

/**
 * Runs a Compose application on the calling thread (which becomes the UI thread) until
 * [ApplicationScope.exitApplication] is called or the last window is gone.
 *
 * The [content] is composed like on the desktop target: declare windows with [Window].
 */
fun application(content: @Composable ApplicationScope.() -> Unit) {
    var running = true
    var frameRequested = true
    val loop = LinuxWindows.loop
    val recomposer = FrameRecomposer(LinuxMainDispatcher) {
        frameRequested = true
        loop.wake()
    }
    val scope = object : ApplicationScope {
        override fun exitApplication() {
            running = false
            loop.wake()
        }
    }
    val composition = Composition(UnitApplier, recomposer.compositionContext)
    composition.setContent { scope.content() }

    var hadWindows = false
    val clock = TimeSource.Monotonic.markNow()
    loop.run(
        isRunning = {
            if (LinuxWindows.windows.isNotEmpty()) hadWindows = true
            running && !(hadWindows && LinuxWindows.windows.isEmpty())
        },
        onIteration = {
            if (frameRequested) {
                frameRequested = false
                recomposer.performFrame(clock.elapsedNow().inWholeNanoseconds)
            }
        },
    )
    composition.dispose()
    LinuxWindows.windows.toList().forEach { it.dispose() }
    recomposer.close()
}

/**
 * A native Wayland window. Mirrors the desktop target's `Window`:
 * - [visible] = false unmaps the window but keeps its content alive;
 * - [state] controls placement (floating / maximized / fullscreen) and the initial size;
 * - [appId] is the Wayland app id (used by compositors for icons and window rules).
 */
@Composable
fun ApplicationScope.Window(
    onCloseRequest: () -> Unit,
    state: WindowState = rememberWindowState(),
    visible: Boolean = true,
    title: String = "Untitled",
    appId: String? = null,
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    onKeyEvent: (KeyEvent) -> Boolean = { false },
    content: @Composable WindowScope.() -> Unit,
) {
    val currentOnCloseRequest by rememberUpdatedState(onCloseRequest)
    val currentContent by rememberUpdatedState(content)
    val window = remember {
        LinuxWindow(title, appId, state.size, { currentOnCloseRequest() }, onPreviewKeyEvent, onKeyEvent)
    }
    val windowScope = remember(window) {
        object : WindowScope {
            override val window: LinuxWindow get() = window
        }
    }
    DisposableEffect(window) {
        window.setContent { windowScope.currentContent() }
        LinuxWindows.onPlacementChanged(window) { state.placement = it }
        onDispose { window.dispose() }
    }
    SideEffect {
        window.title = title
        window.onPreviewKeyEvent = onPreviewKeyEvent
        window.onKeyEvent = onKeyEvent
        window.placement = state.placement
        window.visible = visible
        state.size = window.size
    }
}

@Composable
fun rememberWindowState(
    placement: WindowPlacement = WindowPlacement.Floating,
    size: DpSize = DpSize(800.dp, 600.dp),
): WindowState = remember { WindowState(placement, size) }

/** Windows are created by effects, so the application composition has no nodes. */
private object UnitApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

/**
 * The UI thread's loop: runs [LinuxMainDispatcher] work, reads Wayland events for every window,
 * renders windows whose content changed (paced by compositor frame callbacks), then sleeps in
 * poll() until a window has events, work is posted, a timer is due or a key repeats.
 */
private val debugLoop = platform.posix.getenv("COMPOSE_LINUX_DEBUG") != null

internal class LinuxEventLoop {
    fun wake() = cwl_wakefd_signal(LinuxMainDispatcher.wakeFd)

    fun run(isRunning: () -> Boolean, onIteration: () -> Unit) {
        while (isRunning()) {
            LinuxMainDispatcher.runPending()
            onIteration()
            val windows = LinuxWindows.windows.toList()
            for (w in windows) w.processEvents()
            LinuxMainDispatcher.runPending()
            for (w in windows) w.renderIfNeeded()
            if (!isRunning()) break

            val open = windows.filter { it.nativeHandle != null }
            var timeout = LinuxMainDispatcher.nextTimeoutMs()
            memScoped {
                val fds = allocArray<pollfd>(open.size + 1)
                fds[0].fd = LinuxMainDispatcher.wakeFd
                fds[0].events = POLLIN.toShort()
                val prepared = BooleanArray(open.size)
                open.forEachIndexed { i, w ->
                    val handle = w.nativeHandle!!
                    prepared[i] = cwl_prepare(handle) == 0
                    fds[i + 1].fd = if (prepared[i]) cwl_fd(handle) else -1
                    fds[i + 1].events = POLLIN.toShort()
                    val t = cwl_timeout(handle)
                    if (t >= 0 && (timeout < 0 || t < timeout)) timeout = t
                }
                val r = poll(fds, (open.size + 1).toULong(), timeout)
                if (debugLoop) println("[loop] poll timeout=$timeout r=$r prepared=${prepared.toList()} rev=${(0..open.size).map { fds[it].revents }}")
                if (r < 0 && errno != EINTR) error("poll failed: errno $errno")
                open.forEachIndexed { i, w ->
                    val handle = w.nativeHandle ?: return@forEachIndexed
                    if (!prepared[i]) return@forEachIndexed
                    val revents = if (r > 0) fds[i + 1].revents.toInt() else 0
                    if (cwl_process(handle, revents) < 0) {
                        // The compositor went away; treat it as a close request.
                        w.visible = false
                    }
                }
            }
        }
    }
}
