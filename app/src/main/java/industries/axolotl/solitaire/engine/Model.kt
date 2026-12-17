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

enum class PileType { STOCK, WASTE, FOUNDATION, CELL, TABLEAU }

data class PileId(val type: PileType, val index: Int = 0) {
    override fun toString(): String = "${type.name.lowercase()}$index"
}

/** Immutable snapshot of a game. Each pile is listed bottom first, so the last card is the top. */
data class GameState(val piles: Map<PileId, List<Card>>) {
    operator fun get(id: PileId): List<Card> = piles[id] ?: emptyList()

    fun top(id: PileId): Card? = this[id].lastOrNull()

    fun ids(type: PileType): List<PileId> = piles.keys.filter { it.type == type }.sortedBy { it.index }

    fun with(vararg changes: Pair<PileId, List<Card>>): GameState {
        val m = piles.toMutableMap()
        for ((k, v) in changes) m[k] = v
        return GameState(m)
    }

    /** Highest rank of [suit] on the foundations, or 0 if none is home yet. */
    fun foundationRank(suit: Suit): Int =
        ids(PileType.FOUNDATION).maxOfOrNull { id ->
            this[id].lastOrNull()?.takeIf { it.suit == suit }?.rank ?: 0
        } ?: 0

    fun encode(): String = piles.entries
        .sortedWith(compareBy({ it.key.type.ordinal }, { it.key.index }))
        .joinToString(";") { (id, cards) ->
            id.type.name + ":" + id.index + "=" +
                cards.joinToString(",") { "${it.id}.${it.suit.code}.${it.rank}.${if (it.faceUp) 'u' else 'd'}" }
        }

    companion object {
        fun decode(s: String): GameState {
            val piles = s.split(';').filter { it.isNotBlank() }.associate { entry ->
                val (head, body) = entry.split('=', limit = 2)
                val (type, idx) = head.split(':')
                val cards = if (body.isEmpty()) emptyList() else body.split(',').map { c ->
                    val p = c.split('.')
                    Card(p[0].toInt(), Suit.fromCode(p[1][0]), p[2].toInt(), p[3] == "u")
                }
                PileId(PileType.valueOf(type), idx.toInt()) to cards
            }
            return GameState(piles)
        }
    }
}

sealed interface Action {
    /** Move the top [count] cards of [from] onto [to]. */
    data class Move(val from: PileId, val count: Int, val to: PileId) : Action

    /** Tap on the stock: draw (Klondike), deal a row (Spider) or recycle the waste. */
    data object Deal : Action
}

enum class GameKind(val title: String) {
    FREECELL("FreeCell"),
    KLONDIKE("Klondike"),
    SPIDER("Spider"),
}
