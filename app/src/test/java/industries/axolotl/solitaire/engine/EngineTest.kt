package industries.axolotl.solitaire.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import industries.axolotl.solitaire.engine.solver.KlondikeSolver
import industries.axolotl.solitaire.engine.solver.PyramidSolver
import industries.axolotl.solitaire.engine.solver.SpiderSolver
import java.io.File

class EngineTest {

    private fun row(cols: List<List<Card>>, r: Int) =
        cols.mapNotNull { it.getOrNull(r)?.code?.replace("10", "T") }.joinToString(" ")

    @Test
    fun msDealGame1MatchesWindows() {
        val cols = FreeCellRules.msDeal(1)
        assertEquals("JD 2D 9H JC 5D 7H 7C 5H", row(cols, 0))
        assertEquals("KD KC 9S 5S AD QC KH 3H", row(cols, 1))
        assertEquals("6S 9C 2H 6H", row(cols, 6))
    }

    @Test
    fun msDealGame617MatchesWindows() {
        val cols = FreeCellRules.msDeal(617)
        assertEquals("7D AD 5C 3S 5S 8C 2D AH", row(cols, 0))
    }

    @Test
    fun freeCellDealHasEveryCardOnce() {
        val s = FreeCellRules.deal(11982)
        val all = s.piles.values.flatten()
        assertEquals(52, all.size)
        assertEquals(52, all.map { it.id }.toSet().size)
        assertEquals(listOf(7, 7, 7, 7, 6, 6, 6, 6), (0 until 8).map { s[PileId(PileType.TABLEAU, it)].size })
    }

    private fun c(code: String): Card {
        val suit = Suit.fromCode(code.last())
        val rank = when (val r = code.dropLast(1)) { "A" -> 1; "J" -> 11; "Q" -> 12; "K" -> 13; else -> r.toInt() }
        return Card((rank - 1) * 4 + suit.ordinal, suit, rank)
    }

    private fun freeCellState(
        tableau: List<List<String>>,
        foundations: List<List<String>> = List(4) { emptyList() },
        cells: List<String?> = List(4) { null },
    ): GameState {
        val m = mutableMapOf<PileId, List<Card>>()
        (0 until 8).forEach { m[PileId(PileType.TABLEAU, it)] = tableau.getOrElse(it) { emptyList() }.map { s -> c(s) } }
        (0 until 4).forEach { m[PileId(PileType.FOUNDATION, it)] = foundations[it].map { s -> c(s) } }
        (0 until 4).forEach { m[PileId(PileType.CELL, it)] = listOfNotNull(cells[it]).map { s -> c(s) } }
        return GameState(m)
    }

    @Test
    fun acesAndTwosAutoplayAtOnce() {
        val s = freeCellState(listOf(listOf("KS", "AH"), listOf("2H"), listOf("5C")), cells = listOf("QD", null, null, null))
        var play = Play(FreeCellRules, 0, s)
        val first = play.autoStep(true)
        assertNotNull(first)
        assertEquals(PileId(PileType.TABLEAU, 0), first!!.second.from)
        play = first.first
        val second = play.autoStep(true)
        assertNotNull(second)
        assertEquals(PileId(PileType.TABLEAU, 1), second!!.second.from)
        assertNull(second.first.autoStep(true))
    }

    @Test
    fun threeOnlyGoesHomeWhenOppositeColoursAreHome() {
        // 3H with AH, 2H home but no black cards home: not safe.
        val f = listOf(emptyList(), emptyList(), listOf("AH", "2H"), emptyList<String>())
        val blocked = freeCellState(listOf(listOf("3H")), foundations = f)
        assertNull(FreeCellRules.nextAutoMove(blocked, aggressive = false))
        assertNotNull(FreeCellRules.nextAutoMove(blocked, aggressive = true))

        val f2 = listOf(listOf("AC", "2C"), emptyList(), listOf("AH", "2H"), listOf("AS", "2S"))
        val safe = freeCellState(listOf(listOf("3H")), foundations = f2)
        assertNotNull(FreeCellRules.nextAutoMove(safe, aggressive = false))
    }

    @Test
    fun supermoveLimits() {
        val s = freeCellState(listOf(listOf("KS"), listOf("9C", "8H", "7C", "6H", "5C", "4H"), listOf("10D"), emptyList()))
        // 4 free cells, 4 empty columns not counting the target ... columns 3..7 empty = 5.
        val target = PileId(PileType.TABLEAU, 2)
        assertEquals((4 + 1) shl 5, FreeCellRules.maxMovable(s, target))
        assertEquals((4 + 1) shl 4, FreeCellRules.maxMovable(s, PileId(PileType.TABLEAU, 3)))

        val full = freeCellState(
            listOf(listOf("KS"), listOf("9C", "8H", "7C", "6H", "5C", "4H"), listOf("10D"), listOf("KH"), listOf("KC"), listOf("KD"), listOf("QS"), listOf("QH")),
            cells = listOf("2C", "2D", null, null),
        )
        assertEquals(3, FreeCellRules.maxMovable(full, target))
        assertFalse(FreeCellRules.canDrop(full, PileId(PileType.TABLEAU, 1), 6, target))
    }

