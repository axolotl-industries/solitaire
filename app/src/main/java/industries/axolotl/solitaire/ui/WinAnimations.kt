package industries.axolotl.solitaire.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import androidx.core.graphics.PathParser
import industries.axolotl.solitaire.GameViewModel
import industries.axolotl.solitaire.engine.Card
import industries.axolotl.solitaire.engine.PileType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Picks the win animation. Every style ends by calling [onDone]; a tap skips to the end. */
@Composable
fun WinAnimation(style: String, vm: GameViewModel, layout: BoardLayout, boardSize: IntSize, onDone: () -> Unit) {
    if (boardSize.width <= 0 || boardSize.height <= 0) return
    when (style) {
        "fireworks" -> Fireworks(vm, boardSize, onDone)
        "spiral" -> CardSpiral(vm, layout, boardSize, onDone)
        "confetti" -> Confetti(vm, boardSize, onDone)
        else -> ClassicBounce(vm, layout, boardSize, onDone)
    }
}

/** Foundation cards, top cards first, taking one from each pile in turn. */
private fun foundationOrder(vm: GameViewModel, layout: BoardLayout): List<Pair<Card, Offset>> {
    val st = vm.play.state
    val piles = st.ids(PileType.FOUNDATION).map { st[it].toMutableList() to (layout.slots[it] ?: Offset.Zero) }
    val order = mutableListOf<Pair<Card, Offset>>()
    while (piles.any { it.first.isNotEmpty() }) {
        for ((cards, at) in piles) if (cards.isNotEmpty()) order += cards.removeAt(cards.size - 1) to at
    }
    return order
}

private val SUIT_PATHS = mapOf(
    'H' to "M50 97C33 81 3 62 3 33C3 15 16 4 30 4C40 4 47 10 50 20C53 10 60 4 70 4C84 4 97 15 97 33C97 62 67 81 50 97Z",
    'D' to "M50 1Q65 28 89 50Q65 72 50 99Q35 72 11 50Q35 28 50 1Z",
    'S' to "M50 2C60 20 97 38 97 63C97 79 85 87 73 87C64 87 57 82 54 76C55 87 59 94 68 100L32 100C41 94 45 87 46 76C43 82 36 87 27 87C15 87 3 79 3 63C3 38 40 20 50 2Z",
    'C' to "M29 30A21 21 0 1 1 71 30A21 21 0 1 1 29 30ZM4 63A21 21 0 1 1 46 63A21 21 0 1 1 4 63ZM54 63A21 21 0 1 1 96 63A21 21 0 1 1 54 63ZM50 36L66 62L50 74L34 62ZM53 66C53 82 58 93 68 100L32 100C42 93 47 82 47 66Z",
)

private val suitPaths: Map<Char, Path> by lazy { SUIT_PATHS.mapValues { PathParser.createPathFromPathData(it.value).asComposePath() } }

/** Draw a suit symbol of the given [size] centred on the origin. */
private fun DrawScope.suit(c: Char, size: Float, colour: Color, alpha: Float = 1f) {
    val p = suitPaths[c] ?: return
    scale(size / 100f, size / 100f, pivot = Offset.Zero) {
        translate(-50f, -50f) { drawPath(p, colour, alpha = alpha) }
    }
}

/** Shared frame loop: calls [step] with seconds since the start until it returns false or the player taps. */
@Composable
private fun Animated(onDone: () -> Unit, step: (t: Float, dt: Float) -> Boolean, draw: DrawScope.() -> Unit) {
    var frame by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableStateOf(false) }
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        var last = start
        while (!skipped) {
            val now = withFrameNanos { it }
            val t = (now - start) / 1e9f
            val dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
            if (!step(t, dt)) break
            frame++
        }
        currentOnDone()
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .zIndex(2_000_000f)
            .pointerInput(Unit) { detectTapGestures { skipped = true } },
    ) {
        if (frame >= 0) draw()
    }
}

// ---------------------------------------------------------------- Windows bounce

