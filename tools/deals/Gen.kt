// Finds deals the solvers can win, replays each win through the real rules, and prints the deal
// numbers. See generate.sh.
import industries.axolotl.solitaire.engine.*
import industries.axolotl.solitaire.engine.solver.*

fun replayWins(rules: Rules, n: Long, actions: List<Action>): Boolean {
    var p = Play.new(rules, n)
    for (a in actions) p = p.perform(a) ?: return false
    return p.won
}

fun main(args: Array<String>) {
    val variant = args[0]; val from = args[1].toLong(); val to = args[2].toLong(); val limit = args.getOrNull(3)?.toInt() ?: 250000; val target = args.getOrNull(4)?.toInt() ?: Int.MAX_VALUE
    val rules: Rules = when {
        variant.startsWith("klondike") -> KlondikeRules(variant.last().digitToInt())
        variant.startsWith("pyramid") -> PyramidRules(variant.last().digitToInt())
        variant.startsWith("spider") -> SpiderRules(variant.last().digitToInt())
        else -> error(variant)
    }
    var ok = 0; var tried = 0; val t0 = System.currentTimeMillis()
    for (n in from..to) {
        tried++
        val s = rules.deal(n)
        val sol = when (rules) {
            is KlondikeRules -> KlondikeSolver(rules, limit).solve(s)
            is PyramidRules -> PyramidSolver(rules, limit).solve(s)
            is SpiderRules -> SpiderSolver(rules, limit).solve(s)
            else -> null
        }
        if (sol != null) {
            if (!replayWins(rules, n, sol)) { System.err.println("REPLAY FAILED $variant $n"); continue }
            ok++; println(n); System.out.flush(); if (ok >= target) break
        }
    }
    System.err.println("$variant $from..$to: $ok/$tried solved in ${System.currentTimeMillis()-t0} ms")
}
