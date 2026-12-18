package industries.axolotl.solitaire.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import industries.axolotl.solitaire.GameViewModel
import industries.axolotl.solitaire.Settings
import industries.axolotl.solitaire.Stats
import industries.axolotl.solitaire.cards.BACKS
import industries.axolotl.solitaire.cards.DECKS
import industries.axolotl.solitaire.cards.FELTS
import industries.axolotl.solitaire.cards.feltById
import industries.axolotl.solitaire.engine.FreeCellRules
import industries.axolotl.solitaire.engine.GameKind
import industries.axolotl.solitaire.engine.Outlook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class DialogKind { NONE, SETTINGS, STATS, NUMBER, ABOUT, WIN }

@Composable
fun SolitaireApp(vm: GameViewModel) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF9FD8B4), secondary = Color(0xFFF2C66D))) {
        val felt = feltById(vm.settings.felt).colour
        var dialog by remember { mutableStateOf(DialogKind.NONE) }
        var cascadeDone by remember(vm.dealId) { mutableStateOf(false) }

        Column(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(lerp(felt, Color.White, 0.10f), felt, lerp(felt, Color.Black, 0.35f)),
                        radius = 2200f,
                    ),
                ),
        ) {
            TopBar(
                vm = vm,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .avoidCutouts(),
                onDialog = { dialog = it },
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .avoidCutouts(),
            ) {
                Board(vm = vm, onCascadeDone = { cascadeDone = true })
                if (vm.outlook != Outlook.OPEN && !vm.play.won) {
                    StuckBanner(vm, Modifier.align(Alignment.BottomCenter))
                }
            }
        }

        LaunchedEffect(vm.celebrating, cascadeDone) {
            if (vm.celebrating && vm.play.won && cascadeDone) dialog = DialogKind.WIN
        }

        when (dialog) {
            DialogKind.SETTINGS -> SettingsDialog(vm) {
                dialog = DialogKind.NONE
                if (vm.variantChanged() && !vm.play.started) vm.newGame()
            }
            DialogKind.STATS -> StatsDialog(vm) { dialog = DialogKind.NONE }
            DialogKind.NUMBER -> NumberDialog(vm) { dialog = DialogKind.NONE }
            DialogKind.ABOUT -> AboutDialog { dialog = DialogKind.NONE }
            DialogKind.WIN -> WinDialog(vm) { dialog = DialogKind.NONE }
            DialogKind.NONE -> {}
        }
    }
}

private fun formatTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun TopBar(vm: GameViewModel, modifier: Modifier, onDialog: (DialogKind) -> Unit) {
    val play = vm.play
    var gameMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val onFelt = Color.White.copy(alpha = 0.92f)
    val iconColours = IconButtonDefaults.iconButtonColors(contentColor = onFelt, disabledContentColor = onFelt.copy(alpha = 0.3f))

    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Color.Black.copy(alpha = 0.22f))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { gameMenu = true }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(play.rules.variantName, color = onFelt, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
                    if (vm.settings.showStatus) {
                        Text(
                            "#${play.gameNumber}  ·  ${play.moves} moves  ·  ${formatTime(vm.elapsedMs)}",
                            color = onFelt.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose game", tint = onFelt)
            }
            DropdownMenu(expanded = gameMenu, onDismissRequest = { gameMenu = false }) {
                GameKind.entries.forEach { k ->
                    DropdownMenuItem(
                        text = { Text(k.title + if (k == play.rules.kind) "  ✓" else "") },
                        onClick = { gameMenu = false; vm.switchGame(k) },
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = vm::undo, enabled = play.canUndo && !play.won, colors = iconColours) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
        }
        IconButton(onClick = vm::redo, enabled = play.canRedo && !play.won, colors = iconColours) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
        }
        IconButton(onClick = { vm.newGame() }, colors = iconColours) {
            Icon(Icons.Filled.Shuffle, contentDescription = "New game")
        }
        Box {
            IconButton(onClick = { moreMenu = true }, colors = iconColours) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More")
            }
            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                DropdownMenuItem(text = { Text("Restart this deal") }, onClick = { moreMenu = false; vm.restart() })
                DropdownMenuItem(text = { Text("Choose game number…") }, onClick = { moreMenu = false; onDialog(DialogKind.NUMBER) })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Statistics") }, onClick = { moreMenu = false; onDialog(DialogKind.STATS) })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { moreMenu = false; onDialog(DialogKind.SETTINGS) })
                DropdownMenuItem(text = { Text("About") }, onClick = { moreMenu = false; onDialog(DialogKind.ABOUT) })
            }
        }
    }
}