@Composable
private fun ClassicBounce(vm: GameViewModel, layout: BoardLayout, boardSize: IntSize, onDone: () -> Unit) {
    val trail = remember(boardSize) { ImageBitmap(boardSize.width, boardSize.height) }
    val canvas = remember(trail) { androidx.compose.ui.graphics.Canvas(trail) }
    val density = LocalDensity.current
    val order = remember { foundationOrder(vm, layout) }
    val paint = remember { Paint() }
    val rnd = remember { Random(vm.play.gameNumber) }
    // The original stepped 0.55dp/step² at 120 steps a second; these are the same numbers per second.
    val dp = density.density
    val g = 0.55f * dp * 120f * 120f
    var index = 0
    var x = 0f; var y = 0f; var vx = 0f; var vy = 0f
    var img: ImageBitmap? = null
    fun next(): Boolean {
        while (index < order.size) {
            val (card, start) = order[index++]
            img = vm.art.images[card.code] ?: continue
            x = start.x; y = start.y
            vx = (rnd.nextFloat() * 4f + 2f) * dp * 120f * (if (rnd.nextBoolean()) 1 else -1)
            vy = -rnd.nextFloat() * 6f * dp * 120f
            return true
        }
        return false
    }
    var started = false
    Animated(
        onDone,
        step = { _, dt ->
            if (!started) { started = true; if (!next()) return@Animated false }
            val w = layout.cardW; val h = layout.cardH
            // Several small steps per frame keep the trail solid.
            repeat(3) {
                val d = dt / 3
                vy += g * d
                x += vx * d
                y += vy * d
                if (y + h > boardSize.height) { y = boardSize.height - h; vy = -vy * 0.72f }
                img?.let { canvas.drawImageRect(it, IntOffset.Zero, IntSize(it.width, it.height), IntOffset(x.toInt(), y.toInt()), IntSize(w.toInt(), h.toInt()), paint) }
            }
            if (x < -w || x > boardSize.width) next() else true
        },
        draw = { drawImage(trail) },
    )
}

// ---------------------------------------------------------------- Fireworks

private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val max: Float, val colour: Color, val suit: Char?)
private class Rocket(var x: Float, var y: Float, val vx: Float, var vy: Float, val colour: Color)

private val FIREWORK_COLOURS = listOf(
    Color(0xFFFF5A5F), Color(0xFFFFC857), Color(0xFFFFFFFF), Color(0xFF5BC0EB), Color(0xFF9BE564), Color(0xFFE58CFF),
)

@Composable
private fun Fireworks(vm: GameViewModel, boardSize: IntSize, onDone: () -> Unit) {
    val dens = LocalDensity.current.density
    val rnd = remember { Random(vm.play.gameNumber) }
    val sparks = remember { ArrayList<Spark>() }
    val rockets = remember { ArrayList<Rocket>() }
    var nextLaunch = 0f
    val W = boardSize.width.toFloat()
    val H = boardSize.height.toFloat()
    Animated(
        onDone,
        step = { t, dt ->
            if (t < 6f && t >= nextLaunch) {
                nextLaunch = t + 0.25f + rnd.nextFloat() * 0.35f
                rockets += Rocket(W * (0.15f + 0.7f * rnd.nextFloat()), H, (rnd.nextFloat() - 0.5f) * 80f * dens, -(H * 0.9f + rnd.nextFloat() * H * 0.5f), FIREWORK_COLOURS.random(rnd))
            }
            val it = rockets.iterator()
            while (it.hasNext()) {
                val r = it.next()
                r.vy += 900f * dens * dt
                r.x += r.vx * dt; r.y += r.vy * dt
                if (r.vy > -60f * dens) {
                    it.remove()
                    val n = 60 + rnd.nextInt(40)
                    val speed = (140f + rnd.nextFloat() * 160f) * dens
                    val withSuits = rnd.nextInt(3) == 0
                    for (k in 0 until n) {
                        val a = (k.toFloat() / n) * 2f * PI.toFloat() + rnd.nextFloat() * 0.1f
                        val sp = speed * (0.6f + 0.4f * rnd.nextFloat())
                        val suit = if (withSuits && k % 4 == 0) "SHDC"[rnd.nextInt(4)] else null
                        sparks += Spark(r.x, r.y, cos(a) * sp, sin(a) * sp, 0f, 1.3f + rnd.nextFloat() * 0.8f, if (rnd.nextInt(5) == 0) Color.White else r.colour, suit)
                    }
                }
            }
            val si = sparks.iterator()
            while (si.hasNext()) {
                val s = si.next()
                s.life += dt
                if (s.life > s.max) { si.remove(); continue }
                s.vx *= 0.985f; s.vy = s.vy * 0.985f + 160f * dens * dt
                s.x += s.vx * dt; s.y += s.vy * dt
            }
            t < 6f || rockets.isNotEmpty() || sparks.isNotEmpty()
        },
        draw = {
            drawRect(Color.Black.copy(alpha = 0.25f))
            for (r in rockets) drawCircle(r.colour, 2.5f * dens, Offset(r.x, r.y))
            for (s in sparks) {
                val a = (1f - s.life / s.max).coerceIn(0f, 1f)
                if (s.suit != null) {
                    translate(s.x, s.y) { suit(s.suit, 9f * dens, s.colour, a) }
                } else {
                    drawLine(s.colour.copy(alpha = a * 0.5f), Offset(s.x - s.vx * 0.03f, s.y - s.vy * 0.03f), Offset(s.x, s.y), strokeWidth = 2f * dens)
                    drawCircle(s.colour.copy(alpha = a), 1.8f * dens, Offset(s.x, s.y))
                }
            }
        },
    )
}