    @Test
    fun klondikeDealShape() {
        val r = KlondikeRules(3)
        val s = r.deal(42)
        for (i in 0 until 7) {
            val p = s[PileId(PileType.TABLEAU, i)]
            assertEquals(i + 1, p.size)
            assertTrue(p.last().faceUp)
            assertTrue(p.dropLast(1).none { it.faceUp })
        }
        assertEquals(24, s[PileId(PileType.STOCK)].size)
        // Draw three, then recycle after the stock runs out.
        var t = r.apply(s, Action.Deal)
        assertEquals(3, t[PileId(PileType.WASTE)].size)
        repeat(7) { t = r.apply(t, Action.Deal) }
        assertEquals(0, t[PileId(PileType.STOCK)].size)
        t = r.apply(t, Action.Deal)
        assertEquals(24, t[PileId(PileType.STOCK)].size)
        assertEquals(s[PileId(PileType.STOCK)].map { it.id }, t[PileId(PileType.STOCK)].map { it.id })
    }

    @Test
    fun spiderCollectsCompletedRun() {
        val r = SpiderRules(1)
        val run = (13 downTo 2).map { Card(100 + it, Suit.SPADES, it) }
        val m = mutableMapOf<PileId, List<Card>>()
        (0 until 10).forEach { m[PileId(PileType.TABLEAU, it)] = listOf(Card(200 + it, Suit.SPADES, 9)) }
        m[PileId(PileType.TABLEAU, 0)] = listOf(Card(1, Suit.SPADES, 5, faceUp = false)) + run
        m[PileId(PileType.TABLEAU, 1)] = listOf(Card(2, Suit.SPADES, 1))
        (0 until 8).forEach { m[PileId(PileType.FOUNDATION, it)] = emptyList() }
        m[PileId(PileType.STOCK)] = emptyList()
        val s = GameState(m)
        val t = r.apply(s, Action.Move(PileId(PileType.TABLEAU, 1), 1, PileId(PileType.TABLEAU, 0)))
        assertEquals(13, t[PileId(PileType.FOUNDATION, 0)].size)
        assertEquals(1, t[PileId(PileType.TABLEAU, 0)].size)
        assertTrue(t[PileId(PileType.TABLEAU, 0)].single().faceUp)
    }

    @Test
    fun spiderWillNotDealOntoEmptyColumn() {
        val r = SpiderRules(4)
        val s = r.deal(7)
        assertTrue(r.canDeal(s))
        val empty = s.with(PileId(PileType.TABLEAU, 3) to emptyList())
        assertFalse(r.canDeal(empty))
    }

    @Test
    fun backAndForthIsDetected() {
        // Every cell full, no empty column; the only move is the red six between the two black sevens.
        val s = freeCellState(
            listOf(
                listOf("AS", "7C"), listOf("AH", "7S", "6H"), listOf("AD", "9C"), listOf("AC", "9S"),
                listOf("2D", "10C"), listOf("2H", "10S"), listOf("3D", "JC"), listOf("3H", "JS"),
            ),
            cells = listOf("KH", "KD", "QH", "QD"),
        )
        assertEquals(1, FreeCellRules.legalMoves(s).size)
        assertEquals(Outlook.NO_PROGRESS, outlook(FreeCellRules, s))
        assertEquals(Outlook.OPEN, outlook(FreeCellRules, FreeCellRules.deal(1)))
    }

    @Test
    fun pyramidPairsAndExposure() {
        val r = PyramidRules(1)
        val s = r.deal(5)
        // Only the bottom row is free at the start.
        for (i in 0 until 28) assertEquals(i >= 21, r.exposed(s, i))
        for (a in r.legalMoves(s)) {
            assertTrue(r.isLegal(s, a))
            val t = r.apply(s, a)
            assertEquals(52, t.piles.values.sumOf { it.size })
        }
        // Draw then recycle twice; a third recycle is not allowed.
        var t = s
        repeat(3) {
            while (t[PileId(PileType.STOCK)].isNotEmpty()) t = r.apply(t, Action.Deal)
            if (it < 2) { assertTrue(r.canDeal(t)); t = r.apply(t, Action.Deal) }
        }
        assertFalse(r.canDeal(t))
        assertEquals(t, GameState.decode(t.encode()))
    }

