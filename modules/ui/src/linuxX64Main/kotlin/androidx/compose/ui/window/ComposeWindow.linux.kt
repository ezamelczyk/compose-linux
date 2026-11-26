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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.linuxKeyEvent
import androidx.compose.ui.input.key.linuxKeyboardModifiers
import androidx.compose.ui.input.pointer.LinuxCursor
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.DefaultArchitectureComponentsOwner
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.LinuxTextInputService
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfoImpl
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.SingleComposeSceneRenderingScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toDpSize
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.enableSavedStateHandles
import cnames.structs.cwl_window
import cwl.CWL_EV_CLOSE
import cwl.CWL_EV_CONFIGURE
import cwl.CWL_EV_FOCUS
import cwl.CWL_EV_FRAME
import cwl.CWL_EV_KEY
import cwl.CWL_EV_POINTER_AXIS
import cwl.CWL_EV_POINTER_BUTTON
import cwl.CWL_EV_POINTER_ENTER
import cwl.CWL_EV_POINTER_LEAVE
import cwl.CWL_EV_POINTER_MOTION
import cwl.CWL_STATE_FULLSCREEN
import cwl.CWL_STATE_MAXIMIZED
import cwl.cwl_buffer_height
import cwl.cwl_buffer_width
import cwl.cwl_close
import cwl.cwl_event
import cwl.cwl_gl_framebuffer
import cwl.cwl_last_error
import cwl.cwl_make_current
import cwl.cwl_next_event
import cwl.cwl_open
import cwl.cwl_scale
import cwl.cwl_set_cursor
import cwl.cwl_set_fullscreen
import cwl.cwl_set_maximized
import cwl.cwl_set_minimized
import cwl.cwl_set_title
import cwl.cwl_swap
import kotlin.time.TimeSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.FramebufferFormat
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin

/** How a window occupies the screen. */
enum class WindowPlacement {
    Floating,
    Maximized,
    Fullscreen,
}

/**
 * A native Wayland window hosting Compose content.
 *
 * Created through the [Window] composable inside [application]. All methods must be called on the
 * UI thread.
 */
