package industries.axolotl.solitaire.cards

import androidx.compose.ui.graphics.Color

/** Card faces are 250 x 350 units; these match tools/decks/make_decks.py. */
const val CARD_UNITS_W = 250f
const val CARD_UNITS_H = 350f
const val CARD_ASPECT = CARD_UNITS_H / CARD_UNITS_W

/** Where shared court art is layered onto a card, in card units. */
val COURT_ART_RECT = floatArrayOf(47f, 49.382f, 156f, 251.235f)
val ACE_ART_RECT = floatArrayOf(45f, 72.111f, 160f, 205.778f)

data class DeckSpec(
    val id: String,
    val name: String,
    val courtArt: Boolean,
    val ornateAce: Boolean,
    /** How much of a card shows when another is fanned on top of it, as a fraction of card height. */
    val fan: Float,
)

val DECKS = listOf(
    DeckSpec("traditional", "Traditional English", courtArt = true, ornateAce = true, fan = 0.245f),
    DeckSpec("classic", "Windows Classic", courtArt = true, ornateAce = false, fan = 0.235f),
    DeckSpec("modern", "Modern Large Index", courtArt = false, ornateAce = false, fan = 0.225f),
    DeckSpec("fourcolour", "Four Colour", courtArt = false, ornateAce = false, fan = 0.225f),
)

data class BackSpec(val id: String, val name: String)

val BACKS = listOf(
    BackSpec("lattice", "Blue Lattice"),
    BackSpec("crimson", "Crimson Rosette"),
    BackSpec("midnight", "Midnight Deco"),
    BackSpec("axolotl", "Axolotl"),
)

data class FeltSpec(val id: String, val name: String, val colour: Color)

val FELTS = listOf(
    FeltSpec("baize", "Baize", Color(0xFF1C6A43)),
    FeltSpec("ocean", "Ocean", Color(0xFF1C4C72)),
    FeltSpec("claret", "Claret", Color(0xFF6A1C2C)),
    FeltSpec("slate", "Slate", Color(0xFF30363D)),
)

fun deckById(id: String) = DECKS.firstOrNull { it.id == id } ?: DECKS[0]
fun backById(id: String) = BACKS.firstOrNull { it.id == id } ?: BACKS[0]
fun feltById(id: String) = FELTS.firstOrNull { it.id == id } ?: FELTS[0]
