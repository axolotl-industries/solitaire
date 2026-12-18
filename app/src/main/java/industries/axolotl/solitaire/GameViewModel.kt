package industries.axolotl.solitaire

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import industries.axolotl.solitaire.cards.CardArt
import industries.axolotl.solitaire.engine.Action
import industries.axolotl.solitaire.engine.FreeCellRules
import industries.axolotl.solitaire.engine.GameKind
import industries.axolotl.solitaire.engine.Outlook
import industries.axolotl.solitaire.engine.PyramidRules
import industries.axolotl.solitaire.engine.outlook
import industries.axolotl.solitaire.engine.GameState
import industries.axolotl.solitaire.engine.KlondikeRules
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.Play
import industries.axolotl.solitaire.engine.Rules
import industries.axolotl.solitaire.engine.SpiderRules
import industries.axolotl.solitaire.engine.rulesFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

data class Settings(
    val game: GameKind = GameKind.FREECELL,
    val deck: String = "traditional",
    val back: String = "lattice",
    val felt: String = "baize",
    val klondikeDraw: Int = 3,
    val spiderSuits: Int = 1,
    val pyramidDraw: Int = 1,
    val autoplay: Boolean = true,
    val showStatus: Boolean = true,
    val winAnimation: String = "random",
)

data class Stats(
    val played: Int = 0,
    val won: Int = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val bestTimeMs: Long = 0,
) {
    val winRate: Int get() = if (played == 0) 0 else (won * 100 + played / 2) / played
}

class GameViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("solitaire", Context.MODE_PRIVATE)

    // Must exist before the first deal below.
    private val dealLists = HashMap<String, LongArray>()

    val art = CardArt(app.assets)

    var settings by mutableStateOf(loadSettings())
        private set

    var play by mutableStateOf(loadOrDeal(settings.game))
        private set

    /** Bumped on every fresh deal so the board can animate the deal. */
    var dealId by mutableIntStateOf(0)
        private set

    var elapsedMs by mutableLongStateOf(prefs.getLong("elapsed.${settings.game}", 0L))
        private set

    /** Whether the game can still be won from here, worked out in the background after each move. */
    var outlook by mutableStateOf(Outlook.OPEN)
        private set

    /** The win animation for the current win, picked when the game is won. */
    var winAnimation by mutableStateOf("classic")
        private set

    /** True from the moment a game is won until the player starts another. */
    var celebrating by mutableStateOf(false)
        private set

    private var animatedDeal = -1

    /** True the first time the board shows a given deal, so a rotation does not replay the deal animation. */
    fun consumeDealAnimation(): Boolean {
        val fresh = animatedDeal != dealId
        animatedDeal = dealId
        return fresh
    }

    private var counted = prefs.getBoolean("counted.${settings.game}", false)
    private var autoJob: Job? = null
    private var resumedAt: Long? = null

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                tickClock()
            }
        }
        if (!play.started) runAutoplay()
    }

    val rules: Rules get() = play.rules

    // ------------------------------------------------------------------ clock

    fun onResume() {
        resumedAt = SystemClock.elapsedRealtime()
    }

    fun onPause() {
        tickClock()
        resumedAt = null
        save()
    }

    private fun tickClock() {
        val since = resumedAt ?: return
        val now = SystemClock.elapsedRealtime()
        resumedAt = now
        if (play.started && !play.won) elapsedMs += now - since
    }

    // ------------------------------------------------------------------ player actions

    fun move(m: Action.Move): Boolean = act(m)

    fun deal(): Boolean = act(Action.Deal)

    fun tap(pile: PileId, index: Int): Boolean {
        if (pile.type == industries.axolotl.solitaire.engine.PileType.STOCK) return deal()
        val m = play.rules.tapMove(play.state, pile, index) ?: return false
        return act(m)
    }

    /** Pyramid: discard [a] with [b], or a king on its own. */
    fun pair(a: PileId, b: PileId?): Boolean = act(Action.Pair(a, b))

    private fun act(a: Action): Boolean {
        if (play.won) return false
        finishAutoplay()
        val next = play.perform(a) ?: return false
        if (!counted) {
            counted = true
            updateStats { it.copy(played = it.played + 1) }
        }
        play = next
        runAutoplay()
        return true
    }

    fun undo() {
        finishAutoplay()
        play.undone()?.let { play = it; checkOutlook() }
    }

    fun redo() {
        finishAutoplay()
        play.redone()?.let { play = it; afterChange() }
    }

    /** Finish any autoplay instantly, so a new move or undo starts from a settled board. */
    private fun finishAutoplay() {
        autoJob?.cancel()
        autoJob = null
        var p = play
        while (true) p = p.autoStep(settings.autoplay)?.first ?: break
        if (p !== play) play = p
    }

    private fun runAutoplay() {
        autoJob?.cancel()
        autoJob = viewModelScope.launch {
            delay(140)
            while (true) {
                val step = play.autoStep(settings.autoplay) ?: break
                play = step.first
                delay(if (play.rules.canAutoComplete(play.state)) 70 else 110)
            }
            afterChange()
        }
    }

    private fun afterChange() {
        if (play.won && !celebrating) {
            tickClock()
            winAnimation = settings.winAnimation.takeIf { it != "random" } ?: WIN_ANIMATIONS.random()
            celebrating = true
            updateStats {
                val streak = it.streak + 1
                it.copy(
                    won = it.won + 1,
                    streak = streak,
                    bestStreak = maxOf(it.bestStreak, streak),
                    bestTimeMs = if (it.bestTimeMs == 0L || elapsedMs < it.bestTimeMs) elapsedMs else it.bestTimeMs,
                )
            }
            save()
        }
        checkOutlook()
    }

    private var outlookJob: Job? = null

    private fun checkOutlook() {
        outlookJob?.cancel()
        outlook = Outlook.OPEN
        val p = play
        if (p.won) return
        outlookJob = viewModelScope.launch {
            val o = withContext(Dispatchers.Default) { outlook(p.rules, p.state) }
            if (play === p) outlook = o
        }
    }

    // ------------------------------------------------------------------ games

    fun newGame(number: Long? = null) {
        abandon()
        val rules = currentRules(settings.game)
        start(Play.new(rules, number ?: randomNumber(rules)))
    }

    fun restart() {
        abandon()
        start(play.restarted())
    }

    fun switchGame(kind: GameKind) {
        if (kind == settings.game) return
        finishAutoplay()
        save()
        settings = settings.copy(game = kind)
        saveSettings()
        play = loadOrDeal(kind)
        elapsedMs = prefs.getLong("elapsed.$kind", 0L)
        counted = prefs.getBoolean("counted.$kind", false)
        celebrating = play.won
        outlook = Outlook.OPEN
        dealId++
        if (!play.started) runAutoplay() else checkOutlook()
    }

    private fun abandon() {
        autoJob?.cancel()
        if (play.started && !play.won) updateStats { it.copy(streak = 0) }
    }

    private fun start(p: Play) {
        play = p
        elapsedMs = 0
        counted = false
        celebrating = false
        outlook = Outlook.OPEN
        dealId++
        save()
        runAutoplay()
    }

    /** Deal numbers checked by the solver to be winnable for a variant (empty if none shipped). */
    fun winnableDeals(variantKey: String): LongArray = dealLists.getOrPut(variantKey) {
        runCatching {
            getApplication<Application>().assets.open("deals/$variantKey.txt").bufferedReader().useLines { lines ->
                lines.mapNotNull { it.trim().toLongOrNull() }.toList().toLongArray()
            }
        }.getOrDefault(LongArray(0))
    }

    /** Is this deal known to be winnable? Null when we cannot say. */
    fun isWinnable(rules: Rules, number: Long): Boolean? = when (rules.kind) {
        GameKind.FREECELL -> number !in FreeCellRules.UNWINNABLE
        else -> {
            val list = winnableDeals(rules.variantKey)
            if (list.isEmpty()) null else if (java.util.Arrays.binarySearch(list, number) >= 0) true else null
        }
    }

    /** A random deal that is known to be winnable. */
    private fun randomNumber(rules: Rules): Long {
        if (rules.kind == GameKind.FREECELL) {
            while (true) {
                val n = Random.nextLong(1, 1_000_001)
                if (n !in FreeCellRules.UNWINNABLE) return n
            }
        }
        val list = winnableDeals(rules.variantKey)
        return if (list.isNotEmpty()) list[Random.nextInt(list.size)] else Random.nextLong(1, 1_000_001)
    }

    fun rulesForCurrentSettings(): Rules = currentRules(settings.game)

    private fun currentRules(kind: GameKind): Rules =
        rulesFor(kind, settings.klondikeDraw, settings.spiderSuits, settings.pyramidDraw)

    fun updateSettings(s: Settings) {
        val old = settings
        settings = s
        saveSettings()
        if (s.autoplay && !old.autoplay) runAutoplay()
    }

    /** The variant changed (draw count or suits) while a game of that kind is showing: deal a new one. */
    fun variantChanged(): Boolean {
        val wanted = currentRules(settings.game).variantKey
        return wanted != play.rules.variantKey
    }

    // ------------------------------------------------------------------ stats

    fun stats(variantKey: String): Stats = Stats(
        played = prefs.getInt("stats.$variantKey.played", 0),
        won = prefs.getInt("stats.$variantKey.won", 0),
        streak = prefs.getInt("stats.$variantKey.streak", 0),
        bestStreak = prefs.getInt("stats.$variantKey.best", 0),
        bestTimeMs = prefs.getLong("stats.$variantKey.time", 0L),
    )

    var statsVersion by mutableIntStateOf(0)
        private set

    private fun updateStats(f: (Stats) -> Stats) {
        val key = play.rules.variantKey
        val s = f(stats(key))
        prefs.edit()
            .putInt("stats.$key.played", s.played)
            .putInt("stats.$key.won", s.won)
            .putInt("stats.$key.streak", s.streak)
            .putInt("stats.$key.best", s.bestStreak)
            .putLong("stats.$key.time", s.bestTimeMs)
            .apply()
        statsVersion++
    }

    fun resetStats(variantKey: String) {
        prefs.edit().apply {
            listOf("played", "won", "streak", "best", "time").forEach { remove("stats.$variantKey.$it") }
        }.apply()
        statsVersion++
    }

    // ------------------------------------------------------------------ persistence

    private fun loadSettings(): Settings {
        val d = Settings()
        return Settings(
            game = runCatching { GameKind.valueOf(prefs.getString("game", d.game.name)!!) }.getOrDefault(d.game),
            deck = prefs.getString("deck", d.deck)!!,
            back = prefs.getString("back", d.back)!!,
            felt = prefs.getString("felt", d.felt)!!,
            klondikeDraw = prefs.getInt("klondikeDraw", d.klondikeDraw),
            spiderSuits = prefs.getInt("spiderSuits", d.spiderSuits),
            pyramidDraw = prefs.getInt("pyramidDraw", d.pyramidDraw),
            autoplay = prefs.getBoolean("autoplay", d.autoplay),
            showStatus = prefs.getBoolean("showStatus", d.showStatus),
            winAnimation = prefs.getString("winAnimation", d.winAnimation)!!,
        )
    }

    private fun saveSettings() {
        val s = settings
        prefs.edit()
            .putString("game", s.game.name)
            .putString("deck", s.deck)
            .putString("back", s.back)
            .putString("felt", s.felt)
            .putInt("klondikeDraw", s.klondikeDraw)
            .putInt("spiderSuits", s.spiderSuits)
            .putInt("pyramidDraw", s.pyramidDraw)
            .putBoolean("autoplay", s.autoplay)
            .putBoolean("showStatus", s.showStatus)
            .putString("winAnimation", s.winAnimation)
            .apply()
    }

    fun save() {
        val p = play
        val kind = p.rules.kind
        val variant = when (val r = p.rules) {
            is KlondikeRules -> r.drawCount
            is SpiderRules -> r.suits
            is PyramidRules -> r.drawCount
            else -> 0
        }
        prefs.edit()
            .putString("save.$kind.state", p.state.encode())
            .putString("save.$kind.undo", p.undo.takeLast(SAVED_UNDO).joinToString("|") { it.encode() })
            .putLong("save.$kind.number", p.gameNumber)
            .putInt("save.$kind.variant", variant)
            .putInt("save.$kind.moves", p.moves)
            .putLong("elapsed.$kind", elapsedMs)
            .putBoolean("counted.$kind", counted)
            .apply()
    }

    private fun loadOrDeal(kind: GameKind): Play {
        val s = settings
        val saved = prefs.getString("save.$kind.state", null)
        if (saved != null) {
            runCatching {
                val variant = prefs.getInt("save.$kind.variant", 0)
                val rules = when (kind) {
                    GameKind.FREECELL -> FreeCellRules
                    GameKind.KLONDIKE -> KlondikeRules(variant)
                    GameKind.SPIDER -> SpiderRules(variant)
                    GameKind.PYRAMID -> PyramidRules(variant)
                }
                val undo = prefs.getString("save.$kind.undo", "")!!
                    .split('|').filter { it.isNotBlank() }.map { GameState.decode(it) }
                return Play(
                    rules = rules,
                    gameNumber = prefs.getLong("save.$kind.number", 1L),
                    state = GameState.decode(saved),
                    undo = undo,
                    moves = prefs.getInt("save.$kind.moves", 0),
                )
            }
        }
        val rules = rulesFor(kind, s.klondikeDraw, s.spiderSuits, s.pyramidDraw)
        return Play.new(rules, randomNumber(rules))
    }

    override fun onCleared() {
        save()
        super.onCleared()
    }

    companion object {
        const val SAVED_UNDO = 150
        val WIN_ANIMATIONS = listOf("classic", "fireworks", "spiral", "confetti")
    }
}