class LinuxWindow
internal constructor(
    title: String,
    private val appId: String?,
    initialSize: DpSize,
    private val onCloseRequest: () -> Unit,
    internal var onPreviewKeyEvent: (KeyEvent) -> Boolean,
    internal var onKeyEvent: (KeyEvent) -> Boolean,
) {
    private var handle: CPointer<cwl_window>? = null
    private var gpu: DirectContext? = null
    private var target: BackendRenderTarget? = null
    private var surface: Surface? = null
    private var surfaceSize = IntSize.Zero
    private val event = nativeHeap.alloc<cwl_event>()
    private var disposed = false

    private var frameRequested = false // content asked for a new frame
    private var awaitingFrameCallback = false // a frame is in flight; wait for the compositor
    private var lastSize = initialSize
    private var buttons = 0
    private var pointerX = 0.0
    private var pointerY = 0.0

    private val windowInfo = WindowInfoImpl()
    private val archOwner = DefaultArchitectureComponentsOwner(enforceMainThread = false)
    private val textInputService = LinuxTextInputService()
    private val frameRecomposer = FrameRecomposer(LinuxMainDispatcher) { requestFrame() }
    private val renderingScope = SingleComposeSceneRenderingScope { requestFrame() }

    private val platformContext: PlatformContext =
        object : PlatformContext by PlatformContext.Empty() {
            override val windowInfo
                get() = this@LinuxWindow.windowInfo

            override val architectureComponentsOwner
                get() = archOwner

            override val textInputService
                get() = this@LinuxWindow.textInputService

            override fun setPointerIcon(pointerIcon: PointerIcon) {
                val shape = (pointerIcon as? LinuxCursor)?.shape ?: 1
                handle?.let { cwl_set_cursor(it, shape) }
            }
        }

    private val scene: ComposeScene =
        CanvasLayersComposeScene(
            frameRecomposer = frameRecomposer,
            platformContext = platformContext,
            invalidateLayout = renderingScope::onSceneInvalidation,
            invalidateDraw = renderingScope::onSceneInvalidation,
        )

    /** Window title shown by the compositor. */
    var title: String = title
        set(value) {
            if (field == value) return
            field = value
            handle?.let { cwl_set_title(it, value) }
        }

    /** Fullscreen / maximized state. Applied whenever the window is (re)shown. */
    var placement: WindowPlacement = WindowPlacement.Floating
        set(value) {
            if (field == value) return
            field = value
            applyPlacement()
        }

    /**
     * Wayland has no "hide" for toplevels, so an invisible window has no surface at all: the
     * Compose scene stays alive and is drawn into a fresh surface when shown again.
     */
    var visible: Boolean = false
        set(value) {
            if (field == value || disposed) return
            field = value
            if (value) show() else hide()
        }

    /** Current size in dp (logical pixels). */
    val size: DpSize
        get() = lastSize

    init {
        archOwner.enableSavedStateHandles()
        archOwner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        LinuxWindows.register(this)
    }

    internal fun setContent(content: @Composable () -> Unit) = scene.setContent(content = content)

    /** Asks the compositor to minimize the window (it may ignore the request). */
    fun minimize() {
        handle?.let { cwl_set_minimized(it) }
    }

    private fun show() {
        val w =
            cwl_open(title, appId, lastSize.width.value.toInt(), lastSize.height.value.toInt())
                ?: error("Cannot open a Wayland window: ${cwl_last_error()?.toKString()}")
        handle = w
        cwl_make_current(w)
        gpu = DirectContext.makeGL()
        applyPlacement()
        updateGeometry()
        awaitingFrameCallback = false
        requestFrame()
        LinuxWindows.loop.wake()
    }

    private fun hide() {
        releaseSurface()
        gpu?.close()
        gpu = null
        handle?.let { cwl_close(it) }
        handle = null
        if (LinuxWindows.clipboardWindow != null && windowInfo.isWindowFocused)
            LinuxWindows.clipboardWindow = null
        windowInfo.isWindowFocused = false
    }

    private fun applyPlacement() {
        val w = handle ?: return
        cwl_set_fullscreen(w, if (placement == WindowPlacement.Fullscreen) 1 else 0)
        cwl_set_maximized(w, if (placement == WindowPlacement.Maximized) 1 else 0)
    }

    private fun updateGeometry() {
        val w = handle ?: return
        val scale = cwl_scale(w).toFloat()
        val px = IntSize(cwl_buffer_width(w), cwl_buffer_height(w))
        scene.density = Density(scale)
        scene.size = px
        windowInfo.containerSize = px
        windowInfo.containerDpSize = px.toSize().toDpSize(scene.density)
        lastSize = windowInfo.containerDpSize
    }

    internal fun requestFrame() {
        if (debug) println("[cwl] requestFrame (awaiting=$awaitingFrameCallback)")
        frameRequested = true
        LinuxWindows.loop.wake()
    }

    internal val nativeHandle: CPointer<cwl_window>?
        get() = handle

    /** Drains Wayland events queued for this window. */
    internal fun processEvents() {
        val w = handle ?: return
        while (handle != null && cwl_next_event(w, event.ptr) != 0) {
            when (event.type) {
                CWL_EV_CONFIGURE.toInt() -> {
                    updateGeometry()
                    syncPlacementFromCompositor(event.flags.toInt())
                    requestFrame()
                }
                CWL_EV_FRAME.toInt() -> {
                    if (debug) println("[cwl] frame callback (requested=$frameRequested)")
                    awaitingFrameCallback = false
                }
                CWL_EV_CLOSE.toInt() -> onCloseRequest()
                CWL_EV_FOCUS.toInt() -> {
                    windowInfo.isWindowFocused = event.pressed != 0
                    if (event.pressed != 0) LinuxWindows.clipboardWindow = w
                }
                CWL_EV_KEY.toInt() -> onKey()
                CWL_EV_POINTER_ENTER.toInt() -> pointer(PointerEventType.Enter)
                CWL_EV_POINTER_LEAVE.toInt() -> pointer(PointerEventType.Exit)
                CWL_EV_POINTER_MOTION.toInt() -> pointer(PointerEventType.Move)
                CWL_EV_POINTER_BUTTON.toInt() -> onButton()
                CWL_EV_POINTER_AXIS.toInt() ->
                    pointer(
                        PointerEventType.Scroll,
                        scroll = Offset(event.dx.toFloat(), event.dy.toFloat()),
                    )
            }
        }
    }

    private fun syncPlacementFromCompositor(states: Int) {
        // Reflect compositor-driven changes (e.g. the user un-maximizing via the title bar).
        val actual =
            when {
                states and CWL_STATE_FULLSCREEN.toInt() != 0 -> WindowPlacement.Fullscreen
                states and CWL_STATE_MAXIMIZED.toInt() != 0 -> WindowPlacement.Maximized
                else -> WindowPlacement.Floating
            }
        if (actual != placement) {
            LinuxWindows.placementChanged(this, actual)
        }
    }

    private fun onKey() {
        val keyEvent =
            linuxKeyEvent(
                keycode = event.keycode.toInt(),
                pressed = event.pressed != 0,
                text = event.text.toKString(),
                mods = event.mods.toInt(),
            )
        windowInfo.keyboardModifiers = linuxKeyboardModifiers(event.mods.toInt())
        if (onPreviewKeyEvent(keyEvent)) return
        if (scene.sendKeyEvent(keyEvent)) return
        onKeyEvent(keyEvent)
    }

    private fun onButton() {
        val button =
            when (event.button.toInt()) {
                0x110 -> PointerButton.Primary
                0x111 -> PointerButton.Secondary
                0x112 -> PointerButton.Tertiary
                0x113 -> PointerButton.Back
                0x114 -> PointerButton.Forward
                else -> PointerButton(event.button.toInt() - 0x110)
            }
        val mask = 1 shl button.index
        buttons = if (event.pressed != 0) buttons or mask else buttons and mask.inv()
        pointer(
            if (event.pressed != 0) PointerEventType.Press else PointerEventType.Release,
            button = button,
        )
    }

    private fun pointer(
        type: PointerEventType,
        scroll: Offset = Offset.Zero,
        button: PointerButton? = null,
    ) {
        pointerX = event.x
        pointerY = event.y
        val scale = scene.density.density
        scene.sendPointerEvent(
            eventType = type,
            position = Offset((pointerX * scale).toFloat(), (pointerY * scale).toFloat()),
            scrollDelta = scroll,
            timeMillis = event.time_ms.toLong().takeIf { it != 0L } ?: LinuxMainDispatcher.nowMs(),
            type = PointerType.Mouse,
            buttons =
                PointerButtons(
                    isPrimaryPressed = buttons and (1 shl PointerButton.Primary.index) != 0,
                    isSecondaryPressed = buttons and (1 shl PointerButton.Secondary.index) != 0,
                    isTertiaryPressed = buttons and (1 shl PointerButton.Tertiary.index) != 0,
                    isBackPressed = buttons and (1 shl PointerButton.Back.index) != 0,
                    isForwardPressed = buttons and (1 shl PointerButton.Forward.index) != 0,
                ),
            keyboardModifiers = linuxKeyboardModifiers(event.mods.toInt()),
            button = button,
        )
    }

    /** Renders if a frame was requested and the compositor is ready for one. */
    internal fun renderIfNeeded() {
        val w = handle ?: return
        if (!frameRequested || awaitingFrameCallback) return
        frameRequested = false
        if (debug) println("[cwl] render")
        if (cwl_make_current(w) == 0) return
        val context = gpu ?: return
        val px = IntSize(cwl_buffer_width(w), cwl_buffer_height(w))
        if (px.width <= 0 || px.height <= 0) return
        if (surface == null || px != surfaceSize) {
            releaseSurface()
            val rt =
                BackendRenderTarget.makeGL(
                    px.width,
                    px.height,
                    0,
                    8,
                    cwl_gl_framebuffer(),
                    FramebufferFormat.GR_GL_RGBA8,
                )
            target = rt
            surface =
                Surface.makeFromBackendRenderTarget(
                    context,
                    rt,
                    SurfaceOrigin.BOTTOM_LEFT,
                    SurfaceColorFormat.RGBA_8888,
                    ColorSpace.sRGB,
                ) ?: error("Cannot create a Skia surface for ${px.width}x${px.height}")
            surfaceSize = px
        }
        val surface = surface!!
        surface.canvas.clear(0)
        with(renderingScope) {
            scene.render(frameRecomposer, surface.canvas.asComposeCanvas(), frameTimeNanos())
        }
        context.flush(surface)
        context.submit(false)
        awaitingFrameCallback = true
        cwl_swap(w)
    }

    private fun releaseSurface() {
        surface?.close()
        target?.close()
        surface = null
        target = null
        surfaceSize = IntSize.Zero
    }

    /** Destroys the window and its Compose content. */
    fun dispose() {
        if (disposed) return
        hide()
        disposed = true
        LinuxWindows.unregister(this)
        archOwner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        archOwner.viewModelStore.clear()
        scene.close()
        frameRecomposer.close()
        nativeHeap.free(event.rawPtr)
    }

    private companion object {
        val debug = platform.posix.getenv("COMPOSE_LINUX_DEBUG") != null
        val clockStart = TimeSource.Monotonic.markNow()

        fun frameTimeNanos(): Long = clockStart.elapsedNow().inWholeNanoseconds
    }
}

