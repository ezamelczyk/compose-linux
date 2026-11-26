package hello

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*

fun main() = application {
    val state = rememberWindowState(size = androidx.compose.ui.unit.DpSize(1000.dp, 640.dp))
    var clicks by remember { mutableStateOf(0) }
    var lastKey by remember { mutableStateOf("–") }
    Window(
        onCloseRequest = ::exitApplication,
        state = state,
        title = "Compose on native Wayland",
        appId = "dev.haze.hello",
        onPreviewKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown) {
                lastKey = "${e.key} '${e.utf16CodePoint.takeIf { it > 0 }?.toChar() ?: ""}'"
                if (e.key == Key.F11) {
                    state.placement = if (state.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen
                    return@Window true
                }
            }
            false
        },
    ) {
        val spin = rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)))
        val info = LocalWindowInfo.current
        Column(Modifier.fillMaxSize().background(Color(0xFF0B0E14)).padding(32.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.size(56.dp).rotate(spin.value).background(Color(0xFF6CC4FF), RoundedCornerShape(12.dp)))
                BasicText("Compose Multiplatform · linuxX64 · Wayland", style = TextStyle(Color.White, 30.sp, FontWeight.Bold))
            }
            BasicText(
                "Window ${info.containerSize.width}×${info.containerSize.height}px · focused=${info.isWindowFocused} · last key: $lastKey · F11 = fullscreen",
                style = TextStyle(Color(0xFFB0BAC8), 16.sp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FocusButton("Clicked $clicks times") { clicks++ }
                FocusButton("Reset") { clicks = 0 }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(List(30) { it }) { i, _ ->
                    val hue = (i * 37f) % 360f
                    Box(
                        Modifier.size(160.dp, 220.dp).background(Color.hsv(hue, 0.55f, 0.85f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        BasicText("Card #$i", Modifier.padding(12.dp), style = TextStyle(Color.Black, 18.sp, FontWeight.SemiBold))
                    }
                }
            }
            BasicText("Ünïcödé ✓ — zażółć gęślą jaźń — 日本語", style = TextStyle(Color.White, 20.sp))
        }
    }
}

@Composable
private fun FocusButton(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused || hovered) Color(0xFF6CC4FF) else Color(0xFF1C2330), RoundedCornerShape(8.dp))
            .hoverable(hover)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        BasicText(label, style = TextStyle(if (focused || hovered) Color.Black else Color.White, 18.sp))
    }
}
