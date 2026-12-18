package industries.axolotl.solitaire.engine.solver

import industries.axolotl.solitaire.engine.Action
import industries.axolotl.solitaire.engine.GameState
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.PileType
import industries.axolotl.solitaire.engine.SpiderRules

/**
 * Budgeted depth-first Spider solver. Moves only whole same-suit runs (splitting one never helps
 * in a position this solver can reach), tries building in suit first, and deals only after the
 * moves in hand are exhausted. Its result is a list of real actions for [SpiderRules] to replay.
 */
class SpiderSolver(private val rules: SpiderRules, private val nodeLimit: Int = 300_000) {
    // Card code: suit * 13 + rank - 1. Duplicate cards share a code, which helps the memo.
    private val col = Array(10) { IntArray(104) }
    private val len = IntArray(10)
    private val down = IntArray(10)
    private val stock = IntArray(50)
    private var stockLen = 0
    private var done = 0
    private var nodes = 0
    private val seen = HashSet<Long>()
    private val path = ArrayList<Action>()

    private class Abort : RuntimeException(null, null, false, false)

    private fun rank(c: Int) = c % 13 + 1
    private fun suit(c: Int) = c / 13

    fun solve(start: GameState): List<Action>? {
        for (i in 0 until 10) {
            val p = start[PileId(PileType.TABLEAU, i)]
            len[i] = p.size
            down[i] = p.count { !it.faceUp }
            p.forEachIndexed { j, c -> col[i][j] = c.suit.ordinal * 13 + c.rank - 1 }
        }
        val st = start[PileId(PileType.STOCK)]
        stockLen = st.size
        st.forEachIndexed { j, c -> stock[j] = c.suit.ordinal * 13 + c.rank - 1 }
        done = start.ids(PileType.FOUNDATION).count { start[it].isNotEmpty() }
        nodes = 0; seen.clear(); path.clear()
        val ok = try {
            dfs()
        } catch (_: Abort) {
            false
        }
        return if (ok) path.toList() else null
    }

    /** Index where the movable same-suit run at the top of column [i] starts. */
    private fun runStart(i: Int): Int {
        var k = len[i] - 1
        while (k > down[i] && suit(col[i][k - 1]) == suit(col[i][k]) && rank(col[i][k - 1]) == rank(col[i][k]) + 1) k--
        return k
    }

    private fun mix(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun key(): Long {
        var h = 0L
        for (i in 0 until 10) {
            var ch = down[i].toLong() * 977
            for (j in 0 until len[i]) ch = ch * 109 + col[i][j] + 1
            h += mix(ch + len[i])
        }
        return h * 31 + stockLen
    }

    private fun dfs(): Boolean {
        if (done == 8) return true
        if (++nodes > nodeLimit) throw Abort()
        if (!seen.add(key())) return false

        // Score every whole-run move; better ones first.
        val cand = ArrayList<Long>(40) // score << 16 | from << 8 | to
        var empties = 0
        for (j in 0 until 10) if (len[j] == 0) empties++
        for (i in 0 until 10) {
            if (len[i] == 0) continue
            val s0 = runStart(i)
            val c = col[i][s0]
            val reveals = s0 == down[i] && down[i] > 0
            val empties1 = s0 == 0

            for (j in 0 until 10) {
                if (j == i) continue
                var score: Int
                if (len[j] == 0) {
                    if (empties1) continue // column to empty column: pointless
                    score = if (reveals) 30 else 5
                } else {
                    val t = col[j][len[j] - 1]
                    if (rank(t) != rank(c) + 1) continue
                    val inSuit = suit(t) == suit(c)
                    // Leaving a card the run was already sitting on in suit gains nothing.
                    val wasInSuit = s0 > down[i] && suit(col[i][s0 - 1]) == suit(c) && rank(col[i][s0 - 1]) == rank(c) + 1
                    if (!inSuit && s0 > down[i] && rank(col[i][s0 - 1]) == rank(c) + 1) continue
                    score = (if (inSuit) 100 else 20) + (if (reveals) 50 else 0) + (if (empties1) 40 else 0) + (if (wasInSuit) -200 else 0)
                    score += len[i] - s0 // longer runs first
                }
                cand += (score.toLong() shl 16) or (i.toLong() shl 8) or j.toLong()
            }
        }
        cand.sortDescending()
        for (m in cand) {
            val i = ((m shr 8) and 0xff).toInt()
            val j = (m and 0xff).toInt()
            val s0 = runStart(i)
            val n = len[i] - s0
            path += Action.Move(PileId(PileType.TABLEAU, i), n, PileId(PileType.TABLEAU, j))
            val u = moveRun(i, j, n)
            if (dfs()) return true
            unmoveRun(i, j, n, u)
            path.removeAt(path.size - 1)
        }
        if (stockLen > 0 && empties == 0) {
            path += Action.Deal
            val u = dealRow()
            if (dfs()) return true
            undealRow(u)
            path.removeAt(path.size - 1)
        }
        return false
    }

    /** Undo record: bit 0 the source flipped, higher bits the [collect] result for the target. */
    private fun moveRun(i: Int, j: Int, n: Int): Int {
        val start = len[i] - n
        for (k in 0 until n) col[j][len[j] + k] = col[i][start + k]
        len[j] += n
        len[i] = start
        var u = 0
        if (len[i] > 0 && len[i] == down[i]) { down[i]--; u = 1 }
        u = u or (collect(j) shl 1)
        return u
    }

    private fun unmoveRun(i: Int, j: Int, n: Int, u: Int) {
        uncollect(j, u shr 1)
        if (u and 1 == 1) down[i]++
        len[j] -= n
        for (k in 0 until n) col[i][len[i] + k] = col[j][len[j] + k]
        len[i] += n
    }

    /**
     * Remove a finished king-to-ace run from the top of [j]. Returns 0 if none, else
     * (suit shl 2) or (1 removed | 2 removed and flipped), so undo can rebuild the run even if
     * deeper moves reuse the vacated slots.
     */
    private fun collect(j: Int): Int {
        if (len[j] - down[j] < 13) return 0
        val top = col[j][len[j] - 1]
        if (rank(top) != 1) return 0
        val s = suit(top)
        for (k in 0 until 13) {
            val c = col[j][len[j] - 1 - k]
            if (suit(c) != s || rank(c) != k + 1) return 0
        }
        len[j] -= 13
        done++
        if (len[j] > 0 && len[j] == down[j]) { down[j]--; return (s shl 2) or 2 }
        return (s shl 2) or 1
    }

    private fun uncollect(j: Int, r: Int) {
        if (r == 0) return
        if (r and 3 == 2) down[j]++
        val s = r shr 2
        for (k in 0 until 13) col[j][len[j] + k] = s * 13 + (12 - k)
        len[j] += 13
        done--
    }

    private fun dealRow(): Long {
        var u = 0L
        for (i in 0 until 10) {
            stockLen--
            col[i][len[i]++] = stock[stockLen]
        }
        for (i in 0 until 10) u = u or (collect(i).toLong() shl (4 * i))
        return u
    }

    private fun undealRow(u: Long) {
        for (i in 9 downTo 0) uncollect(i, ((u shr (4 * i)) and 15).toInt())
        for (i in 9 downTo 0) {
            len[i]--
            stock[stockLen] = col[i][len[i]]
            stockLen++
        }
    }
}
