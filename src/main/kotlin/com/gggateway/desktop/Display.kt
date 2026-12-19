package com.gggateway.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.*
import com.gggateway.app.bridgeColors
import java.awt.Dimension
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.Serializable

internal val APP_VERSION = "v" + (System.getProperty("gg.version") ?: "0.1.8")
internal val LocalForeground = compositionLocalOf { true }
internal val LocalCompact = compositionLocalOf { false }
internal val LocalDisplay = compositionLocalOf<DisplayScale> { error("Missing desktop scale") }
internal val LocalAppliedZoom = compositionLocalOf { 100 }
internal val zoomSteps = listOf(80, 90, 100, 110, 125, 150, 175, 200)

@Composable
internal fun <T> StateFlow<T>.collectVisible(): State<T> {
    val active = LocalForeground.current
    return produceState(value, this, active) {
        if (active) this@collectVisible.collect { value = it }
    }
}

// AWT dimensions are logical pixels. Windows already applies each monitor's OS scale.
@Serializable
internal data class DisplayOptions(
    val width: Int = 0,
    val height: Int = 0,
    val maximized: Boolean = false,
    val zoom: Int = 0,
) {
    fun within(area: Dimension): DisplayOptions {
        val maxWidth = (area.width - 24).coerceAtLeast(1)
        val maxHeight = (area.height - 24).coerceAtLeast(1)

        return copy(
            width = (width.takeIf { it > 0 } ?: 1120).coerceIn(minOf(760, maxWidth), maxWidth),
            height = (height.takeIf { it > 0 } ?: 806).coerceIn(minOf(510, maxHeight), maxHeight),
            zoom = zoom.takeIf { it in zoomSteps } ?: 0,
        )
    }

    companion object {
        fun load(file: File) =
            runCatching { codec.decodeFromString<DisplayOptions>(file.readText()) }
                .getOrDefault(DisplayOptions())
    }
}

// The per-monitor platform density already includes the user's Windows scale.
internal fun appliedZoom(requested: Int, width: Float, height: Float): Int {
    // Keep navigation, filters and the two panes usable even on a small laptop display.
    val limit = minOf(width / 720f, height / 405f) * 100f
    return minOf(requested, limit.toInt().coerceAtLeast(50))
}

@Stable
internal class DisplayScale(initial: Int, val automatic: Int = 100) {
    var selected by mutableIntStateOf(initial)
    val requested
        get() = selected.takeIf { it != 0 } ?: automatic

    var actual by mutableIntStateOf(requested)

    fun shortcut(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed || e.isAltPressed) return false
        selected =
            when (e.key) {
                Key.Plus,
                Key.Equals,
                Key.NumPadAdd -> zoomSteps.firstOrNull { it > requested } ?: 200
                Key.Minus,
                Key.NumPadSubtract -> zoomSteps.lastOrNull { it < requested } ?: 80
                Key.Zero,
                Key.NumPad0 -> 0
                else -> return false
            }
        return true
    }
}

private val desktopType by lazy {
    val base = Typography()
    val fonts = File(System.getenv("WINDIR") ?: "C:/Windows", "Fonts")
    val regular = fonts.resolve("msyh.ttc")
    val bold = fonts.resolve("msyhbd.ttc")
    val ui =
        if (regular.canRead() && bold.canRead())
            FontFamily(Font(regular, FontWeight.Normal), Font(bold, FontWeight.Bold))
        else FontFamily.SansSerif
    base.copy(
        bodyLarge = base.bodyLarge.copy(fontFamily = ui, letterSpacing = 0.sp),
        bodyMedium = base.bodyMedium.copy(fontFamily = ui, letterSpacing = 0.sp),
        bodySmall =
            base.bodySmall.copy(
                fontFamily = ui,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                letterSpacing = 0.sp,
            ),
        labelLarge = base.labelLarge.copy(fontFamily = ui, letterSpacing = 0.sp),
        labelMedium =
            base.labelMedium.copy(
                fontFamily = ui,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                letterSpacing = 0.sp,
            ),
        labelSmall = base.labelSmall.copy(fontFamily = ui, letterSpacing = 0.sp),
    )
}

// Clear the outside once after all surfaces have been painted, preserving edge alpha.
internal fun Modifier.windowCorners(rounded: Boolean): Modifier =
    if (!rounded) this
    else drawWithCache {
        val bounds = Rect(Offset.Zero, size)
        val outside = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(bounds)
            addRoundRect(RoundRect(bounds, CornerRadius(12.dp.toPx())))
        }
        onDrawWithContent {
            drawContent()
            drawPath(outside, Color.Transparent, blendMode = BlendMode.Clear)
        }
    }

@Composable
internal fun DesktopScreen(
    scale: DisplayScale,
    dark: Boolean,
    foreground: Boolean,
    rounded: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = remember(dark) { bridgeColors(dark) }
    BoxWithConstraints(Modifier.fillMaxSize().windowCorners(rounded)) {
        val platform = LocalDensity.current
        val zoom = appliedZoom(scale.requested, maxWidth.value, maxHeight.value)
        val density =
            remember(platform, zoom) { Density(platform.density * zoom / 100f, platform.fontScale) }
        SideEffect { scale.actual = zoom }
        CompositionLocalProvider(
            LocalDensity provides density,
            LocalDisplay provides scale,
            LocalAppliedZoom provides zoom,
            LocalCompact provides
                (maxWidth.value * 100 / zoom < 960f || maxHeight.value * 100 / zoom < 660f),
            LocalForeground provides foreground,
        ) {
            MaterialTheme(colorScheme = palette, typography = desktopType) {
                CompositionLocalProvider(
                    androidx.compose.foundation.LocalIndication provides
                        remember(dark) { DesktopFeedback(palette.onSurface) }
                ) {
                    content()
                }
                ZoomHint(scale, Modifier.align(Alignment.BottomCenter).padding(24.dp))
            }
        }
    }
}

@Composable
private fun ZoomHint(scale: DisplayScale, modifier: Modifier) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(scale) {
        snapshotFlow { scale.selected }
            .drop(1)
            .collectLatest {
                show = true
                delay(1400)
                show = false
            }
    }
    if (show && LocalForeground.current) {
        val percent = LocalAppliedZoom.current
        val text =
            when {
                percent < scale.requested -> "当前 $percent% · 放大窗口可显示 ${scale.requested}%"
                scale.selected == 0 -> "跟随 Windows · $percent%"
                else -> "界面缩放 · $percent%"
            }
        Surface(
            modifier,
            shape = MaterialTheme.shapes.large,
            color = colors.inverseSurface,
            shadowElevation = 4.dp,
        ) {
            Text(
                text,
                Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                color = colors.inverseOnSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
