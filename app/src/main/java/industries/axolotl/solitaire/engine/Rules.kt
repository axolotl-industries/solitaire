package industries.axolotl.solitaire.engine

/** The rules of one game variant. All functions are pure. */
interface Rules {
    val kind: GameKind

    /** Key used for statistics, e.g. "klondike3" or "spider2". */
    val variantKey: String

    /** Human-readable variant name, e.g. "Klondike, draw 3". */
    val variantName: String

    fun deal(gameNumber: Long): GameState

    /** Can the player pick up the cards of [pile] from [index] to the top? */
    fun canPick(s: GameState, pile: PileId, index: Int): Boolean

    /** Can the top [count] cards of [from] go onto [to]? */
    fun canDrop(s: GameState, from: PileId, count: Int, to: PileId): Boolean

    fun canDeal(s: GameState): Boolean

    /** Apply a legal action, including any automatic consequences (flipping exposed cards, removing completed Spider runs). */
    fun apply(s: GameState, action: Action): GameState

    /** The next automatic move to the foundations, if any. [aggressive] allows any legal move home rather than only safe ones. */
    fun nextAutoMove(s: GameState, aggressive: Boolean): Action.Move?

    /** Whether autoplay should run without the "safe" restriction, e.g. once a Klondike game is fully exposed. */
    fun canAutoComplete(s: GameState): Boolean = false

    /** The best move for a tap on the card at [index] of [pile], or null if there is nothing sensible to do. */
    fun tapMove(s: GameState, pile: PileId, index: Int): Action?

    fun isWon(s: GameState): Boolean

    /** Every legal move, used to detect a stuck game. Stock deals are not included. */
    fun legalMoves(s: GameState): List<Action>

    fun isLegal(s: GameState, action: Action): Boolean = when (action) {
        is Action.Move -> {
            val index = s[action.from].size - action.count
            canPick(s, action.from, index) && canDrop(s, action.from, action.count, action.to)
        }
        Action.Deal -> canDeal(s)
        is Action.Pair -> false
    }

    /** No legal move at all, not even a deal. */
    fun noMoves(s: GameState): Boolean = !canDeal(s) && legalMoves(s).isEmpty()
}

enum class Outlook { OPEN, NO_MOVES, NO_PROGRESS }

/**
 * Whether the game can still go anywhere. Explores every position reachable from [s] (up to
 * [limit]); if that set is closed and none of it gets another card home, the remaining moves only
 * shuffle cards back and forth and the game is lost.
 */
fun outlook(rules: Rules, s: GameState, limit: Int = 1500): Outlook {
    if (rules.isWon(s)) return Outlook.OPEN
    if (rules.noMoves(s)) return Outlook.NO_MOVES
    val home = s.homeCount()
    val seen = HashSet<String>()
    val queue = ArrayDeque<GameState>()
    seen += s.canonicalKey()
    queue += s
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        val actions: List<Action> = rules.legalMoves(cur) + if (rules.canDeal(cur)) listOf(Action.Deal) else emptyList()
        for (a in actions) {
            val next = rules.apply(cur, a)
            if (next.homeCount() > home || rules.isWon(next)) return Outlook.OPEN
            if (seen.add(next.canonicalKey())) {
                if (seen.size > limit) return Outlook.OPEN
                queue += next
            }
        }
    }
    return Outlook.NO_PROGRESS
}

internal fun alternatingRun(cards: List<Card>): Boolean {
    for (i in 1 until cards.size) {
        val a = cards[i - 1]
        val b = cards[i]
        if (!a.faceUp || !b.faceUp || a.red == b.red || a.rank != b.rank + 1) return false
    }
    return cards.all { it.faceUp }
}

internal fun suitedRun(cards: List<Card>): Boolean {
    for (i in 1 until cards.size) {
        val a = cards[i - 1]
        val b = cards[i]
        if (!a.faceUp || !b.faceUp || a.suit != b.suit || a.rank != b.rank + 1) return false
    }
    return cards.all { it.faceUp }
}

/** The foundation pile a single card can go to, or null. */
internal fun foundationFor(s: GameState, card: Card): PileId? {
    val fids = s.ids(PileType.FOUNDATION)
    if (card.rank == 1) {
        // Prefer the foundation conventionally used for this suit if it is empty, so suits settle in a stable order.
        val preferred = fids.getOrNull(card.suit.ordinal)
        if (preferred != null && s[preferred].isEmpty()) return preferred
        return fids.firstOrNull { s[it].isEmpty() }
    }
    return fids.firstOrNull { id ->
        val top = s.top(id)
        top != null && top.suit == card.suit && top.rank == card.rank - 1
    }
}

internal fun fitsFoundation(s: GameState, card: Card, to: PileId): Boolean {
    val top = s.top(to)
    return if (top == null) card.rank == 1 else top.suit == card.suit && top.rank == card.rank - 1
}

/**
 * The Windows / Freecell.net "safe autoplay" rule: a card goes home on its own only when no card
 * still in play could need it. Aces and twos always qualify; otherwise both suits of the opposite
 * colour must already be home up to one rank below.
 */
internal fun safeToAutoplay(s: GameState, card: Card): Boolean {
    if (card.rank <= 2) return true
    return Suit.entries.filter { it.red != card.red }.all { s.foundationRank(it) >= card.rank - 1 }
}

/** Plain move of the top [count] cards, flipping nothing. */
internal fun moveCards(s: GameState, m: Action.Move): GameState {
    val src = s[m.from]
    val moving = src.takeLast(m.count)
    return s.with(m.from to src.dropLast(m.count), m.to to s[m.to] + moving)
}

internal fun flipTop(s: GameState, id: PileId): GameState {
    val p = s[id]
    val top = p.lastOrNull() ?: return s
    if (top.faceUp) return s
    return s.with(id to p.dropLast(1) + top.withFace(true))
}

internal fun shuffled(cards: List<Card>, gameNumber: Long): List<Card> {
    // java.util.Random is fully specified, so a game number gives the same deal on every device.
    val rnd = java.util.Random(gameNumber * 7919L + 104729L)
    val a = cards.toMutableList()
    for (i in a.size - 1 downTo 1) {
        val j = rnd.nextInt(i + 1)
        val t = a[i]; a[i] = a[j]; a[j] = t
    }
    return a
}

fun rulesFor(kind: GameKind, klondikeDraw: Int, spiderSuits: Int, pyramidDraw: Int): Rules = when (kind) {
    GameKind.FREECELL -> FreeCellRules
    GameKind.KLONDIKE -> KlondikeRules(klondikeDraw)
    GameKind.SPIDER -> SpiderRules(spiderSuits)
    GameKind.PYRAMID -> PyramidRules(pyramidDraw)
}
