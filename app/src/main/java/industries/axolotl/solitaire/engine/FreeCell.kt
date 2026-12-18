package industries.axolotl.solitaire.engine

object FreeCellRules : Rules {
    override val kind = GameKind.FREECELL
    override val variantKey = "freecell"
    override val variantName = "FreeCell"

    /** The only Windows deals from 1 to 1,000,000 that cannot be won. */
    val UNWINNABLE = setOf(11982L, 146692L, 186216L, 455889L, 495505L, 512118L, 517776L, 781948L)

    private val cells = (0 until 4).map { PileId(PileType.CELL, it) }
    private val foundations = (0 until 4).map { PileId(PileType.FOUNDATION, it) }
    private val tableau = (0 until 8).map { PileId(PileType.TABLEAU, it) }

    /** Microsoft FreeCell deal, so game numbers match Windows and Freecell.net. */
    fun msDeal(gameNumber: Long): List<List<Card>> {
        var seed = gameNumber
        fun rnd(): Int {
            seed = (seed * 214013L + 2531011L) and 0x7fffffffL
            return (seed shr 16).toInt()
        }
        val cards = IntArray(52) { 51 - it }
        for (i in 0 until 52) {
            val j = 51 - rnd() % (52 - i)
            val t = cards[i]; cards[i] = cards[j]; cards[j] = t
        }
        val cols = List(8) { mutableListOf<Card>() }
        cards.forEachIndexed { i, c ->
            cols[i % 8] += Card(id = c, suit = Suit.entries[c % 4], rank = c / 4 + 1)
        }
        return cols
    }

    override fun deal(gameNumber: Long): GameState {
        val cols = msDeal(gameNumber)
        val piles = buildMap {
            cells.forEach { put(it, emptyList<Card>()) }
            foundations.forEach { put(it, emptyList<Card>()) }
            tableau.forEachIndexed { i, id -> put(id, cols[i]) }
        }
        return GameState(piles)
    }

    fun freeCells(s: GameState): Int = cells.count { s[it].isEmpty() }

    fun emptyColumns(s: GameState, excluding: PileId? = null): Int =
        tableau.count { it != excluding && s[it].isEmpty() }

    /** Largest run that can move in one go: (free cells + 1) x 2^(empty columns not counting the target). */
    fun maxMovable(s: GameState, to: PileId): Int {
        val empty = emptyColumns(s, excluding = to)
        return (freeCells(s) + 1) shl empty
    }

    override fun canPick(s: GameState, pile: PileId, index: Int): Boolean {
        val p = s[pile]
        if (index !in p.indices) return false
        return when (pile.type) {
            PileType.CELL -> index == 0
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
        return when (to.type) {
            PileType.CELL -> count == 1 && s[to].isEmpty()
            PileType.FOUNDATION -> count == 1 && fitsFoundation(s, first, to)
            PileType.TABLEAU -> {
                if (!alternatingRun(moving)) return false
                val top = s.top(to)
                val fits = top == null || (top.red != first.red && top.rank == first.rank + 1)
                fits && count <= maxMovable(s, to)
            }
            else -> false
        }
    }

    override fun canDeal(s: GameState) = false

    override fun apply(s: GameState, action: Action): GameState = when (action) {
        is Action.Move -> moveCards(s, action)
        Action.Deal, is Action.Pair -> s
    }

    override fun nextAutoMove(s: GameState, aggressive: Boolean): Action.Move? {
        for (src in cells + tableau) {
            val card = s.top(src) ?: continue
            if (!aggressive && !safeToAutoplay(s, card)) continue
            val dest = foundationFor(s, card) ?: continue
            return Action.Move(src, 1, dest)
        }
        return null
    }

    override fun tapMove(s: GameState, pile: PileId, index: Int): Action.Move? {
        if (!canPick(s, pile, index)) return null
        val count = s[pile].size - index
        // 1. Home, if it is a single card.
        if (count == 1) {
            val card = s[pile][index]
            foundationFor(s, card)?.let { return Action.Move(pile, 1, it) }
        }
        // 2. Onto a non-empty column.
        tableau.firstOrNull { it != pile && s[it].isNotEmpty() && canDrop(s, pile, count, it) }
            ?.let { return Action.Move(pile, count, it) }
        // 3. Into an empty column, unless it would just move a whole column into another empty one.
        if (!(pile.type == PileType.TABLEAU && index == 0)) {
            tableau.firstOrNull { it != pile && s[it].isEmpty() && canDrop(s, pile, count, it) }
                ?.let { return Action.Move(pile, count, it) }
        }
        // 4. A single tableau card into a free cell.
        if (count == 1 && pile.type == PileType.TABLEAU) {
            cells.firstOrNull { s[it].isEmpty() }?.let { return Action.Move(pile, 1, it) }
        }
        return null
    }

    override fun isWon(s: GameState) = foundations.sumOf { s[it].size } == 52

    override fun legalMoves(s: GameState): List<Action.Move> {
        val out = mutableListOf<Action.Move>()
        for (src in cells + tableau) {
            val p = s[src]
            for (i in p.indices) {
                if (!canPick(s, src, i)) continue
                val count = p.size - i
                for (dst in cells + foundations + tableau) {
                    if (dst.type == PileType.CELL && src.type == PileType.CELL) continue
                    if (canDrop(s, src, count, dst)) out += Action.Move(src, count, dst)
                }
            }
        }
        return out
    }
}