/** Tracks open windows; shared state for the event loop and the clipboard. */
internal object LinuxWindows {
    val windows = mutableListOf<LinuxWindow>()
    val loop = LinuxEventLoop()

    /** The window that last had keyboard focus; Wayland routes the clipboard through it. */
    var clipboardWindow: CPointer<cwl_window>? = null

    /** Placement changes made by the compositor, delivered to the owning [WindowState]. */
    private val placementListeners = mutableMapOf<LinuxWindow, (WindowPlacement) -> Unit>()

    fun register(window: LinuxWindow) {
        windows += window
    }

    fun unregister(window: LinuxWindow) {
        windows -= window
        placementListeners -= window
    }

    fun onPlacementChanged(window: LinuxWindow, listener: (WindowPlacement) -> Unit) {
        placementListeners[window] = listener
    }

    fun placementChanged(window: LinuxWindow, placement: WindowPlacement) {
        placementListeners[window]?.invoke(placement)
    }
}

/** Observable window placement/size, like the desktop target's WindowState. */
class WindowState(
    placement: WindowPlacement = WindowPlacement.Floating,
    size: DpSize = DpSize(800.dp, 600.dp),
) {
    var placement: WindowPlacement by mutableStateOf(placement)
    var size: DpSize by mutableStateOf(size)
}
