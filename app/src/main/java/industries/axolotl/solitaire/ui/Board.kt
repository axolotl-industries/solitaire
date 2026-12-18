package industries.axolotl.solitaire.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import industries.axolotl.solitaire.GameViewModel
import industries.axolotl.solitaire.cards.CardArt
import industries.axolotl.solitaire.cards.backById
import industries.axolotl.solitaire.cards.deckById
import industries.axolotl.solitaire.engine.Action
import industries.axolotl.solitaire.engine.Card
import industries.axolotl.solitaire.engine.GameKind
import industries.axolotl.solitaire.engine.KlondikeRules
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.PileType
import industries.axolotl.solitaire.engine.PyramidRules
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max

private data class Drag(val pile: PileId, val index: Int, val delta: Offset)

@Composable
fun Board(vm: GameViewModel, modifier: Modifier = Modifier, onCascadeDone: () -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val settings = vm.settings
        val play = vm.play
        val deck = deckById(settings.deck)
        val back = backById(settings.back)
        val kind = play.rules.kind
        val drawCount = (play.rules as? KlondikeRules)?.drawCount ?: (play.rules as? PyramidRules)?.drawCount ?: 1

        val layout = remember(kind, wPx, hPx, deck.fan, drawCount) {
            BoardLayout.compute(kind, wPx, hPx, deck.fan, drawCount)
        }
        LaunchedEffect(deck, back, layout.cardWpx, layout.cardHpx) {
            vm.art.prepare(deck, back, CardArt.ALL_CODES, layout.cardWpx, layout.cardHpx)
        }

        val placed = remember(play.state, layout) { layout.place(play.state, drawCount) }
        val animateDeal = remember(vm.dealId) { vm.consumeDealAnimation() }
        var drag by remember { mutableStateOf<Drag?>(null) }
        // Pyramid: the first card of a pair the player has tapped.
        var selected by remember { mutableStateOf<PileId?>(null) }
        LaunchedEffect(play.state) { selected = null }

        val currentPlaced by rememberUpdatedState(placed)
        val currentPlay by rememberUpdatedState(play)
        val currentLayout by rememberUpdatedState(layout)

        fun hit(pt: Offset): Placed? =
            currentPlaced.filter { currentLayout.cardRect(it.pos).contains(pt) }.maxByOrNull { it.z }

        fun dropTarget(d: Drag): PileId? {
            val st = currentPlay.state
            val count = st[d.pile].size - d.index
            val lead = currentPlaced.firstOrNull { it.pile == d.pile && it.index == d.index } ?: return null
            val r = currentLayout.cardRect(lead.pos + d.delta)
            var best: PileId? = null
            var bestArea = 0f
            for (id in currentLayout.slots.keys) {
                val zone = currentLayout.dropZone(id) ?: continue
                if (!currentPlay.rules.canDrop(st, d.pile, count, id)) continue
                val ov = r.intersect(zone)
                val area = if (ov.width > 0 && ov.height > 0) ov.width * ov.height else 0f
                if (area > bestArea) {
                    bestArea = area
                    best = id
                }
            }
            return best
        }

        val textMeasurer = rememberTextMeasurer()
        val cornerPx = layout.cardW * 14f / 250f
        val wDp = with(density) { layout.cardW.toDp() }
        val hDp = with(density) { layout.cardH.toDp() }
        val stockSlot = layout.slots[PileId(PileType.STOCK)]

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { pt ->
                        val h = hit(pt)
                        val pr = currentPlay.rules as? PyramidRules
                        if (h != null && pr != null && h.pile.type != PileType.STOCK) {
                            val st = currentPlay.state
                            // Only the top card of the waste is in play, even when draw 2 or 3 fans out more.
                            val card = if (h.index == st[h.pile].size - 1) pr.free(st, h.pile) else null
                            val sel = selected
                            when {
                                card == null -> selected = null
                                card.rank == 13 -> { selected = null; vm.pair(h.pile, null) }
                                sel != null && sel != h.pile && pr.canPair(st, sel, h.pile) -> { selected = null; vm.pair(sel, h.pile) }
                                sel == h.pile -> selected = null
                                else -> selected = h.pile
                            }
                        } else if (h != null) {
                            vm.tap(h.pile, h.index)
                        } else {
                            val st = currentLayout.slots[PileId(PileType.STOCK)]
                            if (st != null && currentLayout.cardRect(st).contains(pt)) vm.deal()
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { pt ->
                            val h = hit(pt)
                            if (h != null && h.pile.type != PileType.STOCK &&
                                currentPlay.rules.canPick(currentPlay.state, h.pile, h.index)
                            ) {
                                drag = Drag(h.pile, h.index, Offset.Zero)
                            }
                        },
                        onDrag = { change, amount ->
                            val d = drag
                            if (d != null) {
                                change.consume()
                                drag = d.copy(delta = d.delta + amount)
                            }
                        },
                        onDragEnd = {
                            val d = drag
                            if (d != null) {
                                val to = dropTarget(d)
                                drag = null
                                if (to != null) {
                                    if (currentPlay.rules is PyramidRules) {
                                        selected = null
                                        vm.pair(d.pile, to)
                                    } else {
                                        vm.move(Action.Move(d.pile, currentPlay.state[d.pile].size - d.index, to))
                                    }
                                }
                            }
                        },
                        onDragCancel = { drag = null },
                    )
                },
        ) {
            // Empty pile outlines.
            val canRecycle = play.state[PileId(PileType.STOCK)].isEmpty() && play.rules.canDeal(play.state)
            Canvas(Modifier.fillMaxSize()) {
                for (id in layout.outlineSlots()) {
                    val at = layout.slots[id] ?: continue
                    drawSlot(id, at, layout, cornerPx, canRecycle, textMeasurer)
                }
            }

            val d = drag
            val dealOrigin = (stockSlot ?: Offset(wPx / 2 - layout.cardW / 2, hPx)).round()
            for (p in placed) {
                key(vm.dealId, p.card.id) {
                    val dragged = d != null && p.pile == d.pile && p.index >= d.index
                    CardSprite(
                        card = p.card,
                        target = p.pos.round(),
                        z = p.z,
                        dragDelta = if (dragged) d!!.delta else null,
                        wDp = wDp.value, hDp = hDp.value,
                        sizePx = IntSize(layout.cardWpx, layout.cardHpx),
                        front = vm.art.images[p.card.code],
                        back = vm.art.images["back"],
                        cornerPx = cornerPx,
                        entryFrom = if (!animateDeal || p.pile.type == PileType.STOCK) null else dealOrigin,
                        entryDelayMs = dealDelay(p, kind),
                        highlight = selected == p.pile && p.index == play.state[p.pile].size - 1,
                    )
                }
            }

            if (vm.celebrating && play.won) {
                WinAnimation(
                    style = vm.winAnimation,
                    vm = vm,
                    layout = layout,
                    boardSize = IntSize(wPx.toInt(), hPx.toInt()),
                    onDone = onCascadeDone,
                )
            }
        }
    }
}

