package industries.axolotl.solitaire.engine

class KlondikeRules(val drawCount: Int) : Rules {
    init {
        require(drawCount in 1..3)
    }

    override val kind = GameKind.KLONDIKE
    override val variantKey = "klondike$drawCount"
    override val variantName = "Klondike, draw $drawCount"

    private val stock = PileId(PileType.STOCK)
    private val waste = PileId(PileType.WASTE)
    private val foundations = (0 until 4).map { PileId(PileType.FOUNDATION, it) }
    private val tableau = (0 until 7).map { PileId(PileType.TABLEAU, it) }

    override fun deal(gameNumber: Long): GameState {
        val deck = Suit.entries.flatMap { suit ->
            (1..13).map { rank -> Card((rank - 1) * 4 + suit.ordinal, suit, rank, faceUp = false) }
        }
        val cards = shuffled(deck, gameNumber).toMutableList()
        val piles = mutableMapOf<PileId, List<Card>>()
        tableau.forEachIndexed { i, id ->
            val col = List(i + 1) { cards.removeAt(cards.size - 1) }
            piles[id] = col.mapIndexed { j, c -> c.withFace(j == i) }
        }
        piles[stock] = cards.map { it.withFace(false) }
        piles[waste] = emptyList()
        foundations.forEach { piles[it] = emptyList() }
        return GameState(piles)
    }

    override fun canPick(s: GameState, pile: PileId, index: Int): Boolean {
        val p = s[pile]
        if (index !in p.indices) return false
        return when (pile.type) {
            PileType.WASTE, PileType.FOUNDATION -> index == p.size - 1
            PileType.TABLEAU -> alternatingRun(p.subList(index, p.size))
            else -> false
        }
    }

    override fun canDrop(s: GameState, from: PileId, count: Int, to: PileId): Boolean {
        if (from == to || count <= 0) return false
        val src = s[from]
        if (count > src.size) return false
        val moving = src.takeLast(count)
        val first = moving.first()
        if (!first.faceUp) return false
        return when (to.type) {
            PileType.FOUNDATION -> count == 1 && fitsFoundation(s, first, to)
            PileType.TABLEAU -> {
                if (!alternatingRun(moving)) return false
                val top = s.top(to)
                if (top == null) first.rank == 13 else top.faceUp && top.red != first.red && top.rank == first.rank + 1
            }
            else -> false
        }
    }

    override fun canDeal(s: GameState) = s[stock].isNotEmpty() || s[waste].isNotEmpty()

    override fun apply(s: GameState, action: Action): GameState = when (action) {
        is Action.Move -> {
            val moved = moveCards(s, action)
            if (action.from.type == PileType.TABLEAU) flipTop(moved, action.from) else moved
        }
        is Action.Pair -> s
        Action.Deal -> {
            val st = s[stock]
            if (st.isNotEmpty()) {
                val n = minOf(drawCount, st.size)
                val drawn = st.takeLast(n).reversed().map { it.withFace(true) }
                s.with(stock to st.dropLast(n), waste to s[waste] + drawn)
            } else {
                s.with(stock to s[waste].reversed().map { it.withFace(false) }, waste to emptyList())
            }
        }
    }

    override fun canAutoComplete(s: GameState): Boolean =
        s[stock].isEmpty() && s[waste].isEmpty() && tableau.all { id -> s[id].all { it.faceUp } }

    override fun nextAutoMove(s: GameState, aggressive: Boolean): Action.Move? {
        for (src in listOf(waste) + tableau) {
            val card = s.top(src) ?: continue
            if (!card.faceUp) continue
            if (!aggressive && !safeToAutoplay(s, card)) continue
            val dest = foundationFor(s, card) ?: continue
            return Action.Move(src, 1, dest)
        }
        return null
    }

    override fun tapMove(s: GameState, pile: PileId, index: Int): Action.Move? {
        if (!canPick(s, pile, index)) return null
        val count = s[pile].size - index
        if (count == 1 && pile.type != PileType.FOUNDATION) {
            foundationFor(s, s[pile][index])?.let { return Action.Move(pile, 1, it) }
        }
        tableau.firstOrNull { it != pile && s[it].isNotEmpty() && canDrop(s, pile, count, it) }
            ?.let { return Action.Move(pile, count, it) }
        // A king to an empty column, unless it is already the base of its column.
        val alreadyBase = pile.type == PileType.TABLEAU && index == 0
        if (!alreadyBase) {
            tableau.firstOrNull { it != pile && s[it].isEmpty() && canDrop(s, pile, count, it) }
                ?.let { return Action.Move(pile, count, it) }
        }
        return null
    }

    override fun isWon(s: GameState) = foundations.sumOf { s[it].size } == 52

    override fun legalMoves(s: GameState): List<Action.Move> {
        val out = mutableListOf<Action.Move>()
        for (src in listOf(waste) + tableau) {
            val p = s[src]
            for (i in p.indices) {
                if (!canPick(s, src, i)) continue
                val count = p.size - i
                for (dst in foundations + tableau) {
                    if (dst.type == PileType.TABLEAU && s[dst].isEmpty() && src.type == PileType.TABLEAU && i == 0) continue
                    if (canDrop(s, src, count, dst)) out += Action.Move(src, count, dst)
                }
            }
        }
        return out
    }
}
