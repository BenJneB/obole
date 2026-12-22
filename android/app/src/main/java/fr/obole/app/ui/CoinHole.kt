package fr.obole.app.ui

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import coil3.size.Size
import coil3.transform.Transformation

/**
 * Trou central d'une pièce percée (5 et 50 yen…) rendu transparent : les images Numista sont des JPEG sur fond blanc,
 * que le cercle retire autour de la pièce mais pas au milieu.
 */
object CoinHoleTransformation : Transformation() {
    override val cacheKey = "coin-hole-v1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        input.getPixels(pixels, 0, width, 0, 0, width, height)
        if (!clearCentralHole(pixels, width, height)) return input
        return createBitmap(width, height).apply {
            setHasAlpha(true)
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }
}

/**
 * Rend transparents ([pixels] ARGB, modifiés en place) les pixels blancs reliés au centre de l'image, s'ils forment un
 * trou : zone fermée (qui ne touche pas le bord, sinon c'est le fond ou une pièce claire) et petite (au plus
 * [MAX_HOLE_SHARE] de l'image). Vrai si un trou a été retiré ; sinon [pixels] reste intact.
 */
internal fun clearCentralHole(pixels: IntArray, width: Int, height: Int): Boolean {
    if (width < 3 || height < 3) return false
    val start = (height / 2) * width + width / 2
    if (!isBackground(pixels[start])) return false
    val inHole = BooleanArray(pixels.size)
    val stack = IntArray(pixels.size)
    var top = 0
    var count = 0
    inHole[start] = true
    stack[top++] = start
    val limit = (pixels.size * MAX_HOLE_SHARE).toInt()
    while (top > 0) {
        val index = stack[--top]
        val x = index % width
        val y = index / width
        if (x == 0 || y == 0 || x == width - 1 || y == height - 1) return false
        if (++count > limit) return false
        for (next in intArrayOf(index - 1, index + 1, index - width, index + width)) {
            if (!inHole[next] && isBackground(pixels[next])) {
                inHole[next] = true
                stack[top++] = next
            }
        }
    }
    for (i in pixels.indices) if (inHole[i]) pixels[i] = 0
    return true
}

/** Blanc du fond Numista, à la compression JPEG près : clair et sans teinte. */
private fun isBackground(argb: Int): Boolean {
    val r = argb shr 16 and 0xFF
    val g = argb shr 8 and 0xFF
    val b = argb and 0xFF
    return minOf(r, g, b) >= 230 && maxOf(r, g, b) - minOf(r, g, b) <= 20
}

private const val MAX_HOLE_SHARE = 0.15
