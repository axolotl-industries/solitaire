package industries.axolotl.solitaire.engine

class SpiderRules(val suits: Int) : Rules {
    init {
        require(suits == 1 || suits == 2 || suits == 4)
    }

    override val kind = GameKind.SPIDER
    override val variantKey = "spider$suits"
    override val variantName = "Spider, $suits suit" + if (suits > 1) "s" else ""

    private val stock = PileId(PileType.STOCK)
    private val foundations = (0 until 8).map { PileId(PileType.FOUNDATION, it) }
    private val tableau = (0 until 10).map { PileId(PileType.TABLEAU, it) }

    private val suitOrder: List<Suit> = when (suits) {
        1 -> listOf(Suit.SPADES)
        2 -> listOf(Suit.SPADES, Suit.HEARTS)
        else -> listOf(Suit.SPADES, Suit.HEARTS, Suit.CLUBS, Suit.DIAMONDS)
    }

    override fun deal(gameNumber: Long): GameState {
        val deck = (0 until 8).flatMap { d ->
            val suit = suitOrder[d % suitOrder.size]
            (1..13).map { rank -> Card(d * 13 + rank - 1, suit, rank, faceUp = false) }
        }
        val cards = shuffled(deck, gameNumber).toMutableList()
        val piles = mutableMapOf<PileId, List<Card>>()
        tableau.forEachIndexed { i, id ->
            val n = if (i < 4) 6 else 5
            val col = List(n) { cards.removeAt(cards.size - 1) }
            piles[id] = col.mapIndexed { j, c -> c.withFace(j == n - 1) }
        }
        piles[stock] = cards
        foundations.forEach { piles[it] = emptyList() }
        return GameState(piles)
    }

    override fun canPick(s: GameState, pile: PileId, index: Int): Boolean {
        val p = s[pile]
        if (pile.type != PileType.TABLEAU || index !in p.indices) return false
        return suitedRun(p.subList(index, p.size))
    }

    override fun canDrop(s: GameState, from: PileId, count: Int, to: PileId): Boolean {
        if (from == to || count <= 0 || to.type != PileType.TABLEAU) return false
        val src = s[from]
        if (count > src.size) return false
        val moving = src.takeLast(count)
        if (!suitedRun(moving)) return false
        val top = s.top(to) ?: return true
        return top.faceUp && top.rank == moving.first().rank + 1
    }

    /** Windows rule: no dealing while any column is empty. */
    override fun canDeal(s: GameState) = s[stock].isNotEmpty() && tableau.none { s[it].isEmpty() }

    override fun apply(s: GameState, action: Action): GameState = when (action) {
        is Action.Move -> {
            var t = flipTop(moveCards(s, action), action.from)
            t = collect(t, action.to)
            t
        }
        is Action.Pair -> s
        Action.Deal -> {
            var t = s
            for (id in tableau) {
                val st = t[stock]
                if (st.isEmpty()) break
                t = t.with(stock to st.dropLast(1), id to t[id] + st.last().withFace(true))
            }
            for (id in tableau) t = collect(t, id)
            t
        }
    }

    /** Send a completed king-to-ace run of one suit home. */
    private fun collect(s: GameState, id: PileId): GameState {
        val p = s[id]
        if (p.size < 13) return s
        val run = p.takeLast(13)
        if (run.first().rank != 13 || !suitedRun(run)) return s
        val dest = foundations.firstOrNull { s[it].isEmpty() } ?: return s
        // Stored king on top, so the completed pile shows its king like Windows does.
        return flipTop(s.with(id to p.dropLast(13), dest to run.reversed()), id)
    }

    override fun nextAutoMove(s: GameState, aggressive: Boolean): Action.Move? = null

    override fun tapMove(s: GameState, pile: PileId, index: Int): Action.Move? {
        if (!canPick(s, pile, index)) return null
        val count = s[pile].size - index
        val first = s[pile][index]
        val targets = tableau.filter { it != pile && canDrop(s, pile, count, it) }
        // Prefer building in suit, then any fitting card, then an empty column.
        targets.firstOrNull { s.top(it)?.suit == first.suit }?.let { return Action.Move(pile, count, it) }
        targets.firstOrNull { s[it].isNotEmpty() }?.let { return Action.Move(pile, count, it) }
        if (index > 0) targets.firstOrNull { s[it].isEmpty() }?.let { return Action.Move(pile, count, it) }
        return null
    }

    override fun isWon(s: GameState) = foundations.all { s[it].size == 13 }

    override fun legalMoves(s: GameState): List<Action.Move> {
        val out = mutableListOf<Action.Move>()
        for (src in tableau) {
            val p = s[src]
            for (i in p.indices) {
                if (!canPick(s, src, i)) continue
                for (dst in tableau) {
                    if (s[dst].isEmpty() && i == 0) continue
                    if (canDrop(s, src, p.size - i, dst)) out += Action.Move(src, p.size - i, dst)
                }
            }
        }
        return out
    }
}