private fun dealDelay(p: Placed, kind: GameKind): Int {
    // Deal row by row across the columns, like dealing by hand.
    val cols = when (kind) { GameKind.FREECELL -> 8; GameKind.KLONDIKE -> 7; GameKind.SPIDER -> 10; GameKind.PYRAMID -> 1 }
    return when (p.pile.type) {
        PileType.PYRAMID -> p.pile.index * 22
        PileType.TABLEAU -> (p.index * cols + p.pile.index) * if (kind == GameKind.SPIDER) 9 else 16
        else -> 0
    }
}

private fun DrawScope.drawSlot(
    id: PileId,
    at: Offset,
    layout: BoardLayout,
    corner: Float,
    canRecycle: Boolean,
    tm: androidx.compose.ui.text.TextMeasurer,
) {
    val size = Size(layout.cardW, layout.cardH)
    val line = Color.White.copy(alpha = 0.28f)
    drawRoundRect(Color.Black.copy(alpha = 0.10f), at, size, CornerRadius(corner))
    drawRoundRect(line, at, size, CornerRadius(corner), style = Stroke(width = max(1f, layout.cardW * 0.012f)))
    if (id.type == PileType.STOCK && canRecycle) {
        // Recycle arrow: tap to turn the waste back over.
        val c = Offset(at.x + size.width / 2, at.y + size.height / 2)
        val r = size.width * 0.22f
        val sw = size.width * 0.06f
        val col = Color.White.copy(alpha = 0.45f)
        drawArc(col, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r), style = Stroke(width = sw))
        val tip = Offset(c.x + r * 0.5f, c.y - r * 0.866f)
        val head = androidx.compose.ui.graphics.Path().apply {
            moveTo(tip.x + sw * 1.6f, tip.y - sw * 0.2f)
            lineTo(tip.x - sw * 0.9f, tip.y - sw * 1.7f)
            lineTo(tip.x - sw * 0.4f, tip.y + sw * 1.5f)
            close()
        }
        drawPath(head, col)
        return
    }
    if (id.type == PileType.FOUNDATION && layout.kind != GameKind.SPIDER && layout.kind != GameKind.PYRAMID) {
        val style = TextStyle(color = Color.White.copy(alpha = 0.35f), fontSize = (layout.cardW * 0.42f / density / fontScale).sp)
        val m = tm.measure("A", style)
        drawText(m, topLeft = Offset(at.x + (size.width - m.size.width) / 2, at.y + (size.height - m.size.height) / 2))
    }
}

