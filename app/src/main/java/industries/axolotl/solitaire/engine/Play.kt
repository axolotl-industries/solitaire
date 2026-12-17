package industries.axolotl.solitaire.engine

/**
 * One game in progress with its undo history. Immutable: every operation returns a new [Play].
 * Autoplay steps are not recorded separately, so one undo reverses a move together with the
 * cards that flew home after it, the way FreeCell has always behaved.
 */
data class Play(
    val rules: Rules,
    val gameNumber: Long,
    val state: GameState,
    val undo: List<GameState> = emptyList(),
    val redo: List<GameState> = emptyList(),
    val moves: Int = 0,
) {
    val won: Boolean get() = rules.isWon(state)
    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()
    val started: Boolean get() = moves > 0

    fun isLegal(action: Action): Boolean = when (action) {
        is Action.Move -> {
            val p = state[action.from]
            val index = p.size - action.count
            rules.canPick(state, action.from, index) && rules.canDrop(state, action.from, action.count, action.to)
        }
        Action.Deal -> rules.canDeal(state)
    }

    /** Perform a player action, or return null if it is not legal. */
    fun perform(action: Action): Play? {
        if (!isLegal(action)) return null
        return copy(
            state = rules.apply(state, action),
            undo = (undo + state).takeLast(MAX_HISTORY),
            redo = emptyList(),
            moves = moves + 1,
        )
    }

    /** Apply the next autoplay move, if any. Returns the new play and the move made. */
    fun autoStep(enabled: Boolean): Pair<Play, Action.Move>? {
        val aggressive = rules.canAutoComplete(state)
        if (!enabled && !aggressive) return null
        val m = rules.nextAutoMove(state, aggressive) ?: return null
        return copy(state = rules.apply(state, m)) to m
    }

    fun undone(): Play? {
        if (undo.isEmpty()) return null
        return copy(state = undo.last(), undo = undo.dropLast(1), redo = redo + state, moves = moves + 1)
    }

    fun redone(): Play? {
        if (redo.isEmpty()) return null
        return copy(state = redo.last(), redo = redo.dropLast(1), undo = undo + state, moves = moves + 1)
    }

    fun restarted(): Play = Play(rules, gameNumber, rules.deal(gameNumber), moves = 0)

    companion object {
        const val MAX_HISTORY = 2000

        fun new(rules: Rules, gameNumber: Long) = Play(rules, gameNumber, rules.deal(gameNumber))
    }
}
