package tuner.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import tuner.Instrument
import tuner.PianoType
import kotlin.math.PI
import kotlin.math.sin

/** An instrument's own colour, and the dark tone of it its card is made of. */
internal class Look(val bright: Color, val card: Color)
internal val PianoLook = Look(Color(0xFFD9B26A), Color(0xFF23283A))
internal val Instrument.look get() = when (this) {
    Instrument.GUITAR -> Look(Color(0xFFE3A857), Color(0xFF3A2B19))
    Instrument.VIOLIN -> Look(Color(0xFFD9764A), Color(0xFF3B211A))
    Instrument.UKULELE -> Look(Color(0xFF63C2B4), Color(0xFF17343A))
}

private fun shape(d: String) = PathParser().parsePathString(d).toPath()
private val Ivory = Color(0xFFF2EDE4); private val Ink = Color(0xFF14171C); private val Wood = Color(0xFF6B4128); private val Ebony = Color(0xFF241A17)

// All drawn upright, 100 wide and 260 high, neck up.
private val GuitarBody = shape("M50,122 C60,120 66,115 75,117 C90,120 93,135 89,147 C86,156 83,159 85,167 C88,177 99,185 99,207 C99,234 76,248 50,248 C24,248 1,234 1,207 C1,185 12,177 15,167 C17,159 14,156 11,147 C7,135 10,120 25,117 C34,115 40,120 50,122 Z")
private val GuitarHead = shape("M44,34 L41,8 Q50,2 59,8 L56,34 Z")
private val UkuleleBody = shape("M50,138 C60,137 65,132 73,134 C86,137 89,149 86,159 C84,166 82,169 84,176 C87,185 95,192 95,210 C95,234 74,246 50,246 C26,246 5,234 5,210 C5,192 13,185 16,176 C18,169 16,166 14,159 C11,149 14,137 27,134 C35,132 40,137 50,138 Z")
private val UkuleleHead = shape("M44,62 L40,36 Q50,30 60,36 L56,62 Z")
private val ViolinBody = shape("M50,114 C62,113 80,117 81,134 C81.6,143 79,149 76,154 L80,158 C70,161 66,167 66,174 C66,182 71,188 83,191 L80,196 C86,201 89,208 89,217 C89,239 69,248 50,248 C31,248 11,239 11,217 C11,208 14,201 20,196 L17,191 C29,188 34,182 34,174 C34,167 30,161 20,158 L24,154 C21,149 18.4,143 19,134 C20,117 38,113 50,114 Z")
private val SoundHole = shape("M63,163 C57,166 64,184 57,188"); private val SoundHoleLeft = shape("M37,163 C43,166 36,184 43,188")
private val Scroll = shape("M46,40 L47,22 C44,20 42,16 43,12 C44,6 50,4 54,7 C58,10 57,16 53,18 L54,40 Z")
/** A grand from above, the player below: 150 wide, 200 high. */
private val GrandLid = shape("M4,196 L4,26 C4,10 14,3 30,3 C58,3 64,22 68,52 C74,96 146,92 146,146 L146,196 Z")
private val GrandInside = shape("M14,158 L14,30 C14,18 21,13 32,13 C52,13 55,30 59,56 C66,104 136,104 136,148 L136,158 Z")

private fun DrawScope.strings(count: Int, from: Offset, to: Offset, apart: Float, wider: Float, colour: Color) {
    for (n in 0 until count) { val k = n - (count - 1) / 2f; drawLine(colour, Offset(from.x + k * apart, from.y), Offset(to.x + k * wider, to.y), 0.7f) }
}
private fun DrawScope.pegs(x: Float, ys: List<Float>, colour: Color) { for (y in ys) for (s in listOf(-1, 1)) { drawLine(colour, Offset(50f + s * (x - 5), y), Offset(50f + s * x, y), 2f); drawCircle(colour, 3f, Offset(50f + s * (x + 2), y)) } }