    @Test
    fun encodeRoundTrips() {
        for (r in listOf(FreeCellRules, KlondikeRules(1), SpiderRules(2), PyramidRules(3))) {
            val s = r.deal(123)
            assertEquals(s, GameState.decode(s.encode()))
        }
    }

    /** Random legal play must never lose, duplicate or corrupt a card. */
    @Test
    fun randomPlayKeepsTheDeckIntact() {
        val rnd = java.util.Random(1)
        val variants = listOf(
            FreeCellRules, KlondikeRules(1), KlondikeRules(2), KlondikeRules(3), SpiderRules(1), SpiderRules(2), SpiderRules(4),
            PyramidRules(1), PyramidRules(2), PyramidRules(3),
        )
        for (rules in variants) {
            repeat(40) { g ->
                var play = Play.new(rules, g.toLong() + 1)
                val total = play.state.piles.values.sumOf { it.size }
                repeat(300) {
                    val moves = rules.legalMoves(play.state)
                    val choice: Action? = when {
                        rules.canDeal(play.state) && (moves.isEmpty() || rnd.nextInt(6) == 0) -> Action.Deal
                        moves.isNotEmpty() -> moves[rnd.nextInt(moves.size)]
                        else -> null
                    }
                    if (choice != null) {
                        play = play.perform(choice) ?: error("legal move refused: $choice in ${rules.variantName}")
                    }
                    while (true) play = play.autoStep(true)?.first ?: break
                    if (rnd.nextInt(10) == 0) play = play.undone() ?: play
                    val all = play.state.piles.values.flatten()
                    assertEquals(total, all.size)
                    assertEquals(total, all.map { it.id }.toSet().size)
                    // Every pile with cards has a face-up top except stocks.
                    for ((id, p) in play.state.piles) {
                        if (id.type != PileType.STOCK && p.isNotEmpty()) assertTrue("$id top face down", p.last().faceUp)
                    }
                    val tapped = play.state.piles.entries.firstOrNull { it.value.isNotEmpty() }
                    if (tapped != null) {
                        val m = rules.tapMove(play.state, tapped.key, tapped.value.size - 1)
                        if (m != null) assertTrue("tap move illegal: $m", play.isLegal(m))
                    }
                }
            }
        }
    }

    /** The solvers recurse deeply; give them a thread with room to do it. */
    private fun <T> bigStack(f: () -> T): T {
        var out: Result<T>? = null
        val t = Thread(null, { out = runCatching(f) }, "solver", 1L shl 29)
        t.start(); t.join()
        return out!!.getOrThrow()
    }

    private fun replayWins(rules: Rules, n: Long, actions: List<Action>): Boolean {
        var p = Play.new(rules, n)
        for (a in actions) p = p.perform(a) ?: return false
        return p.won
    }

    private fun shipped(variant: String): List<Long> {
        val f = listOf("src/main/assets/deals/$variant.txt", "app/src/main/assets/deals/$variant.txt").map(::File).first { it.exists() }
        return f.readLines().mapNotNull { it.trim().toLongOrNull() }
    }

    /** The shipped winnable-deal lists must really be winnable: solve a sample and replay it through the rules. */
    @Test
    fun shippedDealsAreWinnable() {
        val variants = listOf(
            KlondikeRules(1), KlondikeRules(2), KlondikeRules(3), PyramidRules(1), PyramidRules(2), PyramidRules(3),
            SpiderRules(1), SpiderRules(2),
        )
        for (r in variants) {
            val list = shipped(r.variantKey)
            assertTrue("${r.variantKey} list too short", list.size >= 100)
            assertEquals("${r.variantKey} list must be sorted", list.sorted(), list)
            for (n in list.take(6) + list.takeLast(2)) {
                val s = r.deal(n)
                val sol = bigStack {
                    when (r) {
                        is KlondikeRules -> KlondikeSolver(r).solve(s)
                        is PyramidRules -> PyramidSolver(r).solve(s)
                        is SpiderRules -> SpiderSolver(r).solve(s)
                        else -> null
                    }
                }
                assertNotNull("${r.variantKey} #$n not solved", sol)
                assertTrue("${r.variantKey} #$n replay failed", replayWins(r, n, sol!!))
            }
        }
        assertTrue(shipped("spider4").isNotEmpty())
    }

    @Test
    fun klondikeSolverFindsKnownWins() {
        // #12 is a win an earlier undo bug made the solver miss.
        val r = KlondikeRules(3)
        for (n in listOf(1L, 7L, 12L)) {
            val sol = bigStack { KlondikeSolver(r).solve(r.deal(n)) }
            assertNotNull("draw 3 #$n", sol)
            assertTrue(replayWins(r, n, sol!!))
        }
    }
}
