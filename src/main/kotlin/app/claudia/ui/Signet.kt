package app.claudia.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.awt.BasicStroke
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/**
 * CLAUDiA-Signet: geometrischer `C`-Ring mit einem einzelnen Akzentpunkt in der rechten Öffnung. Eine Geometrie für
 * Kopfzeile (Compose) und App-/Fenster-Icon (PNG) – alle Maße als Anteil der Kantenlänge.
 */
object Signet {
    /** Radius der Ring-Mittellinie. */
    const val RING_RADIUS = 0.34f
    /** Strichstärke des Rings. */
    const val STROKE = 0.15f
    /** Öffnung rechts (Grad, symmetrisch um 3 Uhr). */
    const val GAP_DEG = 84f
    /** Durchmesser des Akzentpunkts (sitzt auf der Ring-Mittellinie in der Öffnung). */
    const val DOT = 0.17f

    const val CONTENT_DESCRIPTION = "CLAUDiA-Signet"

    /** Icon-Untergrund: dunkel, abgerundet, feiner Rahmen; Ring hell, Punkt in der Bauhaus-Akzentfarbe des Dunkelmodus. */
    val ICON_BG = java.awt.Color(0x1E, 0x1F, 0x22)
    val ICON_BORDER = java.awt.Color(0x3A, 0x3B, 0x41)
    val ICON_RING = java.awt.Color(0xF2, 0xEF, 0xE8)
    val ICON_DOT = java.awt.Color(0x6E, 0x9B, 0xFF)
    /** Signet-Anteil an der Icon-Kante (Rest = Rand auf dem Untergrund). */
    const val ICON_INSET = 0.18f
    const val ICON_CORNER = 0.22f

    /** Zeichnet das Signet in das Quadrat [origin]/[side] einer DrawScope. */
    fun DrawScope.drawSignet(ink: Color, accent: Color, origin: Offset = Offset.Zero, side: Float = size.minDimension) {
        val c = Offset(origin.x + side / 2, origin.y + side / 2)
        val r = RING_RADIUS * side
        drawArc(ink, startAngle = GAP_DEG / 2, sweepAngle = 360f - GAP_DEG, useCenter = false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r), style = Stroke(width = STROKE * side, cap = StrokeCap.Butt))
        drawCircle(accent, radius = DOT * side / 2, center = Offset(c.x + r, c.y))
    }

    /** App-/Fenster-Icon als Bild (transparent außerhalb des abgerundeten Untergrunds). */
    fun icon(px: Int = 256): BufferedImage {
        val img = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val s = px.toDouble()
            val border = maxOf(1.0, s / 128)
            val arc = ICON_CORNER * s * 2
            g.color = ICON_BG
            g.fill(RoundRectangle2D.Double(0.0, 0.0, s, s, arc, arc))
            g.color = ICON_BORDER
            g.stroke = BasicStroke(border.toFloat())
            g.draw(RoundRectangle2D.Double(border / 2, border / 2, s - border, s - border, arc - border, arc - border))
            val side = s * (1 - 2 * ICON_INSET); val o = s * ICON_INSET
            val cx = o + side / 2; val cy = o + side / 2; val r = RING_RADIUS * side
            g.color = ICON_RING
            g.stroke = BasicStroke((STROKE * side).toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER)
            // Java2D: Winkel gegen den Uhrzeigersinn ab 3 Uhr – symmetrische Öffnung rechts wie in Compose
            g.draw(Arc2D.Double(cx - r, cy - r, 2 * r, 2 * r, GAP_DEG / 2.0, 360.0 - GAP_DEG, Arc2D.OPEN))
            val d = DOT * side
            g.color = ICON_DOT
            g.fill(Ellipse2D.Double(cx + r - d / 2, cy - d / 2, d, d))
        } finally { g.dispose() }
        return img
    }
}

/** Signet für die Kopfzeile: Ring in Vordergrundfarbe, Punkt in der aktiven Akzentfarbe. */
@Composable
fun SignetMark(size: Dp = 24.dp, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    Canvas(modifier.size(size).semantics { contentDescription = Signet.CONTENT_DESCRIPTION }) {
        with(Signet) { drawSignet(b.ink, b.accent) }
    }
}
