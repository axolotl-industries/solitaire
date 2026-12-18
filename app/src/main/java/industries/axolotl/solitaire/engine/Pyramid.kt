package industries.axolotl.solitaire.engine

/**
 * Pyramid: clear the 28-card pyramid by discarding pairs that total 13 (jack 11, queen 12) and
 * kings on their own. A card is free once both cards overlapping it are gone. The top card of the
 * waste is also free. Draw [drawCount] at a time, three passes through the stock.
 */
class PyramidRules(val drawCount: Int) : Rules {
    init {
        require(drawCount in 1..3)
    }

    override val kind = GameKind.PYRAMID
    override val variantKey = "pyramid$drawCount"
    override val variantName = "Pyramid, draw $drawCount"

    private val stock = PileId(PileType.STOCK)
    private val waste = PileId(PileType.WASTE)
    private val discard = PileId(PileType.FOUNDATION)
    private val pyramid = (0 until 28).map { PileId(PileType.PYRAMID, it) }

    override fun deal(gameNumber: Long): GameState {
        val deck = Suit.entries.flatMap { suit ->
            (1..13).map { rank -> Card((rank - 1) * 4 + suit.ordinal, suit, rank, faceUp = true) }
        }
        val cards = shuffled(deck, gameNumber)
        val piles = mutableMapOf<PileId, List<Card>>()
        pyramid.forEachIndexed { i, id -> piles[id] = listOf(cards[i]) }
        piles[stock] = cards.drop(28).map { it.withFace(false) }
        piles[waste] = emptyList()
        piles[discard] = emptyList()
        return GameState(piles)
    }

    /** True if the pyramid card at [index] has nothing overlapping it. */
    fun exposed(s: GameState, index: Int): Boolean {
        if (s[pyramid[index]].isEmpty()) return false
        val (r, c) = rowCol(index)
        if (r == ROWS - 1) return true
        val below = indexOf(r + 1, c)
        return s[pyramid[below]].isEmpty() && s[pyramid[below + 1]].isEmpty()
    }

    /** The card on [pile] if it is free to play. */
    fun free(s: GameState, pile: PileId): Card? = when (pile.type) {
        PileType.PYRAMID -> if (exposed(s, pile.index)) s.top(pile) else null
        PileType.WASTE -> s.top(pile)
        else -> null
    }

    fun canPair(s: GameState, a: PileId, b: PileId?): Boolean {
        val ca = free(s, a) ?: return false
        if (b == null) return ca.rank == 13
        if (a == b) return false
        val cb = free(s, b) ?: return false
        return ca.rank + cb.rank == 13
    }

    override fun isLegal(s: GameState, action: Action): Boolean = when (action) {
        is Action.Pair -> canPair(s, action.a, action.b)
        Action.Deal -> canDeal(s)
        is Action.Move -> false
    }

    override fun canPick(s: GameState, pile: PileId, index: Int): Boolean = free(s, pile) != null && index == s[pile].size - 1

    /** Dropping one free card on another pairs them. */
    override fun canDrop(s: GameState, from: PileId, count: Int, to: PileId): Boolean = count == 1 && canPair(s, from, to)

    override fun canDeal(s: GameState): Boolean =
        s[stock].isNotEmpty() || (s[waste].isNotEmpty() && s.redeals < PASSES - 1)

    override fun apply(s: GameState, action: Action): GameState = when (action) {
        is Action.Pair -> {
            val cards = listOfNotNull(s.top(action.a), action.b?.let { s.top(it) })
            var t = s.with(discard to s[discard] + cards)
            t = t.with(action.a to s[action.a].dropLast(1))
            if (action.b != null) t = t.with(action.b to t[action.b].dropLast(1))
            t
        }
        is Action.Move -> apply(s, Action.Pair(action.from, action.to))
        Action.Deal -> {
            val st = s[stock]
            if (st.isNotEmpty()) {
                val n = minOf(drawCount, st.size)
                val drawn = st.takeLast(n).reversed().map { it.withFace(true) }
                s.with(stock to st.dropLast(n), waste to s[waste] + drawn)
            } else {
                GameState(
                    s.with(stock to s[waste].reversed().map { it.withFace(false) }, waste to emptyList()).piles,
                    s.redeals + 1,
                )
            }
        }
    }

    override fun nextAutoMove(s: GameState, aggressive: Boolean): Action.Move? = null

    override fun tapMove(s: GameState, pile: PileId, index: Int): Action? {
        val c = free(s, pile) ?: return null
        return if (c.rank == 13) Action.Pair(pile, null) else null
    }

    override fun isWon(s: GameState) = pyramid.all { s[it].isEmpty() }

    override fun legalMoves(s: GameState): List<Action> {
        val freePiles = (pyramid + waste).filter { free(s, it) != null }
        val out = mutableListOf<Action>()
        for ((i, a) in freePiles.withIndex()) {
            if (s.top(a)!!.rank == 13) out += Action.Pair(a, null)
            for (b in freePiles.drop(i + 1)) if (canPair(s, a, b)) out += Action.Pair(a, b)
        }
        return out
    }

    companion object {
        const val ROWS = 7
        const val PASSES = 3

        fun indexOf(row: Int, col: Int) = row * (row + 1) / 2 + col

        fun rowCol(index: Int): kotlin.Pair<Int, Int> {
            var r = 0
            while ((r + 1) * (r + 2) / 2 <= index) r++
            return r to index - r * (r + 1) / 2
        }
    }
}
