package hello

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

private val Background = Color(0xFF0B0E14)
private val Accent = Color(0xFF6CC4FF)
private val Muted = Color(0xFFB0BAC8)
private val ButtonIdle = Color(0xFF1C2330)

fun main() = application {
    val state = rememberWindowState(size = DpSize(1000.dp, 640.dp))
    var lastKey by remember { mutableStateOf("–") }
    Window(
        onCloseRequest = ::exitApplication,
        state = state,
        title = "Compose on native Wayland",
        appId = "dev.haze.hello",
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown) lastKey = describe(event)
            handleShortcut(event, state)
        },
    ) {
        HelloScreen(lastKey)
    }
}

private fun describe(event: KeyEvent): String {
    val char = event.utf16CodePoint.takeIf { it > 0 }?.toChar()?.toString().orEmpty()
    return "${event.key} '$char'"
}

/** F11 toggles fullscreen. */
private fun handleShortcut(event: KeyEvent, state: WindowState): Boolean {
    if (event.type != KeyEventType.KeyDown || event.key != Key.F11) return false
    state.placement =
        if (state.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating
        else WindowPlacement.Fullscreen
    return true
}

@Composable
private fun HelloScreen(lastKey: String) {
    var clicks by remember { mutableIntStateOf(0) }
    val info = LocalWindowInfo.current
    Column(
        Modifier.fillMaxSize().background(Background).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Header()
        BasicText(
            "Window ${info.containerSize.width}×${info.containerSize.height}px · " +
                "focused=${info.isWindowFocused} · last key: $lastKey · F11 = fullscreen",
            style = TextStyle(Muted, 16.sp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FocusButton("Clicked $clicks times") { clicks++ }
            FocusButton("Reset") { clicks = 0 }
        }
        Cards()
        BasicText("Ünïcödé ✓ — zażółć gęślą jaźń — 日本語", style = TextStyle(Color.White, 20.sp))
    }
}

@Composable
private fun Header() {
    val spin =
        rememberInfiniteTransition()
            .animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(Modifier.size(56.dp).rotate(spin.value).background(Accent, RoundedCornerShape(12.dp)))
        BasicText(
            "Compose Multiplatform · linuxX64 · Wayland",
            style = TextStyle(Color.White, 30.sp, FontWeight.Bold),
        )
    }
}

@Composable
private fun Cards() {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(List(30) { it }) { i ->
            Box(
                Modifier.size(160.dp, 220.dp)
                    .background(
                        Color.hsv((i * 37f) % 360f, 0.55f, 0.85f),
                        RoundedCornerShape(10.dp),
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                BasicText(
                    "Card #$i",
                    Modifier.padding(12.dp),
                    style = TextStyle(Color.Black, 18.sp, FontWeight.SemiBold),
                )
            }
        }
    }
}

@Composable
private fun FocusButton(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val highlighted = focused || hovered
    Box(
        Modifier.onFocusChanged { focused = it.isFocused }
            .background(if (highlighted) Accent else ButtonIdle, RoundedCornerShape(8.dp))
            .hoverable(hover)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        BasicText(label, style = TextStyle(if (highlighted) Color.Black else Color.White, 18.sp))
    }
}