@Composable
private fun CardSprite(
    card: Card,
    target: IntOffset,
    z: Float,
    dragDelta: Offset?,
    wDp: Float,
    hDp: Float,
    sizePx: IntSize,
    front: ImageBitmap?,
    back: ImageBitmap?,
    cornerPx: Float,
    entryFrom: IntOffset?,
    entryDelayMs: Int,
    highlight: Boolean = false,
) {
    val pos = remember { Animatable(entryFrom ?: target, IntOffset.VectorConverter) }
    var entered by remember { mutableStateOf(entryFrom == null) }
    if (dragDelta != null) {
        LaunchedEffect(dragDelta) { pos.snapTo(target + dragDelta.round()) }
    } else {
        LaunchedEffect(target) {
            if (!entered) {
                delay(entryDelayMs.toLong())
                entered = true
            }
            pos.animateTo(target, tween(durationMillis = 230, easing = FastOutSlowInEasing))
        }
    }
    val flip by animateFloatAsState(if (card.faceUp) 1f else 0f, tween(260), label = "flip")
    val showFront = flip >= 0.5f
    val lift = when {
        dragDelta != null -> 1_000_000f
        pos.isRunning -> 500_000f
        else -> 0f
    }
    val density = LocalDensity.current
    Box(
        Modifier
            .zIndex(z + lift)
            .offset { pos.value }
            .requiredSize(wDp.dp, hDp.dp)
            .graphicsLayer {
                scaleX = abs(flip * 2f - 1f).coerceAtLeast(0.02f)
                shadowElevation = with(density) { (if (dragDelta != null) 8.dp else 1.5.dp).toPx() }
                shape = RoundedCornerShape(cornerPx)
                clip = true
            }
            .drawBehind {
                val img = if (showFront) front else back
                if (img != null) {
                    drawImage(
                        img,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(img.width, img.height),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        filterQuality = FilterQuality.High,
                    )
                } else {
                    drawRoundRect(if (showFront) Color.White else Color(0xFF1D4F9C), cornerRadius = CornerRadius(cornerPx))
                }
                if (highlight) {
                    drawRoundRect(Color(0x55F2C66D), cornerRadius = CornerRadius(cornerPx))
                    drawRoundRect(
                        Color(0xFFF2C66D), cornerRadius = CornerRadius(cornerPx),
                        style = Stroke(width = size.width * 0.045f),
                    )
                }
            },
    )
}