@Composable
private fun StuckBanner(vm: GameViewModel, modifier: Modifier) {
    Surface(
        modifier.padding(16.dp),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xEE1E2228),
        tonalElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (vm.outlook == Outlook.NO_MOVES) "No moves left" else "Only pointless moves left", color = Color.White)
            Spacer(Modifier.width(12.dp))
            TextButton(onClick = vm::undo) { Text("Undo") }
            TextButton(onClick = { vm.newGame() }) { Text("New game") }
        }
    }
}

@Composable
private fun WinDialog(vm: GameViewModel, onDismiss: () -> Unit) {
    val stats = remember(vm.statsVersion) { vm.stats(vm.play.rules.variantKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("You won!") },
        text = {
            Column {
                Text("Game #${vm.play.gameNumber} in ${vm.play.moves} moves, ${formatTime(vm.elapsedMs)}.")
                Spacer(Modifier.height(8.dp))
                Text("Won ${stats.won} of ${stats.played} (${stats.winRate}%). Streak ${stats.streak}, best ${stats.bestStreak}.")
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); vm.newGame() }) { Text("New game") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun NumberDialog(vm: GameViewModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val n = text.toLongOrNull()
    val valid = n != null && n in 1..1_000_000
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose game number") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(7) },
                    label = { Text("1 to 1,000,000") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                val rules = remember { vm.rulesForCurrentSettings() }
                Spacer(Modifier.height(8.dp))
                if (rules.kind == GameKind.FREECELL) {
                    Text("FreeCell numbers match Windows and Freecell.net deals.", fontSize = 13.sp)
                }
                if (valid) {
                    val note = when (vm.isWinnable(rules, n!!)) {
                        true -> "Deal #$n can be won."
                        false -> "Deal #$n cannot be won."
                        null -> "Deal #$n has not been checked, so it may not be winnable."
                    }
                    Text(note, fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onDismiss(); vm.newGame(n) }) { Text("Deal") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun StatsDialog(vm: GameViewModel, onDismiss: () -> Unit) {
    val variants = listOf(
        "freecell" to "FreeCell",
        "klondike1" to "Klondike, draw 1",
        "klondike2" to "Klondike, draw 2",
        "klondike3" to "Klondike, draw 3",
        "spider1" to "Spider, 1 suit",
        "spider2" to "Spider, 2 suits",
        "spider4" to "Spider, 4 suits",
        "pyramid1" to "Pyramid, draw 1",
        "pyramid2" to "Pyramid, draw 2",
        "pyramid3" to "Pyramid, draw 3",
    )
    var confirmReset by remember { mutableStateOf(false) }
    val current = vm.play.rules.variantKey
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Statistics") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((key, name) in variants) {
                    val s: Stats = remember(vm.statsVersion, key) { vm.stats(key) }
                    Text(name, fontWeight = if (key == current) FontWeight.Bold else FontWeight.Medium)
                    Text(
                        if (s.played == 0) "No games yet" else
                            "Won ${s.won} of ${s.played} (${s.winRate}%)  ·  streak ${s.streak}, best ${s.bestStreak}" +
                                if (s.bestTimeMs > 0) "  ·  fastest ${formatTime(s.bestTimeMs)}" else "",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (confirmReset) {
                    Text("Reset statistics for ${vm.play.rules.variantName}?")
                    Row {
                        TextButton(onClick = { vm.resetStats(current); confirmReset = false }) { Text("Reset") }
                        TextButton(onClick = { confirmReset = false }) { Text("Keep") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { confirmReset = true }) { Text("Reset current") } },
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Solitaire") },
        text = {
            Text(
                "FreeCell, Klondike and Spider, with no ads and no tracking.\n\n" +
                    "Free software under the GNU GPL v3.\n\n" +
                    "Traditional court cards and the ornate ace of spades are by Byron Knoll, released into the public domain.",
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

@Composable
private fun SettingsDialog(vm: GameViewModel, onDismiss: () -> Unit) {
    val s = vm.settings
    fun set(n: Settings) = vm.updateSettings(n)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Section("Card faces")
                for (d in DECKS) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (d.id == s.deck) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { set(s.copy(deck = d.id)) }
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (code in listOf("KH", "QS", "10D")) {
                            CardThumb(vm, "face:${d.id}:$code")
                            Spacer(Modifier.width(4.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(d.name)
                    }
                }
                Section("Card back")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (b in BACKS) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    3.dp,
                                    if (b.id == s.back) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { set(s.copy(back = b.id)) }
                                .padding(4.dp),
                        ) { CardThumb(vm, "back:${b.id}") }
                    }
                }
                Section("Table")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (f in FELTS) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(f.colour)
                                .border(3.dp, if (f.id == s.felt) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.2f), CircleShape)
                                .clickable { set(s.copy(felt = f.id)) },
                        )
                    }
                }
                Section("Klondike")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in listOf(1, 2, 3)) {
                        FilterChip(selected = s.klondikeDraw == n, onClick = { set(s.copy(klondikeDraw = n)) }, label = { Text("Draw $n") })
                    }
                }
                Section("Spider")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in listOf(1, 2, 4)) {
                        FilterChip(
                            selected = s.spiderSuits == n,
                            onClick = { set(s.copy(spiderSuits = n)) },
                            label = { Text(if (n == 1) "1 suit" else "$n suits") },
                        )
                    }
                }
                Section("Pyramid")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in listOf(1, 2, 3)) {
                        FilterChip(selected = s.pyramidDraw == n, onClick = { set(s.copy(pyramidDraw = n)) }, label = { Text("Draw $n") })
                    }
                }
                Text(
                    "Three passes through the stock. Draw and suit changes apply from your next deal.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
                Section("Play")
                SwitchRow("Autoplay", "Cards that nothing still needs go home on their own", s.autoplay) {
                    set(s.copy(autoplay = it))
                }
                SwitchRow("Show moves and time", null, s.showStatus) { set(s.copy(showStatus = it)) }
                Section("Win animation")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((id, name) in listOf("random" to "Surprise me", "classic" to "Bouncing cards", "fireworks" to "Fireworks", "spiral" to "Card spiral", "confetti" to "Confetti")) {
                        FilterChip(selected = s.winAnimation == id, onClick = { set(s.copy(winAnimation = id)) }, label = { Text(name) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(14.dp))
    Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (detail != null) Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A small rendered card for the settings pickers. [what] is "face:<deck>:<code>" or "back:<id>". */
@Composable
private fun CardThumb(vm: GameViewModel, what: String) {
    val wDp = 40.dp
    val hDp = 56.dp
    val img by produceState<ImageBitmap?>(null, what) {
        value = withContext(Dispatchers.Default) {
            val parts = what.split(':')
            val w = 120
            val h = 168
            when (parts[0]) {
                "face" -> vm.art.renderFace(DECKS.first { it.id == parts[1] }, parts[2], w, h)
                else -> vm.art.renderBack(BACKS.first { it.id == parts[1] }, w, h)
            }.asImageBitmap()
        }
    }
    val i = img
    if (i != null) {
        Image(i, contentDescription = null, modifier = Modifier.size(wDp, hDp))
    } else {
        Box(Modifier.size(wDp, hDp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.1f)))
    }
}
