package com.gggateway.desktop

import java.awt.*
import java.beans.PropertyChangeListener

internal fun workBounds(bounds: Rectangle, insets: Insets) =
    Rectangle(
        bounds.x + insets.left,
        bounds.y + insets.top,
        (bounds.width - insets.left - insets.right).coerceAtLeast(1),
        (bounds.height - insets.top - insets.bottom).coerceAtLeast(1),
    )

// Both GraphicsConfiguration and screen insets use logical pixels.
internal fun installWorkArea(window: Frame): () -> Unit {
    fun update() {
        val gc = window.graphicsConfiguration ?: return
        val work = workBounds(gc.bounds, window.toolkit.getScreenInsets(gc))
        if (window.maximizedBounds != work) window.maximizedBounds = work
        val size = Dimension(minOf(760, work.width), minOf(510, work.height))
        if (window.minimumSize != size) window.minimumSize = size
    }
    val monitor = PropertyChangeListener { update() }
    window.addPropertyChangeListener("graphicsConfiguration", monitor)
    update()
    return { window.removePropertyChangeListener("graphicsConfiguration", monitor) }
}
