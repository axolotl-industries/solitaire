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
import industries.axolotl.solitaire.engine.GameKind
import industries.axolotl.solitaire.engine.GameState
import industries.axolotl.solitaire.engine.KlondikeRules
import industries.axolotl.solitaire.engine.PileId
import industries.axolotl.solitaire.engine.Play
import industries.axolotl.solitaire.engine.Rules
import industries.axolotl.solitaire.engine.SpiderRules
import industries.axolotl.solitaire.engine.rulesFor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    val autoplay: Boolean = true,
    val showStatus: Boolean = true,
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

    var stuck by mutableStateOf(false)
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
        play.undone()?.let { play = it; stuck = false }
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
        stuck = !play.won && play.rules.isStuck(play.state)
    }

    // ------------------------------------------------------------------ games

    fun newGame(number: Long? = null) {
        abandon()
        start(Play.new(currentRules(settings.game), number ?: randomNumber()))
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
        stuck = false
        dealId++
        if (!play.started) runAutoplay()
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
        stuck = false
        dealId++
        save()
        runAutoplay()
    }

    private fun randomNumber(): Long = Random.nextLong(1, 1_000_001)

    private fun currentRules(kind: GameKind): Rules = rulesFor(kind, settings.klondikeDraw, settings.spiderSuits)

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
            autoplay = prefs.getBoolean("autoplay", d.autoplay),
            showStatus = prefs.getBoolean("showStatus", d.showStatus),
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
            .putBoolean("autoplay", s.autoplay)
            .putBoolean("showStatus", s.showStatus)
            .apply()
    }

    fun save() {
        val p = play
        val kind = p.rules.kind
        val variant = when (val r = p.rules) {
            is KlondikeRules -> r.drawCount
            is SpiderRules -> r.suits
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
                    GameKind.FREECELL -> rulesFor(kind, s.klondikeDraw, s.spiderSuits)
                    GameKind.KLONDIKE -> KlondikeRules(variant)
                    GameKind.SPIDER -> SpiderRules(variant)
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
        return Play.new(rulesFor(kind, s.klondikeDraw, s.spiderSuits), randomNumber())
    }

    override fun onCleared() {
        save()
        super.onCleared()
    }

    companion object {
        const val SAVED_UNDO = 150
    }
}