// ---------------------------------------------------------------- Card spiral

@Composable
private fun CardSpiral(vm: GameViewModel, layout: BoardLayout, boardSize: IntSize, onDone: () -> Unit) {
    val order = remember { foundationOrder(vm, layout) }
    val cx = boardSize.width / 2f
    val cy = boardSize.height / 2f
    val reach = hypot(boardSize.width.toFloat(), boardSize.height.toFloat())
    val gap = 0.07f
    val w = layout.cardW
    val h = layout.cardH
    fun pos(i: Int, t: Float): Triple<Float, Float, Float>? {
        val local = t - i * gap
        if (local < 0f) return null
        // Each card sweeps in from the centre and spirals outward.
        val r = reach * 0.04f * exp(1.35f * local)
        if (r > reach) return null
        val a = i * 0.55f + local * 2.6f
        return Triple(cx + r * cos(a), cy + r * sin(a), a * 57.3f + 90f)
    }
    var time by remember { mutableFloatStateOf(0f) }
    Animated(
        onDone,
        step = { t, _ -> time = t; t < order.size * gap + 3.5f },
        draw = {
            drawRect(Color.Black.copy(alpha = 0.18f))
            for (i in order.indices.reversed()) {
                val img = vm.art.images[order[i].first.code] ?: continue
                for (ghost in 3 downTo 0) {
                    val p = pos(i, time - ghost * 0.035f) ?: continue
                    val alpha = if (ghost == 0) 1f else 0.18f
                    val sc = 0.35f + 0.65f * ((hypot(p.first - cx, p.second - cy) / (reach * 0.5f)).coerceAtMost(1f))
                    translate(p.first, p.second) {
                        rotate(p.third, pivot = Offset.Zero) {
                            scale(sc, sc, pivot = Offset.Zero) {
                                drawImage(
                                    img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                                    dstOffset = IntOffset((-w / 2).toInt(), (-h / 2).toInt()), dstSize = IntSize(w.toInt(), h.toInt()),
                                    alpha = alpha,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------- Confetti

private class Bit(var x: Float, var y: Float, val vy: Float, val sway: Float, val phase: Float, var spin: Float, val spinRate: Float, val size: Float, val colour: Color, val suit: Char?)

@Composable
private fun Confetti(vm: GameViewModel, boardSize: IntSize, onDone: () -> Unit) {
    val dens = LocalDensity.current.density
    val rnd = remember { Random(vm.play.gameNumber) }
    val bits = remember { ArrayList<Bit>() }
    val W = boardSize.width.toFloat()
    val H = boardSize.height.toFloat()
    val palette = listOf(Color(0xFFD7263D), Color(0xFF1F2328), Color(0xFFF2C66D), Color(0xFFFFFFFF), Color(0xFF1767C4), Color(0xFF1E8A3A))
    var spawned = 0f
    Animated(
        onDone,
        step = { t, dt ->
            if (t < 4.5f) {
                spawned += dt * 70f
                while (spawned >= 1f) {
                    spawned -= 1f
                    val suitBit = rnd.nextInt(3) == 0
                    val suit = if (suitBit) "SHDC"[rnd.nextInt(4)] else null
                    val colour = when (suit) {
                        'H', 'D' -> Color(0xFFD7263D)
                        'S', 'C' -> Color(0xFF1F2328)
                        else -> palette[rnd.nextInt(palette.size)]
                    }
                    bits += Bit(
                        rnd.nextFloat() * W, -20f * dens, (90f + rnd.nextFloat() * 120f) * dens, (12f + rnd.nextFloat() * 30f) * dens,
                        rnd.nextFloat() * 6.28f, rnd.nextFloat() * 360f, (rnd.nextFloat() - 0.5f) * 400f,
                        (if (suitBit) 14f else 8f) * dens * (0.7f + rnd.nextFloat() * 0.6f), colour, suit,
                    )
                }
            }
            val it = bits.iterator()
            while (it.hasNext()) {
                val b = it.next()
                b.y += b.vy * dt
                b.spin += b.spinRate * dt
                if (b.y > H + 30f * dens) it.remove()
            }
            t < 4.5f || bits.isNotEmpty()
        },
        draw = {
            for (b in bits) {
                val x = b.x + b.sway * sin(b.phase + b.y / (60f * dens))
                translate(x, b.y) {
                    rotate(b.spin, pivot = Offset.Zero) {
                        // Flutter: squash on one axis as the piece turns over.
                        scale(cos(b.spin * 0.05f), 1f, pivot = Offset.Zero) {
                            if (b.suit != null) {
                                suit(b.suit, b.size, b.colour)
                            } else {
                                drawRect(b.colour, topLeft = Offset(-b.size / 2, -b.size / 4), size = androidx.compose.ui.geometry.Size(b.size, b.size / 2))
                            }
                        }
                    }
                }
            }
        },
    )
}
