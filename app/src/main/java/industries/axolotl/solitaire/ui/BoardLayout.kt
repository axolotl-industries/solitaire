package industries.axolotl.solitaire.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import industries.axolotl.solitaire.cards.CARD_ASPECT
import industries.axolotl.solitaire.engine.Card
import industries.axolotl.solitaire.engine.GameKind
import industries.axolotl.solitaire.engine.GameState
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.PileType
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Placed(val card: Card, val pile: PileId, val index: Int, val pos: Offset, val z: Float)

/**
 * Where everything goes on the table, in pixels. Built for a given board size, so the same code
 * handles phones, tablets, foldables and either orientation: each game tries a "top row" and a
 * "side panels" arrangement and keeps whichever gives the bigger cards.
 */
class BoardLayout(
    val kind: GameKind,
    val cardW: Float,
    val cardH: Float,
    val slots: Map<PileId, Offset>,
    val tableauBottom: Float,
    val fanUp: Float,
    val fanDown: Float,
    val wasteFan: Offset,
    val stockFan: Offset,
    val foundationFan: Offset,
) {
    val cardWpx: Int get() = cardW.roundToInt()
    val cardHpx: Int get() = cardH.roundToInt()

    fun cardRect(at: Offset) = Rect(at, androidx.compose.ui.geometry.Size(cardW, cardH))

    private fun pileZ(id: PileId) = id.type.ordinal * 10000f + id.index * 200f

    fun place(s: GameState, drawCount: Int): List<Placed> {
        val out = ArrayList<Placed>(110)
        for ((id, cards) in s.piles) {
            val base = slots[id] ?: continue
            val z0 = pileZ(id)
            when (id.type) {
                PileType.TABLEAU -> {
                    val offs = tableauOffsets(cards, base.y)
                    var y = base.y
                    cards.forEachIndexed { i, c ->
                        if (i > 0) y += offs[i - 1]
                        out += Placed(c, id, i, Offset(base.x, y), z0 + i)
                    }
                }
                PileType.WASTE -> {
                    val visible = min(drawCount, cards.size)
                    wasteVisible = visible
                    cards.forEachIndexed { i, c ->
                        val k = max(0, i - (cards.size - visible))
                        out += Placed(c, id, i, base + wasteFan * k.toFloat(), z0 + i)
                    }
                }
                PileType.STOCK -> cards.forEachIndexed { i, c ->
                    val at = if (kind == GameKind.SPIDER) base + stockFan * (i / 10).toFloat() else base
                    out += Placed(c, id, i, at, z0 + i)
                }
                else -> cards.forEachIndexed { i, c -> out += Placed(c, id, i, base, z0 + i) }
            }
        }
        return out
    }

    /** Gaps between successive tableau cards, squeezed if the column would run off the bottom. */
    fun tableauOffsets(cards: List<Card>, top: Float): FloatArray {
        val n = max(0, cards.size - 1)
        val offs = FloatArray(n) { i -> if (cards[i].faceUp) fanUp else fanDown }
        val total = offs.sum()
        val avail = tableauBottom - top - cardH
        if (total > avail && total > 0f) {
            val k = max(avail, 0f) / total
            for (i in offs.indices) offs[i] *= k
        }
        return offs
    }

    /** The area that accepts a drop onto [id]. */
    fun dropZone(id: PileId): Rect? {
        val at = slots[id] ?: return null
        return when (id.type) {
            PileType.TABLEAU -> Rect(at.x, at.y, at.x + cardW, max(tableauBottom, at.y + cardH))
            PileType.CELL, PileType.FOUNDATION -> if (kind == GameKind.SPIDER || kind == GameKind.PYRAMID) null else cardRect(at)
            PileType.PYRAMID -> cardRect(at)
            PileType.WASTE -> if (kind == GameKind.PYRAMID) cardRect(at + wasteFan * (wasteVisible - 1).coerceAtLeast(0).toFloat()) else null
            else -> null
        }
    }

    /** Visible waste cards, set by [place]; the drop zone for the waste is its top card. */
    private var wasteVisible = 1

    /** Spider's completed piles fan out and the pyramid needs no outlines. */
    fun outlineSlots(): List<PileId> = slots.keys.filter {
        !(kind == GameKind.SPIDER && it.type == PileType.FOUNDATION && it.index > 0) && it.type != PileType.PYRAMID
    }

    companion object {
        private const val GAP = 0.10f
        private const val ROW_GAP = 0.30f
        private const val SIDE_SEP = 0.40f
        private const val DOWN = 0.12f

        fun compute(kind: GameKind, width: Float, height: Float, fan: Float, drawCount: Int): BoardLayout {
            val candidates = when (kind) {
                GameKind.FREECELL -> listOf(freeCellTop(width, height, fan), freeCellSide(width, height, fan))
                GameKind.KLONDIKE -> listOf(klondikeTop(width, height, fan, drawCount), klondikeSide(width, height, fan))
                GameKind.SPIDER -> listOf(spiderTop(width, height, fan), spiderSide(width, height, fan))
                GameKind.PYRAMID -> listOf(pyramidTop(width, height, fan, drawCount), pyramidSide(width, height, fan))
            }
            return candidates.maxBy { it.cardW }
        }

        private fun size(wByWidth: Float, wByHeight: Float): Pair<Float, Float> {
            val w = floor(max(8f, min(wByWidth, wByHeight)))
            return w to (w * CARD_ASPECT).roundToInt().toFloat()
        }

        private fun freeCellTop(W: Float, H: Float, fan: Float): BoardLayout {
            val (w, h) = size(W / (8 + 9 * GAP), H / (GAP + CARD_ASPECT + ROW_GAP + CARD_ASPECT * (1 + 6 * fan) + GAP))
            val g = w * GAP
            val x0 = (W - (8 * w + 7 * g)) / 2
            val ty = g + h + ROW_GAP * w
            val slots = buildMap {
                for (i in 0 until 4) put(PileId(PileType.CELL, i), Offset(x0 + i * (w + g), g))
                for (i in 0 until 4) put(PileId(PileType.FOUNDATION, i), Offset(x0 + (4 + i) * (w + g), g))
                for (i in 0 until 8) put(PileId(PileType.TABLEAU, i), Offset(x0 + i * (w + g), ty))
            }
            return BoardLayout(GameKind.FREECELL, w, h, slots, H - g, fan * h, DOWN * h, Offset.Zero, Offset.Zero, Offset.Zero)
        }

        private fun freeCellSide(W: Float, H: Float, fan: Float): BoardLayout {
            val (w, h) = size(
                W / (12 + 2 * SIDE_SEP + 11 * GAP),
                H / max(2 * GAP + CARD_ASPECT * (1 + 6 * fan), 2 * CARD_ASPECT + 3 * GAP),
            )
            val g = w * GAP
            val x0 = (W - (12 * w + 2 * SIDE_SEP * w + 9 * g)) / 2
            val tx = x0 + 2 * w + g + SIDE_SEP * w
            val fx = tx + 8 * w + 7 * g + SIDE_SEP * w
            val slots = buildMap {
                for (i in 0 until 4) put(PileId(PileType.CELL, i), Offset(x0 + (i % 2) * (w + g), g + (i / 2) * (h + g)))
                for (i in 0 until 8) put(PileId(PileType.TABLEAU, i), Offset(tx + i * (w + g), g))
                for (i in 0 until 4) put(PileId(PileType.FOUNDATION, i), Offset(fx + (i % 2) * (w + g), g + (i / 2) * (h + g)))
            }
            return BoardLayout(GameKind.FREECELL, w, h, slots, H - g, fan * h, DOWN * h, Offset.Zero, Offset.Zero, Offset.Zero)
        }

        private fun klondikeTableauUnits(fan: Float) = CARD_ASPECT * (1 + 6 * DOWN + 6 * fan)

        private fun klondikeTop(W: Float, H: Float, fan: Float, drawCount: Int): BoardLayout {
            val (w, h) = size(W / (7 + 8 * GAP), H / (GAP + CARD_ASPECT + ROW_GAP + klondikeTableauUnits(fan) + GAP))
            val g = w * GAP
            val x0 = (W - (7 * w + 6 * g)) / 2
            val ty = g + h + ROW_GAP * w
            val slots = buildMap {
                put(PileId(PileType.STOCK), Offset(x0, g))
                put(PileId(PileType.WASTE), Offset(x0 + w + g, g))
                for (i in 0 until 4) put(PileId(PileType.FOUNDATION, i), Offset(x0 + (3 + i) * (w + g), g))
                for (i in 0 until 7) put(PileId(PileType.TABLEAU, i), Offset(x0 + i * (w + g), ty))
            }
            return BoardLayout(
                GameKind.KLONDIKE, w, h, slots, H - g, fan * h, DOWN * h,
                wasteFan = Offset(0.30f * w, 0f), stockFan = Offset.Zero, foundationFan = Offset.Zero,
            )
        }

        private fun klondikeSide(W: Float, H: Float, fan: Float): BoardLayout {
            val (w, h) = size(
                W / (10 + 2 * SIDE_SEP + 9 * GAP),
                H / max(2 * GAP + klondikeTableauUnits(fan), 3 * GAP + CARD_ASPECT * (2 + 2 * fan)),
            )
            val g = w * GAP
            val x0 = (W - (10 * w + 2 * SIDE_SEP * w + 7 * g)) / 2
            val tx = x0 + w + SIDE_SEP * w
            val fx = tx + 7 * w + 6 * g + SIDE_SEP * w
            val slots = buildMap {
                put(PileId(PileType.STOCK), Offset(x0, g))
                put(PileId(PileType.WASTE), Offset(x0, g + h + g))
                for (i in 0 until 7) put(PileId(PileType.TABLEAU, i), Offset(tx + i * (w + g), g))
                for (i in 0 until 4) put(PileId(PileType.FOUNDATION, i), Offset(fx + (i % 2) * (w + g), g + (i / 2) * (h + g)))
            }
            return BoardLayout(
                GameKind.KLONDIKE, w, h, slots, H - g, fan * h, DOWN * h,
                wasteFan = Offset(0f, fan * h), stockFan = Offset.Zero, foundationFan = Offset.Zero,
            )
        }

        /** Pyramid rows overlap so each covered card's index stays visible. */
        private fun pyramidStep(fan: Float) = maxOf(fan, 0.42f)

        private fun pyramidSlots(x0: Float, y0: Float, w: Float, h: Float, g: Float, step: Float): Map<PileId, Offset> = buildMap {
            for (i in 0 until 28) {
                val (r, c) = industries.axolotl.solitaire.engine.PyramidRules.rowCol(i)
                val x = x0 + (6 - r) * (w + g) / 2 + c * (w + g)
                put(PileId(PileType.PYRAMID, i), Offset(x, y0 + r * step * h))
            }
        }

        private fun pyramidTop(W: Float, H: Float, fan: Float, drawCount: Int): BoardLayout {
            val st = pyramidStep(fan)
            val (w, h) = size(W / (7 + 8 * GAP), H / (GAP + CARD_ASPECT * (1 + 6 * st) + ROW_GAP + CARD_ASPECT + GAP))
            val g = w * GAP
            val x0 = (W - (7 * w + 6 * g)) / 2
            val by = g + h * (1 + 6 * st) + ROW_GAP * w
            val slots = pyramidSlots(x0, g, w, h, g, st).toMutableMap()
            slots[PileId(PileType.STOCK)] = Offset(x0, by)
            slots[PileId(PileType.WASTE)] = Offset(x0 + w + g, by)
            slots[PileId(PileType.FOUNDATION)] = Offset(x0 + 6 * (w + g), by)
            return BoardLayout(
                GameKind.PYRAMID, w, h, slots, H - g, fan * h, DOWN * h,
                wasteFan = Offset(0.30f * w, 0f), stockFan = Offset.Zero, foundationFan = Offset.Zero,
            )
        }

        private fun pyramidSide(W: Float, H: Float, fan: Float): BoardLayout {
            val st = pyramidStep(fan)
            val (w, h) = size(
                W / (9 + 2 * SIDE_SEP + 8 * GAP),
                H / max(2 * GAP + CARD_ASPECT * (1 + 6 * st), 3 * GAP + CARD_ASPECT * (2 + 2 * fan)),
            )
            val g = w * GAP
            val x0 = (W - (9 * w + 2 * SIDE_SEP * w + 6 * g)) / 2
            val px = x0 + w + SIDE_SEP * w
            val fx = px + 7 * w + 6 * g + SIDE_SEP * w
            val slots = pyramidSlots(px, g, w, h, g, st).toMutableMap()
            slots[PileId(PileType.STOCK)] = Offset(x0, g)
            slots[PileId(PileType.WASTE)] = Offset(x0, g + h + g)
            slots[PileId(PileType.FOUNDATION)] = Offset(fx, g)
            return BoardLayout(
                GameKind.PYRAMID, w, h, slots, H - g, fan * h, DOWN * h,
                wasteFan = Offset(0f, fan * h), stockFan = Offset.Zero, foundationFan = Offset.Zero,
            )
        }

        private fun spiderTableauUnits(fan: Float) = CARD_ASPECT * (1 + 5 * DOWN + 6 * fan)

        private fun spiderTop(W: Float, H: Float, fan: Float): BoardLayout {
            val (w, h) = size(W / (10 + 11 * GAP), H / (GAP + CARD_ASPECT + ROW_GAP + spiderTableauUnits(fan) + GAP))
            val g = w * GAP
            val x0 = (W - (10 * w + 9 * g)) / 2
            val ty = g + h + ROW_GAP * w
            val ff = Offset(0.32f * w, 0f)
            val sf = Offset(0.26f * w, 0f)
            val right = x0 + 10 * w + 9 * g
            val slots = buildMap {
                for (i in 0 until 8) put(PileId(PileType.FOUNDATION, i), Offset(x0, g) + ff * i.toFloat())
                put(PileId(PileType.STOCK), Offset(right - w - 4 * sf.x, g))
                for (i in 0 until 10) put(PileId(PileType.TABLEAU, i), Offset(x0 + i * (w + g), ty))
            }
            return BoardLayout(GameKind.SPIDER, w, h, slots, H - g, fan * h, DOWN * h, Offset.Zero, sf, ff)
        }

        private fun spiderSide(W: Float, H: Float, fan: Float): BoardLayout {
            val (w, h) = size(W / (12 + 2 * SIDE_SEP + 11 * GAP), H / (2 * GAP + spiderTableauUnits(fan)))
            val g = w * GAP
            val x0 = (W - (12 * w + 2 * SIDE_SEP * w + 9 * g)) / 2
            val tx = x0 + w + SIDE_SEP * w
            val sx = tx + 10 * w + 9 * g + SIDE_SEP * w
            // Completed piles fan down the left; the stock fans down the right.
            val ff = Offset(0f, min(0.22f * h, (H - 2 * g - h) / 7f))
            val sf = Offset(0f, 0.18f * h)
            val slots = buildMap {
                for (i in 0 until 8) put(PileId(PileType.FOUNDATION, i), Offset(x0, g) + ff * i.toFloat())
                put(PileId(PileType.STOCK), Offset(sx, g))
                for (i in 0 until 10) put(PileId(PileType.TABLEAU, i), Offset(tx + i * (w + g), g))
            }
            return BoardLayout(GameKind.SPIDER, w, h, slots, H - g, fan * h, DOWN * h, Offset.Zero, sf, ff)
        }
    }
}
