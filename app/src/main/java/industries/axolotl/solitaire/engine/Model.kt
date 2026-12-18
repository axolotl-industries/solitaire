package industries.axolotl.solitaire.engine

enum class Suit(val code: Char, val red: Boolean) {
    CLUBS('C', false),
    DIAMONDS('D', true),
    HEARTS('H', true),
    SPADES('S', false);

    companion object {
        fun fromCode(c: Char): Suit = entries.first { it.code == c }
    }
}

/** A playing card. [id] is unique within a game and is used to track the card on screen. */
data class Card(val id: Int, val suit: Suit, val rank: Int, val faceUp: Boolean = true) {
    val red: Boolean get() = suit.red
    val code: String get() = rankCode(rank) + suit.code

    fun withFace(up: Boolean): Card = if (up == faceUp) this else copy(faceUp = up)

    override fun toString(): String = if (faceUp) code else "[$code]"

    companion object {
        fun rankCode(rank: Int): String = when (rank) {
            1 -> "A"; 11 -> "J"; 12 -> "Q"; 13 -> "K"; else -> rank.toString()
        }
    }
}

enum class PileType { STOCK, WASTE, FOUNDATION, CELL, TABLEAU, PYRAMID }

data class PileId(val type: PileType, val index: Int = 0) {
    override fun toString(): String = "${type.name.lowercase()}$index"
}

/** Immutable snapshot of a game. Each pile is listed bottom first, so the last card is the top. */
data class GameState(val piles: Map<PileId, List<Card>>, val redeals: Int = 0) {
    operator fun get(id: PileId): List<Card> = piles[id] ?: emptyList()

    fun top(id: PileId): Card? = this[id].lastOrNull()

    fun ids(type: PileType): List<PileId> = piles.keys.filter { it.type == type }.sortedBy { it.index }

    fun with(vararg changes: Pair<PileId, List<Card>>): GameState {
        val m = piles.toMutableMap()
        for ((k, v) in changes) m[k] = v
        return GameState(m, redeals)
    }

    /** Highest rank of [suit] on the foundations, or 0 if none is home yet. */
    fun foundationRank(suit: Suit): Int =
        ids(PileType.FOUNDATION).maxOfOrNull { id ->
            this[id].lastOrNull()?.takeIf { it.suit == suit }?.rank ?: 0
        } ?: 0

    /** Number of cards sent off the table so far. */
    fun homeCount(): Int = ids(PileType.FOUNDATION).sumOf { this[it].size }

    /**
     * A key that is equal for positions that play identically: which free cell or foundation slot
     * holds a card does not matter.
     */
    fun canonicalKey(): String {
        val sb = StringBuilder()
        for (type in PileType.entries) {
            val ps = ids(type).map { id -> this[id].joinToString(",") { "${it.id}${if (it.faceUp) 'u' else 'd'}" } }
            val ordered = if (type == PileType.CELL || type == PileType.FOUNDATION) ps.sorted() else ps
            sb.append(type.ordinal).append(':').append(ordered.joinToString("/")).append(';')
        }
        return sb.append('R').append(redeals).toString()
    }

    fun encode(): String = "R=$redeals;" + piles.entries
        .sortedWith(compareBy({ it.key.type.ordinal }, { it.key.index }))
        .joinToString(";") { (id, cards) ->
            id.type.name + ":" + id.index + "=" +
                cards.joinToString(",") { "${it.id}.${it.suit.code}.${it.rank}.${if (it.faceUp) 'u' else 'd'}" }
        }

    companion object {
        fun decode(s: String): GameState {
            var redeals = 0
            val entries = s.split(';').filter { it.isNotBlank() }.filter { e ->
                if (e.startsWith("R=")) { redeals = e.substring(2).toInt(); false } else true
            }
            val piles = entries.associate { entry ->
                val (head, body) = entry.split('=', limit = 2)
                val (type, idx) = head.split(':')
                val cards = if (body.isEmpty()) emptyList() else body.split(',').map { c ->
                    val p = c.split('.')
                    Card(p[0].toInt(), Suit.fromCode(p[1][0]), p[2].toInt(), p[3] == "u")
                }
                PileId(PileType.valueOf(type), idx.toInt()) to cards
            }
            return GameState(piles, redeals)
        }
    }
}

sealed interface Action {
    /** Move the top [count] cards of [from] onto [to]. */
    data class Move(val from: PileId, val count: Int, val to: PileId) : Action

    /** Tap on the stock: draw (Klondike, Pyramid), deal a row (Spider) or recycle the waste. */
    data object Deal : Action

    /** Pyramid: discard two cards totalling 13, or a king on its own when [b] is null. */
    data class Pair(val a: PileId, val b: PileId?) : Action
}

enum class GameKind(val title: String) {
    FREECELL("FreeCell"),
    KLONDIKE("Klondike"),
    SPIDER("Spider"),
    PYRAMID("Pyramid"),
}
