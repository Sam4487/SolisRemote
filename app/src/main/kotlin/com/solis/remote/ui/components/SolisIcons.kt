package com.solis.remote.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Small hand-drawn icon set (24×24 grid). Avoids the multi-megabyte material-icons-extended
 * dependency.
 */
object SolisIcons {
    private fun outline(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()

    private fun filled(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black), pathBuilder = block).build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, false, true, cx + r, cy)
        arcTo(r, r, 0f, false, true, cx - r, cy)
        close()
    }

    private fun PathBuilder.rect(l: Float, t: Float, r: Float, b: Float) {
        moveTo(l, t); lineTo(r, t); lineTo(r, b); lineTo(l, b); close()
    }

    private fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
        moveTo(x1, y1); lineTo(x2, y2)
    }

    val ChevronUp = outline("up") { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }
    val ChevronDown = outline("down") { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }
    val ChevronLeft = outline("left") { moveTo(15f, 6f); lineTo(9f, 12f); lineTo(15f, 18f) }
    val ChevronRight = outline("right") { moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f) }

    val Back = outline("back") { line(19f, 12f, 5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) }
    val Home = outline("home") {
        moveTo(4f, 11f); lineTo(12f, 4f); lineTo(20f, 11f)
        moveTo(6f, 9.5f); lineTo(6f, 20f); lineTo(18f, 20f); lineTo(18f, 9.5f)
        moveTo(10f, 20f); lineTo(10f, 14.5f); lineTo(14f, 14.5f); lineTo(14f, 20f)
    }
    val Menu = outline("menu") { line(4f, 7f, 20f, 7f); line(4f, 12f, 20f, 12f); line(4f, 17f, 20f, 17f) }

    val Play = filled("play") { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }
    val Pause = filled("pause") { rect(6.5f, 5f, 10.5f, 19f); rect(13.5f, 5f, 17.5f, 19f) }
    val PlayPause = filled("playpause") {
        moveTo(2.5f, 6f); lineTo(11.5f, 12f); lineTo(2.5f, 18f); close()
        rect(14f, 6f, 16.8f, 18f); rect(19.2f, 6f, 22f, 18f)
    }
    val Stop = filled("stop") { rect(6f, 6f, 18f, 18f) }
    val Rewind = filled("rewind") {
        moveTo(11.5f, 6f); lineTo(3f, 12f); lineTo(11.5f, 18f); close()
        moveTo(20.5f, 6f); lineTo(12f, 12f); lineTo(20.5f, 18f); close()
    }
    val FastForward = filled("ff") {
        moveTo(3.5f, 6f); lineTo(12f, 12f); lineTo(3.5f, 18f); close()
        moveTo(12.5f, 6f); lineTo(21f, 12f); lineTo(12.5f, 18f); close()
    }
    val Previous = filled("prev") { rect(5f, 6f, 7.5f, 18f); moveTo(19f, 6f); lineTo(9f, 12f); lineTo(19f, 18f); close() }
    val Next = filled("next") { rect(16.5f, 6f, 19f, 18f); moveTo(5f, 6f); lineTo(15f, 12f); lineTo(5f, 18f); close() }

    private fun PathBuilder.speaker() {
        moveTo(4f, 9.5f); lineTo(7.5f, 9.5f); lineTo(12f, 5.5f); lineTo(12f, 18.5f); lineTo(7.5f, 14.5f); lineTo(4f, 14.5f); close()
    }
    val VolumeUp = outline("volup") {
        speaker()
        moveTo(15.5f, 9f); quadTo(17.5f, 12f, 15.5f, 15f)
        moveTo(18f, 6.5f); quadTo(22f, 12f, 18f, 17.5f)
    }
    val VolumeDown = outline("voldown") { speaker(); moveTo(15.5f, 9f); quadTo(17.5f, 12f, 15.5f, 15f) }
    val Mute = outline("mute") { speaker(); line(15.5f, 9.5f, 20.5f, 14.5f); line(20.5f, 9.5f, 15.5f, 14.5f) }
    val Plus = outline("plus") { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
    val Minus = outline("minus") { line(5f, 12f, 19f, 12f) }

    val Power = outline("power") {
        line(12f, 3.5f, 12f, 11.5f)
        moveTo(7f, 6.5f)
        arcTo(7.5f, 7.5f, 0f, true, false, 17f, 6.5f)
    }
    val Keyboard = outline("keyboard") {
        moveTo(4f, 6f); lineTo(20f, 6f); quadTo(22f, 6f, 22f, 8f); lineTo(22f, 16f); quadTo(22f, 18f, 20f, 18f)
        lineTo(4f, 18f); quadTo(2f, 18f, 2f, 16f); lineTo(2f, 8f); quadTo(2f, 6f, 4f, 6f); close()
        line(6.5f, 10f, 6.6f, 10f); line(10f, 10f, 10.1f, 10f); line(13.9f, 10f, 14f, 10f); line(17.4f, 10f, 17.5f, 10f)
        line(8f, 14.2f, 16f, 14.2f)
    }
    val Touchpad = outline("touchpad") {
        moveTo(7f, 3f); lineTo(17f, 3f); quadTo(19f, 3f, 19f, 5f); lineTo(19f, 19f); quadTo(19f, 21f, 17f, 21f)
        lineTo(7f, 21f); quadTo(5f, 21f, 5f, 19f); lineTo(5f, 5f); quadTo(5f, 3f, 7f, 3f); close()
        circle(12f, 11f, 2.5f)
        line(9f, 17.5f, 15f, 17.5f)
    }
    val Apps = filled("apps") {
        for (x in listOf(4f, 10f, 16f)) for (y in listOf(4f, 10f, 16f)) {
            moveTo(x + 1f, y); lineTo(x + 3f, y); quadTo(x + 4f, y, x + 4f, y + 1f); lineTo(x + 4f, y + 3f)
            quadTo(x + 4f, y + 4f, x + 3f, y + 4f); lineTo(x + 1f, y + 4f); quadTo(x, y + 4f, x, y + 3f)
            lineTo(x, y + 1f); quadTo(x, y, x + 1f, y); close()
        }
    }
    val Tv = outline("tv") {
        moveTo(4f, 5f); lineTo(20f, 5f); quadTo(21.5f, 5f, 21.5f, 6.5f); lineTo(21.5f, 15f); quadTo(21.5f, 16.5f, 20f, 16.5f)
        lineTo(4f, 16.5f); quadTo(2.5f, 16.5f, 2.5f, 15f); lineTo(2.5f, 6.5f); quadTo(2.5f, 5f, 4f, 5f); close()
        line(8f, 20f, 16f, 20f); line(12f, 16.5f, 12f, 20f)
    }
    val Tune = outline("tune") {
        line(4f, 6f, 11f, 6f); line(15f, 6f, 20f, 6f); line(13f, 4f, 13f, 8f)
        line(4f, 12f, 7f, 12f); line(11f, 12f, 20f, 12f); line(9f, 10f, 9f, 14f)
        line(4f, 18f, 13f, 18f); line(17f, 18f, 20f, 18f); line(15f, 16f, 15f, 20f)
    }
    val Mic = outline("mic") {
        moveTo(9f, 6f); arcTo(3f, 3f, 0f, false, true, 15f, 6f); lineTo(15f, 12f)
        arcTo(3f, 3f, 0f, false, true, 9f, 12f); close()
        moveTo(5.5f, 11.5f); arcTo(6.5f, 6.5f, 0f, false, false, 18.5f, 11.5f)
        line(12f, 18f, 12f, 21f)
    }
    val Refresh = outline("refresh") {
        moveTo(20f, 12f); arcTo(8f, 8f, 0f, true, true, 17.5f, 6.2f)
        moveTo(20f, 3.5f); lineTo(20f, 8.5f); lineTo(15f, 8.5f)
    }
    val Search = outline("search") { circle(10.5f, 10.5f, 6.5f); line(15.5f, 15.5f, 20.5f, 20.5f) }
    val Input = outline("input") {
        moveTo(10f, 7f); lineTo(15f, 12f); lineTo(10f, 17f); line(15f, 12f, 3f, 12f)
        moveTo(13f, 4f); lineTo(19f, 4f); quadTo(21f, 4f, 21f, 6f); lineTo(21f, 18f); quadTo(21f, 20f, 19f, 20f); lineTo(13f, 20f)
    }
    val Settings = outline("settings") {
        circle(12f, 12f, 3f)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val c = kotlin.math.cos(a).toFloat()
            val s = kotlin.math.sin(a).toFloat()
            line(12f + 6f * c, 12f + 6f * s, 12f + 8.5f * c, 12f + 8.5f * s)
        }
        circle(12f, 12f, 6f)
    }
    val Info = outline("info") { circle(12f, 12f, 9f); line(12f, 11f, 12f, 16.5f); line(12f, 7.6f, 12f, 7.7f) }
    val Edit = outline("edit") { moveTo(4f, 20f); lineTo(8f, 20f); lineTo(19f, 9f); lineTo(15f, 5f); lineTo(4f, 16f); close() }
    val Delete = outline("delete") {
        line(4.5f, 7f, 19.5f, 7f); moveTo(9.5f, 7f); lineTo(9.5f, 4.5f); lineTo(14.5f, 4.5f); lineTo(14.5f, 7f)
        moveTo(6.5f, 7f); lineTo(7.5f, 20f); lineTo(16.5f, 20f); lineTo(17.5f, 7f)
    }
    val Close = outline("close") { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
    val Check = outline("check") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
    val Wifi = outline("wifi") {
        moveTo(2.5f, 9f); quadTo(12f, 1f, 21.5f, 9f)
        moveTo(5.5f, 12.5f); quadTo(12f, 7f, 18.5f, 12.5f)
        moveTo(8.5f, 16f); quadTo(12f, 13f, 15.5f, 16f)
        line(12f, 19.5f, 12f, 19.6f)
    }
    val Backspace = outline("backspace") {
        moveTo(8f, 5f); lineTo(20f, 5f); quadTo(21.5f, 5f, 21.5f, 6.5f); lineTo(21.5f, 17.5f); quadTo(21.5f, 19f, 20f, 19f)
        lineTo(8f, 19f); lineTo(2f, 12f); close()
        line(11f, 9f, 17f, 15f); line(17f, 9f, 11f, 15f)
    }
    val Enter = outline("enter") { moveTo(19f, 5f); lineTo(19f, 13f); lineTo(5f, 13f); moveTo(9f, 9f); lineTo(5f, 13f); lineTo(9f, 17f) }
    val Captions = outline("cc") {
        moveTo(4f, 5f); lineTo(20f, 5f); quadTo(22f, 5f, 22f, 7f); lineTo(22f, 17f); quadTo(22f, 19f, 20f, 19f)
        lineTo(4f, 19f); quadTo(2f, 19f, 2f, 17f); lineTo(2f, 7f); quadTo(2f, 5f, 4f, 5f); close()
        line(6f, 12f, 10f, 12f); line(12f, 12f, 18f, 12f); line(6f, 15.5f, 14f, 15.5f)
    }
    val Guide = outline("guide") {
        moveTo(3f, 5f); lineTo(21f, 5f); lineTo(21f, 19f); lineTo(3f, 19f); close()
        line(3f, 9.5f, 21f, 9.5f); line(9f, 9.5f, 9f, 19f); line(9f, 14.2f, 21f, 14.2f)
    }
    val Link = outline("link") {
        moveTo(10f, 14f); lineTo(14f, 10f)
        moveTo(8.5f, 11.5f); lineTo(6.5f, 13.5f); arcTo(3.2f, 3.2f, 0f, false, false, 11f, 18f); lineTo(13f, 16f)
        moveTo(15.5f, 12.5f); lineTo(17.5f, 10.5f); arcTo(3.2f, 3.2f, 0f, false, false, 13f, 6f); lineTo(11f, 8f)
    }
}