private fun DrawScope.plucked(body: Path, head: Path, look: Look, count: Int, nut: Float, hole: Offset, bridge: Float, top: Float) {
    drawPath(body, look.bright); drawPath(body, Ink.copy(alpha = 0.16f), style = Stroke(5f)); drawPath(head, Wood)
    drawRect(Ebony, Offset(44.5f, nut), Size(11f, hole.y - 14 - nut))
    // frets grow closer towards the body
    var y = nut; var gap = (hole.y - nut) * 0.1f; while (y + gap < hole.y - 16) { y += gap; gap *= 0.93f; drawLine(Ivory.copy(alpha = 0.45f), Offset(44.5f, y), Offset(55.5f, y), 0.7f) }
    drawCircle(Ink.copy(alpha = 0.35f), 17f, hole, style = Stroke(1.6f)); drawCircle(Ebony, 13f, hole)
    drawRoundRect(Wood, Offset(32f, bridge), Size(36f, 6.5f), CornerRadius(2f)); drawRect(Ivory, Offset(44f, nut - 1.5f), Size(12f, 2.4f))
    strings(count, Offset(50f, nut), Offset(50f, bridge + 3), 8.4f / (count - 1), 11f / (count - 1), Ivory)
    pegs(13f, if (count == 6) listOf(top + 5, top + 13, top + 21) else listOf(top + 7, top + 17), Ivory)
}
private fun DrawScope.violin(look: Look) {
    drawPath(ViolinBody, look.bright); drawPath(ViolinBody, Ink.copy(alpha = 0.18f), style = Stroke(5f))
    drawPath(Scroll, Wood); pegs(10f, listOf(24f, 33f), Ebony)
    drawPath(shape("M46.4,40 L53.6,40 L57.5,160 L42.5,160 Z"), Ebony)
    for (h in listOf(SoundHole, SoundHoleLeft)) drawPath(h, Ebony, style = Stroke(2.2f, cap = StrokeCap.Round))
    drawPath(shape("M44,202 L56,202 L53.5,238 L46.5,238 Z"), Ebony)
    strings(4, Offset(50f, 40f), Offset(50f, 203f), 1.8f, 3.4f, Ivory); drawRoundRect(Ivory, Offset(41f, 176f), Size(18f, 2.6f), CornerRadius(1f))
}
internal fun DrawScope.grand() {
    drawPath(GrandLid, Color(0xFF0D0F14)); drawPath(GrandLid, PianoLook.bright.copy(alpha = 0.55f), style = Stroke(1.6f))
    drawPath(GrandInside, PianoLook.bright)
    clipPath(GrandInside) {
        for (n in 0..15) { val x = 18f + n * 7.6f; drawLine(Ivory.copy(alpha = 0.8f), Offset(x, 150f), Offset(x - n * 0.5f, 0f), if (n < 5) 1.2f else 0.7f) }
        drawLine(Color(0xFF8A6A35), Offset(14f, 60f), Offset(62f, 104f), 4f); drawRect(Color(0xFF8A6A35), Offset(0f, 146f), Size(150f, 12f))
    }
    keys(Offset(12f, 166f), Size(126f, 28f), 14)
}
private fun DrawScope.keys(at: Offset, size: Size, count: Int) {
    val w = size.width / count; drawRoundRect(Ivory, at, size, CornerRadius(1.5f))
    for (n in 1 until count) drawLine(Ink.copy(alpha = 0.6f), Offset(at.x + n * w, at.y), Offset(at.x + n * w, at.y + size.height), w * 0.08f)
    for (n in 1 until count) if (n % 7 != 3 && n % 7 != 0) drawRect(Ink, Offset(at.x + n * w - w * 0.3f, at.y), Size(w * 0.6f, size.height * 0.6f))
}
/** An upright from the front, 150 wide and 130 high. */
private fun DrawScope.upright() {
    val edge = PianoLook.bright.copy(alpha = 0.55f); val lacquer = Color(0xFF0D0F14)
    drawRoundRect(lacquer, Offset(8f, 4f), Size(134f, 122f), CornerRadius(4f)); drawRoundRect(edge, Offset(8f, 4f), Size(134f, 122f), CornerRadius(4f), Stroke(2f))
    drawRoundRect(PianoLook.bright, Offset(48f, 18f), Size(54f, 26f), CornerRadius(2f)); for (n in 0..3) drawLine(Color(0xFF8A6A35), Offset(54f, 24f + n * 5), Offset(96f, 24f + n * 5), 1f)
    drawRect(edge, Offset(2f, 74f), Size(146f, 5f)); keys(Offset(12f, 56f), Size(126f, 20f), 14)
    for (n in -1..1) drawRoundRect(PianoLook.bright, Offset(72f + n * 10, 116f), Size(5f, 10f), CornerRadius(1.5f))
}

/** [height] of the drawing's own units, its [middle] at [at], turned by [degrees]. */
private fun DrawScope.placed(at: Offset, middle: Offset, scale: Float, degrees: Float, draw: DrawScope.() -> Unit) = withTransform({
    translate(at.x - middle.x, at.y - middle.y); rotate(degrees, middle); scale(scale, scale, middle)
}) { draw() }

internal fun DrawScope.instrument(i: Instrument) = when (i) {
    Instrument.GUITAR -> plucked(GuitarBody, GuitarHead, i.look, 6, 34f, Offset(50f, 163f), 208f, 6f)
    Instrument.UKULELE -> plucked(UkuleleBody, UkuleleHead, i.look, 4, 62f, Offset(50f, 172f), 210f, 34f)
    Instrument.VIOLIN -> violin(i.look)
}

