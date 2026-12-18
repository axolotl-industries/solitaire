package industries.axolotl.solitaire.engine.solver

import industries.axolotl.solitaire.engine.Action
import industries.axolotl.solitaire.engine.GameState
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.PileType
import industries.axolotl.solitaire.engine.PyramidRules

/** Exhaustive (budgeted) Pyramid solver. Returns real actions for [PyramidRules] to replay. */
class PyramidSolver(private val rules: PyramidRules, private val nodeLimit: Int = 400_000) {
    private val draw = rules.drawCount
    private val rank = IntArray(28)
    private val trank = IntArray(24)
    private var tcount = 0
    private val seen = HashSet<Long>()
    private var nodes = 0
    private val path = ArrayList<Action>()

    private class Abort : RuntimeException(null, null, false, false)

    // children[i] = index of the left card overlapping i, or -1 on the bottom row.
    private val left = IntArray(28) { i ->
        val (r, c) = PyramidRules.rowCol(i)
        if (r == PyramidRules.ROWS - 1) -1 else PyramidRules.indexOf(r + 1, c)
    }

    fun solve(start: GameState): List<Action>? {
        // Only fresh deals: whole pyramid, everything in the stock.
        if (start[PileId(PileType.WASTE)].isNotEmpty() || start.redeals != 0) return null
        for (i in 0 until 28) rank[i] = start[PileId(PileType.PYRAMID, i)].single().rank
        val stock = start[PileId(PileType.STOCK)].reversed()
        tcount = stock.size
        stock.forEachIndexed { i, c -> trank[i] = c.rank }
        seen.clear(); nodes = 0; path.clear()
        val ok = try {
            dfs((1L shl 28) - 1, (1L shl tcount) - 1, 0, 0)
        } catch (_: Abort) {
            false
        }
        return if (ok) path.toList() else null
    }

    private fun exposed(mask: Long, i: Int): Boolean {
        if (mask and (1L shl i) == 0L) return false
        val l = left[i]
        return l < 0 || (mask and (3L shl l)) == 0L
    }

    /** Talon card at waste position w (1-based count of waste cards), as an index into trank. */
    private fun wasteTop(tmask: Long, w: Int): Int {
        if (w == 0) return -1
        var seenCount = 0
        for (k in 0 until tcount) if (tmask and (1L shl k) != 0L) { seenCount++; if (seenCount == w) return k }
        return -1
    }

    private fun remaining(tmask: Long) = java.lang.Long.bitCount(tmask)

    private fun dfs(mask: Long, tmask: Long, w: Int, redeals: Int): Boolean {
        if (mask == 0L) return true
        if (++nodes > nodeLimit) throw Abort()
        val key = mask or (tmask shl 28) xor (w.toLong() shl 52) xor (redeals.toLong() shl 58)
        if (!seen.add(key)) return false
        val waste = PileId(PileType.WASTE)

        // A free king always goes: nothing else could use it.
        for (i in 0 until 28) if (rank[i] == 13 && exposed(mask, i)) {
            path += Action.Pair(PileId(PileType.PYRAMID, i), null)
            if (dfs(mask and (1L shl i).inv(), tmask, w, redeals)) return true
            path.removeAt(path.size - 1)
            return false
        }
        val top = wasteTop(tmask, w)
        if (top >= 0 && trank[top] == 13) {
            path += Action.Pair(waste, null)
            if (dfs(mask, tmask and (1L shl top).inv(), w - 1, redeals)) return true
            path.removeAt(path.size - 1)
            return false
        }

        val free = (0 until 28).filter { exposed(mask, it) }
        // Pairs within the pyramid, lowest cards (most covering) first.
        for (a in free.indices) for (b in a + 1 until free.size) {
            val i = free[a]; val j = free[b]
            if (rank[i] + rank[j] != 13) continue
            path += Action.Pair(PileId(PileType.PYRAMID, i), PileId(PileType.PYRAMID, j))
            if (dfs(mask and ((1L shl i) or (1L shl j)).inv(), tmask, w, redeals)) return true
            path.removeAt(path.size - 1)
        }
        // A pyramid card with the waste top.
        if (top >= 0) for (i in free) if (rank[i] + trank[top] == 13) {
            path += Action.Pair(PileId(PileType.PYRAMID, i), waste)
            if (dfs(mask and (1L shl i).inv(), tmask and (1L shl top).inv(), w - 1, redeals)) return true
            path.removeAt(path.size - 1)
        }
        // Draw, or turn the waste over.
        val rem = remaining(tmask)
        if (w < rem) {
            path += Action.Deal
            if (dfs(mask, tmask, minOf(w + draw, rem), redeals)) return true
            path.removeAt(path.size - 1)
        } else if (rem > 0 && redeals < PyramidRules.PASSES - 1) {
            path += Action.Deal
            if (dfs(mask, tmask, 0, redeals + 1)) return true
            path.removeAt(path.size - 1)
        }
        return false
    }
}
