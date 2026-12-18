package com.gggateway.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.*

// Compare pointer feedback using a synthetic scene clock, independent of OS cursor position.
object PointerProbe {
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @JvmStatic
    fun main(args: Array<String>) {
        val scroll = ScrollState(0)
        val scale = DisplayScale(0, 100)
        val scene =
            ImageComposeScene(1120, 760, density = Density(1.25f)) {
                DesktopScreen(scale, false, true) {
                    Column(Modifier.fillMaxSize().background(Color.White).verticalScroll(scroll)) {
                        Box(Modifier.size(120.dp).clickable {})
                        Spacer(Modifier.height(3000.dp))
                    }
                }
            }
        try {
            fun sample(ms: Int) =
                scene.render(ms * 1000000L).use { img ->
                    checkNotNull(img.encodeToData()).use { it.bytes.contentHashCode() }
                }
            val origin = sample(0)
            sample(10)
            val pos = Offset(50f, 50f)
            scene.sendPointerEvent(PointerEventType.Move, position = pos)
            val frames = (1..50).map { sample(10 + it * 4) }
            check(frames.last() != origin)
            println(
                "hover: first stable sample at " +
                    ((frames.indexOfLast { it != frames.last() } + 2) * 4) +
                    "ms, distinct images=" +
                    frames.distinct().size
            )
            scene.sendPointerEvent(
                PointerEventType.Scroll,
                position = pos,
                scrollDelta = Offset(0f, 3f),
            )
            val offsets =
                (1..50).map {
                    scene.render((210 + it * 4) * 1000000L).close()
                    scroll.value
                }
            check(offsets.last() > 0)
            println(
                "wheel: first stable sample at " +
                    ((offsets.indexOfLast { it != offsets.last() } + 2) * 4) +
                    "ms, offsets=" +
                    offsets.distinct()
            )
        } finally {
            scene.close()
        }
    }
}
