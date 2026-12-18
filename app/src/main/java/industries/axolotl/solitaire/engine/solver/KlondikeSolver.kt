package industries.axolotl.solitaire.engine.solver

import industries.axolotl.solitaire.engine.Action
import industries.axolotl.solitaire.engine.GameState
import industries.axolotl.solitaire.engine.KlondikeRules
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.PileType

/**
 * Depth-first Klondike solver with full knowledge of the deal. It only has to find *a* win, so it
 * prunes hard; a deal it cannot crack within the node budget is treated as unwinnable. Its result
 * is a list of real game actions, which callers replay through [KlondikeRules] to confirm.
 */
class KlondikeSolver(private val rules: KlondikeRules, private val nodeLimit: Int = 250_000) {
    private val draw = rules.drawCount

    // Cards are ids: (rank - 1) * 4 + suit, suits C D H S.
    private val col = Array(7) { IntArray(52) }
    private val len = IntArray(7)
    private val down = IntArray(7)
    private val found = IntArray(4)
    private var talon = IntArray(24)
    private var tlen = 0
    private var w = 0
    private var home = 0

    private var nodes = 0
    private val seen = HashSet<Long>()
    private val path = ArrayList<SMove>()

    private sealed interface SMove {
        data class Tab(val from: Int, val count: Int, val to: Int) : SMove // to: 0..6 or HOME
        data class Talon(val card: Int, val to: Int) : SMove
        data class FromHome(val card: Int, val to: Int) : SMove
    }

    private class Abort : RuntimeException(null, null, false, false)

    fun solve(start: GameState): List<Action>? {
        load(start)
        nodes = 0
        seen.clear()
        path.clear()
        val ok = try {
            dfs()
        } catch (_: Abort) {
            false
        }
        return if (ok) toActions(start) else null
    }

    private fun load(s: GameState) {
        for (i in 0 until 7) {
            val p = s[PileId(PileType.TABLEAU, i)]
            len[i] = p.size
            down[i] = p.count { !it.faceUp }
            p.forEachIndexed { j, c -> col[i][j] = c.id }
        }
        found.fill(0)
        home = 0
        for (id in s.ids(PileType.FOUNDATION)) for (c in s[id]) {
            found[c.id % 4] = maxOf(found[c.id % 4], c.id / 4 + 1); home++
        }
        // Talon in draw order: the waste bottom-up, then the stock from its top.
        val waste = s[PileId(PileType.WASTE)].map { it.id }
        val stock = s[PileId(PileType.STOCK)].map { it.id }.reversed()
        val t = waste + stock
        talon = IntArray(t.size)
        t.forEachIndexed { i, c -> talon[i] = c }
        tlen = t.size
        w = waste.size
    }

    private fun rank(c: Int) = c / 4 + 1
    private fun suit(c: Int) = c % 4
    private fun red(c: Int) = c % 4 == 1 || c % 4 == 2
    private fun fitsOn(c: Int, under: Int) = red(c) != red(under) && rank(under) == rank(c) + 1
    private fun fitsHome(c: Int) = found[suit(c)] == rank(c) - 1

    private fun safeHome(c: Int): Boolean {
        if (!fitsHome(c)) return false
        val r = rank(c)
        if (r <= 2) return true
        return if (red(c)) found[0] >= r - 1 && found[3] >= r - 1 else found[1] >= r - 1 && found[2] >= r - 1
    }