/** Lying across the right of a card, its neck running off the edge. */
@Composable
fun CardPicture(i: Instrument?, modifier: Modifier) = Canvas(modifier) {
    val u = size.height / 100
    clipRect {
        if (i == null) placed(Offset(size.width - 78 * u, size.height * 0.60f), Offset(75f, 100f), 0.78f * u, -14f) { grand() }
        else placed(Offset(size.width - 118 * u, size.height * 0.56f), Offset(50f, 190f), (if (i == Instrument.UKULELE) 0.74f else 0.98f) * u, 68f) { instrument(i) }
    }
}
private inline fun DrawScope.clipRect(crossinline draw: DrawScope.() -> Unit) = clipPath(Path().apply { addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }) { draw() }

@Composable
fun PianoPicture(type: PianoType, modifier: Modifier) = Canvas(modifier) {
    val high = if (type == PianoType.GRAND) 200f else 130f; val s = minOf(size.width / 150, size.height / high)
    placed(center, Offset(75f, high / 2), s, 0f) { if (type == PianoType.GRAND) grand() else upright() }
}

/** The strings of the instrument, over their buttons. The one that sounds swings, and dies away with it. Above each a mark: it can be played, or stopped when [playing]. */
@Composable
fun LiveStrings(i: Instrument, sounding: Int?, playing: Int?, colour: Color, modifier: Modifier) {
    var last by remember { mutableStateOf(sounding) }; if (sounding != null) last = sounding
    val swing by animateFloatAsState(if (sounding != null) 1f else 0f, tween(if (sounding != null) 90 else 700), label = "swing")
    var at by remember { mutableLongStateOf(0L) }
    val moving = swing > 0f
    LaunchedEffect(moving) { while (moving) withInfiniteAnimationFrameMillis { at = it } }
    val quiet = lerp(i.look.bright, MaterialTheme.colorScheme.background, 0.45f)
    Canvas(modifier) {
        // out of nothing at the top; whatever is behind stays as it is
        fun fading(c: Color) = Brush.verticalGradient(listOf(c.copy(alpha = 0f), c), endY = size.height * 0.5f)
        val gap = 6.dp.toPx(); val wide = (size.width + gap) / i.strings.size
        i.strings.forEachIndexed { n, m ->
            val x = wide * n + (wide - gap) / 2; val thick = (3.4f - (m - 40) * 0.075f).coerceIn(1.2f, 3.4f).dp.toPx(); val mine = m == last && swing > 0f
            if (!mine) drawLine(fading(quiet), Offset(x, 0f), Offset(x, size.height), thick)
            else {
                val reach = swing * 9.dp.toPx() * 2 // a curve goes half as far as its handle
                fun bow(by: Float) = Path().apply { moveTo(x, 0f); quadraticTo(x + by, size.height / 2, x, size.height) }
                drawPath(Path().apply { addPath(bow(reach)); quadraticTo(x - reach, size.height / 2, x, 0f) }, fading(colour.copy(alpha = 0.28f * swing)))
                drawPath(bow(reach * sin(2 * PI * at / 110.0).toFloat()), fading(lerp(quiet, colour, swing)), style = Stroke(thick))
            }
        }
        val s = 5.dp.toPx(); val y = 14.dp.toPx()
        i.strings.forEachIndexed { n, m ->
            val x = wide * n + (wide - gap) / 2
            if (m == playing) drawRoundRect(i.look.bright, Offset(x - s, y - s), Size(2 * s, 2 * s), CornerRadius(s * 0.4f))
            else drawPath(Path().apply { moveTo(x - s * 0.8f, y - s); lineTo(x + s, y); lineTo(x - s * 0.8f, y + s); close() }, i.look.bright.copy(alpha = 0.75f))
        }
    }
}

/** The instrument itself, large and faint, behind everything that is said about it. */
@Composable
fun Backdrop(i: Instrument?, piano: PianoType) = Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 0.09f; compositingStrategy = CompositingStrategy.Offscreen; clip = true }) {
    val high = maxOf(size.height, size.width * 0.8f)
    if (i != null) placed(Offset(size.width * 0.60f, size.height * 0.60f), Offset(50f, 170f), high / 250, 24f) { instrument(i) }
    else if (piano == PianoType.GRAND) placed(Offset(size.width * 0.62f, size.height * 0.56f), Offset(75f, 100f), high / 270, -12f) { grand() }
    else placed(Offset(size.width * 0.62f, size.height * 0.60f), Offset(75f, 65f), high / 230, 0f) { upright() }
}

/** A soft light behind what is in tune. */
@Composable
fun Modifier.glow(on: Boolean, colour: Color = InTune): Modifier {
    val light by animateFloatAsState(if (on) 0.20f else 0f, tween(450), label = "glow")
    return drawBehind { if (light > 0) drawCircle(Brush.radialGradient(listOf(colour.copy(alpha = light), Color.Transparent), center, size.maxDimension * 0.62f), size.maxDimension * 0.62f) }
}
