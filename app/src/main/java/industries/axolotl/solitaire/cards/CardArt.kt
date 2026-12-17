package industries.axolotl.solitaire.cards

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.caverock.androidsvg.SVG
import industries.axolotl.solitaire.engine.Card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Renders the vector card art to bitmaps at exactly the size cards are shown, so they are sharp at
 * any screen size or density. Parsed SVGs are kept; bitmaps are rebuilt when the size or deck changes.
 */
class CardArt(private val assets: AssetManager) {
    private val svgs = HashMap<String, SVG>()
    private val lock = Any()

    /** Rendered images for the current deck, keyed by card code ("10H") or "back". Observable by Compose. */
    val images = mutableStateMapOf<String, ImageBitmap>()

    @Volatile
    private var currentKey: String = ""

    private fun svg(path: String): SVG = synchronized(lock) {
        svgs.getOrPut(path) { assets.open(path).use { SVG.getFromInputStream(it) } }
    }

    /** Draw one card face into a new bitmap. */
    fun renderFace(deck: DeckSpec, code: String, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        svg("decks/${deck.id}/$code.svg").renderToCanvas(c, RectF(0f, 0f, w.toFloat(), h.toFloat()))
        val art = when {
            deck.courtArt && code[0] in "JQK" -> "art/$code.svg" to COURT_ART_RECT
            deck.ornateAce && code == "AS" -> "art/AS.svg" to ACE_ART_RECT
            else -> null
        }
        if (art != null) {
            val (path, r) = art
            val sx = w / CARD_UNITS_W
            val sy = h / CARD_UNITS_H
            val dst = RectF(r[0] * sx, r[1] * sy, (r[0] + r[2]) * sx, (r[1] + r[3]) * sy)
            c.save()
            c.clipRect(dst)
            svg(path).renderToCanvas(c, dst)
            c.restore()
        }
        return bmp
    }

    fun renderBack(back: BackSpec, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        svg("backs/${back.id}.svg").renderToCanvas(Canvas(bmp), RectF(0f, 0f, w.toFloat(), h.toFloat()))
        return bmp
    }

    /**
     * Render every face in [codes] plus the back at [w] x [h]. Cards already on screen keep their old
     * image until the new one is ready, so a resize never flashes blank cards.
     */
    suspend fun prepare(deck: DeckSpec, back: BackSpec, codes: Collection<String>, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val key = "${deck.id}/${back.id}/$w/$h"
        if (key == currentKey && codes.all { images.containsKey(it) } && images.containsKey("back")) return
        currentKey = key
        withContext(Dispatchers.Default) {
            val b = renderBack(back, w, h).asImageBitmap()
            withContext(Dispatchers.Main) { if (currentKey == key) images["back"] = b }
            // Plain cards first; courts take longest, so they come last.
            val ordered = codes.sortedBy { if (it[0] in "JQK" || it == "AS") 1 else 0 }
            for (code in ordered) {
                coroutineContext.ensureActive()
                if (currentKey != key) return@withContext
                val img = renderFace(deck, code, w, h).asImageBitmap()
                withContext(Dispatchers.Main) { if (currentKey == key) images[code] = img }
            }
        }
    }

    companion object {
        val ALL_CODES: List<String> = "CDHS".flatMap { s -> (1..13).map { r -> Card.rankCode(r) + s } }
    }
}