    private fun mix(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun key(): Long {
        var h = 0L
        for (i in 0 until 7) {
            var ch = down[i].toLong() * 977
            for (j in 0 until len[i]) ch = ch * 131 + col[i][j] + 1
            h += mix(ch + len[i])
        }
        var th = 0L
        for (j in 0 until tlen) th = th * 53 + talon[j] + 1
        return h * 31 + mix(th * 61 + w)
    }

    /** Talon positions whose card can be brought to the top of the waste. */
    private fun reachable(): IntArray {
        val out = ArrayList<Int>()
        if (w > 0) out += w
        var p = w
        while (p < tlen) { p = minOf(p + draw, tlen); if (p !in out) out += p }
        p = 0
        while (p < tlen) { p = minOf(p + draw, tlen); if (p !in out) out += p }
        return out.toIntArray()
    }

    private fun dfs(): Boolean {
        if (home == 52) return true
        if (++nodes > nodeLimit) throw Abort()
        if (!seen.add(key())) return false

        // Forced: anything that is safe to send home goes home, without branching.
        for (i in 0 until 7) {
            if (len[i] > down[i] && safeHome(col[i][len[i] - 1])) {
                return tryMove(SMove.Tab(i, 1, HOME))
            }
        }
        // Taking a card out of the talon changes how later draws fall, so this is only forced when drawing one.
        if (draw == 1) for (p in reachable()) if (safeHome(talon[p - 1])) return tryMove(SMove.Talon(talon[p - 1], HOME))

        val moves = ArrayList<SMove>(24)
        // 1. Home moves.
        for (i in 0 until 7) if (len[i] > down[i] && fitsHome(col[i][len[i] - 1])) moves += SMove.Tab(i, 1, HOME)
        val reach = reachable()
        for (p in reach) if (fitsHome(talon[p - 1])) moves += SMove.Talon(talon[p - 1], HOME)
        // 2. Whole face-up runs that uncover a face-down card, most face-down cards first.
        val order = (0 until 7).sortedByDescending { down[it] }
        for (i in order) {
            if (len[i] == down[i] || down[i] == 0) continue
            val base = col[i][down[i]]
            for (j in 0 until 7) {
                if (j == i) continue
                if (if (len[j] == 0) rank(base) == 13 else fitsOn(base, col[j][len[j] - 1])) {
                    moves += SMove.Tab(i, len[i] - down[i], j); if (len[j] == 0) break
                }
            }
        }
        // 3. Talon cards onto the tableau.
        for (p in reach) {
            val c = talon[p - 1]
            for (j in 0 until 7) {
                if (if (len[j] == 0) rank(c) == 13 else fitsOn(c, col[j][len[j] - 1])) {
                    moves += SMove.Talon(c, j); if (len[j] == 0) break
                }
            }
        }
        // 4. Part of a run: first where the uncovered card can go home, then any other split.
        val later = ArrayList<SMove>()
        for (i in 0 until 7) {
            for (k in down[i] + 1 until len[i]) {
                val c = col[i][k]
                val useful = fitsHome(col[i][k - 1])
                for (j in 0 until 7) {
                    if (j != i && len[j] > 0 && fitsOn(c, col[j][len[j] - 1])) {
                        if (useful) moves += SMove.Tab(i, len[i] - k, j) else later += SMove.Tab(i, len[i] - k, j)
                    }
                }
            }
        }
        // 5. Empty a column by moving a non-king run, if a king is waiting for the space.
        val kingWaiting = (0 until 7).any { i -> len[i] > down[i] && down[i] > 0 && rank(col[i][down[i]]) == 13 } ||
            reach.any { rank(talon[it - 1]) == 13 }
        if (kingWaiting) {
            for (i in 0 until 7) {
                if (down[i] != 0 || len[i] == 0 || rank(col[i][0]) == 13) continue
                for (j in 0 until 7) {
                    if (j != i && len[j] > 0 && fitsOn(col[i][0], col[j][len[j] - 1])) moves += SMove.Tab(i, len[i], j)
                }
            }
        }
        moves += later
        // 6. Bring a card back down from home to give something a place to go.
        for (su in 0 until 4) {
            val r = found[su]
            if (r < 3) continue
            val c = (r - 1) * 4 + su
            for (j in 0 until 7) if (len[j] > 0 && len[j] > down[j] && fitsOn(c, col[j][len[j] - 1])) moves += SMove.FromHome(c, j)
        }
        for (m in moves) if (tryMove(m)) return true
        return false
    }

    private fun tryMove(m: SMove): Boolean {
        val undo = doMove(m)
        path += m
        if (dfs()) return true
        path.removeAt(path.size - 1)
        undoMove(m, undo)
        return false
    }

    /** Returns what undo needs: for tableau moves whether a card flipped; for talon moves the old w and index. */
    private fun doMove(m: SMove): Int = when (m) {
        is SMove.Tab -> {
            val n = m.count
            val start = len[m.from] - n
            val c = col[m.from][start]
            if (m.to == HOME) {
                found[suit(c)]++; home++
            } else {
                for (k in 0 until n) col[m.to][len[m.to] + k] = col[m.from][start + k]
                len[m.to] += n
            }
            len[m.from] = start
            // Deeper moves may reuse the vacated slots, so remember the card for undo.
            val flipped = if (len[m.from] > 0 && len[m.from] == down[m.from]) { down[m.from]--; 1 } else 0
            c * 2 + flipped
        }
        is SMove.Talon -> {
            val idx = (0 until tlen).first { talon[it] == m.card }
            val oldW = w
            for (k in idx until tlen - 1) talon[k] = talon[k + 1]
            tlen--
            w = idx
            if (m.to == HOME) { found[suit(m.card)]++; home++ } else { col[m.to][len[m.to]++] = m.card }
            oldW * 64 + idx
        }
        is SMove.FromHome -> {
            found[suit(m.card)]--; home--
            col[m.to][len[m.to]++] = m.card
            0
        }
    }

    private fun undoMove(m: SMove, u: Int) {
        when (m) {
            is SMove.Tab -> {
                if (u % 2 == 1) down[m.from]++
                val n = m.count
                if (m.to == HOME) {
                    val c = u / 2
                    col[m.from][len[m.from]] = c
                    found[suit(c)]--; home--
                } else {
                    len[m.to] -= n
                    for (k in 0 until n) col[m.from][len[m.from] + k] = col[m.to][len[m.to] + k]
                }
                len[m.from] += n
            }
            is SMove.Talon -> {
                val idx = u % 64
                if (m.to == HOME) { found[suit(m.card)]--; home-- } else len[m.to]--
                for (k in tlen downTo idx + 1) talon[k] = talon[k - 1]
                talon[idx] = m.card
                tlen++
                w = u / 64
            }
            is SMove.FromHome -> {
                len[m.to]--
                found[suit(m.card)]++; home++
            }
        }
    }

    /** Turn the solver's moves into real actions, dealing through the stock as needed. */
    private fun toActions(start: GameState): List<Action>? {
        val out = ArrayList<Action>()
        var s = start
        val wasteId = PileId(PileType.WASTE)
        fun act(a: Action): Boolean {
            if (!rules.isLegal(s, a)) return false
            s = rules.apply(s, a); out += a; return true
        }
        fun homeFor(c: Int, from: PileId): PileId? =
            s.ids(PileType.FOUNDATION).firstOrNull { rules.canDrop(s, from, 1, it) && s[from].lastOrNull()?.id == c }
        for (m in path) {
            when (m) {
                is SMove.Tab -> {
                    val from = PileId(PileType.TABLEAU, m.from)
                    val to = if (m.to == HOME) homeFor(s[from].last().id, from) ?: return null else PileId(PileType.TABLEAU, m.to)
                    if (!act(Action.Move(from, m.count, to))) return null
                }
                is SMove.Talon -> {
                    var guard = 0
                    while (s[wasteId].lastOrNull()?.id != m.card) {
                        if (++guard > 200 || !act(Action.Deal)) return null
                    }
                    val to = if (m.to == HOME) homeFor(m.card, wasteId) ?: return null else PileId(PileType.TABLEAU, m.to)
                    if (!act(Action.Move(wasteId, 1, to))) return null
                }
                is SMove.FromHome -> {
                    val from = s.ids(PileType.FOUNDATION).firstOrNull { s[it].lastOrNull()?.id == m.card } ?: return null
                    if (!act(Action.Move(from, 1, PileId(PileType.TABLEAU, m.to)))) return null
                }
            }
        }
        return out
    }

    companion object {
        private const val HOME = 99
    }
}
