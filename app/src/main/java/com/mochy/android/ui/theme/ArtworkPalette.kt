package com.mochy.android.ui.theme

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class OkLab(val l: Float, val a: Float, val b: Float)

data class MosaicPalette(
    val deep: Color = Color(0xFF0B0C10),
    val primary: Color = Color(0xFF181A22),
    val secondary: Color = Color(0xFF232433),
    val complement: Color = Color(0xFF151C24),
    val highlight: Color = Color(0xFFD8DCE8),
    val meshColors: List<Color> = listOf(Color(0xFF1D2029), Color(0xFF2A2E3B)),
    val meshShares: List<Float> = listOf(0.6f, 0.4f),
    val hasArtwork: Boolean = false,
    val isMonochrome: Boolean = true,
)

/**
 * Exact Kotlin port of desktop /home/lavi/Musicapp/src/theme/ArtworkPalette.cpp:
 * deterministic 12-cluster weighted k-means in OKLab with gamut-preserving chroma fit,
 * picking up to 4 real cover colours shared proportionally across the 8 Voronoi mosaic patches.
 */
object ArtworkPaletteExtractor {
    private const val K_CLUSTERS = 12
    private const val CHROMATIC_THRESHOLD = 0.035f
    private const val DARK_NEUTRAL_MAX_L = 0.32f

    fun extract(bitmap: Bitmap?): MosaicPalette {
        if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) return MosaicPalette()
        val scaled = Bitmap.createScaledBitmap(bitmap, 96, 96, true)
        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        if (scaled !== bitmap) scaled.recycle()
        return extractFromArgb(pixels)
    }

    fun extractFromArgb(argbPixels: IntArray): MosaicPalette {
        if (argbPixels.isEmpty()) return MosaicPalette()
        val samples = ArrayList<Pair<OkLab, Float>>(argbPixels.size)
        for (px in argbPixels) {
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            val lab = rgbToOklab(r, g, b)
            val w = 1f + 6f * min(chroma(lab), 0.15f)
            samples.add(lab to w)
        }

        val k = min(K_CLUSTERS, samples.size)
        val centroids = ArrayList<OkLab>(k)
        var firstIdx = 0
        for (i in 1 until samples.size) {
            if (samples[i].second > samples[firstIdx].second) firstIdx = i
        }
        centroids.add(samples[firstIdx].first)

        val minDist = FloatArray(samples.size) { Float.MAX_VALUE }
        while (centroids.size < k) {
            var nextIdx = 0
            var best = -1f
            val last = centroids.last()
            for (i in samples.indices) {
                val d = distSq(samples[i].first, last)
                if (d < minDist[i]) minDist[i] = d
                val score = minDist[i] * samples[i].second
                if (score > best) {
                    best = score
                    nextIdx = i
                }
            }
            centroids.add(samples[nextIdx].first)
        }

        val cWeight = FloatArray(k)
        val sL = FloatArray(k)
        val sA = FloatArray(k)
        val sB = FloatArray(k)
        repeat(12) {
            cWeight.fill(0f)
            sL.fill(0f)
            sA.fill(0f)
            sB.fill(0f)
            for ((lab, w) in samples) {
                var bestC = 0
                var bestD = distSq(lab, centroids[0])
                for (c in 1 until k) {
                    val d = distSq(lab, centroids[c])
                    if (d < bestD) {
                        bestD = d
                        bestC = c
                    }
                }
                cWeight[bestC] += w
                sL[bestC] += lab.l * w
                sA[bestC] += lab.a * w
                sB[bestC] += lab.b * w
            }
            for (c in 0 until k) {
                if (cWeight[c] > 1e-6f) {
                    centroids[c] = OkLab(sL[c] / cWeight[c], sA[c] / cWeight[c], sB[c] / cWeight[c])
                }
            }
        }

        val totalWeight = cWeight.sum().coerceAtLeast(1e-6f)
        data class Cluster(val lab: OkLab, var share: Float)

        val clusters = ArrayList<Cluster>(k)
        for (c in 0 until k) {
            if (cWeight[c] > 1e-6f) clusters.add(Cluster(centroids[c], cWeight[c] / totalWeight))
        }
        clusters.sortByDescending { it.share }
        if (clusters.isEmpty()) return MosaicPalette()

        val chosen = ArrayList<Cluster>(4)
        for (c in clusters) {
            val isChromatic = chroma(c.lab) >= CHROMATIC_THRESHOLD
            if (!isChromatic && c.lab.l > DARK_NEUTRAL_MAX_L) continue
            val toned = meshTone(c.lab)
            var merged = false
            for (ch in chosen) {
                if (distSq(meshTone(ch.lab), toned) < 0.06f * 0.06f) {
                    ch.share += c.share
                    merged = true
                    break
                }
            }
            if (!merged && chosen.size < 4) chosen.add(c.copy())
        }

        val darkest = clusters.minBy { it.lab.l }
        if (chosen.isEmpty()) chosen.add(Cluster(darkest.lab, 1f))
        if (chosen.size == 1) {
            val second = meshTone(chosen[0].lab).let {
                val maxL = if (chroma(it) >= CHROMATIC_THRESHOLD) 0.62f else 0.34f
                fitToSrgbGamut(it.copy(l = min(it.l + 0.12f, maxL)))
            }
            chosen[0].share = 0.6f
            chosen.add(Cluster(second, 0.4f))
        }

        val shareSum = chosen.sumOf { it.share.toDouble() }.toFloat().coerceAtLeast(1e-6f)
        val meshColors = chosen.map { oklabToColor(meshTone(it.lab)) }
        val meshShares = chosen.map { it.share / shareSum }
        val isMono = chosen.none { chroma(it.lab) >= CHROMATIC_THRESHOLD }

        // Exact desktop ArtworkPalette.cpp shadow, roles, highlight, and luminance caps.
        val deepRaw = fitToSrgbGamut(
            OkLab(
                min(darkest.lab.l, 0.13f),
                darkest.lab.a * 0.8f,
                darkest.lab.b * 0.8f,
            ),
        )
        val mostChromatic = chosen.maxBy { chroma(it.lab) }.lab
        val hiLab = fitToSrgbGamut(mostChromatic.copy(l = max(mostChromatic.l, 0.66f).coerceIn(0f, 0.80f)))

        fun roleAt(i: Int): OkLab = chosen[min(i, chosen.lastIndex)].lab
        return MosaicPalette(
            deep = capLuminanceKeepChroma(oklabToColor(deepRaw), 0.024f),
            primary = capLuminanceKeepChroma(oklabToColor(meshTone(roleAt(0))), 0.18f),
            secondary = capLuminanceKeepChroma(oklabToColor(meshTone(roleAt(1))), 0.30f),
            complement = capLuminanceKeepChroma(oklabToColor(meshTone(roleAt(2))), 0.24f),
            highlight = oklabToColor(hiLab),
            meshColors = meshColors,
            meshShares = meshShares,
            hasArtwork = true,
            isMonochrome = isMono,
        )
    }

    private fun relativeLuminance(c: Color): Double =
        0.2126 * toLinear(c.red) + 0.7152 * toLinear(c.green) + 0.0722 * toLinear(c.blue)

    private fun capLuminanceKeepChroma(src: Color, maxLum: Float): Color {
        var c = src
        val hsv = FloatArray(3)
        val r = c.red
        val g = c.green
        val b = c.blue
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        var l = (maxC + minC) * 0.5f
        val sat = if (delta < 1e-6f) 0f else delta / (1f - kotlin.math.abs(2f * l - 1f)).coerceAtLeast(1e-6f)
        val hue = when {
            delta < 1e-6f -> 0.62f * 360f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        hsv[0] = hue
        hsv[1] = sat
        var guard = 0
        while (relativeLuminance(c) > maxLum && l > 0.02f && guard++ < 18) {
            l = max(0.02f, l * 0.86f)
            c = Color.hsl(hue, sat.coerceIn(0f, 1f), l.coerceIn(0f, 1f), 1f)
        }
        return c
    }

    private fun meshTone(src: OkLab): OkLab {
        val c = chroma(src)
        val toned = if (c >= CHROMATIC_THRESHOLD) {
            val boosted = min(c * 1.25f, max(c, 0.20f))
            val scale = boosted / c
            OkLab(src.l.coerceIn(0.24f, 0.62f), src.a * scale, src.b * scale)
        } else {
            OkLab(src.l.coerceIn(0.12f, 0.30f), src.a, src.b)
        }
        return fitToSrgbGamut(toned)
    }

    private fun toLinear(c: Float): Double =
        if (c <= 0.04045f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun toSrgb(c: Double): Float {
        val cl = c.coerceIn(0.0, 1.0)
        return (if (cl <= 0.0031308) 12.92 * cl else 1.055 * cl.pow(1.0 / 2.4) - 0.055).toFloat()
    }

    fun rgbToOklab(r: Float, g: Float, b: Float): OkLab {
        val lr = toLinear(r)
        val lg = toLinear(g)
        val lb = toLinear(b)
        val l = cbrt(max(0.0, 0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb))
        val m = cbrt(max(0.0, 0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb))
        val s = cbrt(max(0.0, 0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb))
        return OkLab(
            (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s).toFloat(),
            (1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s).toFloat(),
            (0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s).toFloat(),
        )
    }

    private fun inGamut(c: OkLab): Boolean {
        val l_ = c.l + 0.3963377774 * c.a + 0.2158037573 * c.b
        val m_ = c.l - 0.1055613458 * c.a - 0.0638541728 * c.b
        val s_ = c.l - 0.0894841775 * c.a - 1.2914855480 * c.b
        val l = l_ * l_ * l_
        val m = m_ * m_ * m_
        val s = s_ * s_ * s_
        val r = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
        val g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
        val b = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
        val eps = 1e-4
        return r >= -eps && r <= 1.0 + eps && g >= -eps && g <= 1.0 + eps && b >= -eps && b <= 1.0 + eps
    }

    private fun fitToSrgbGamut(c: OkLab): OkLab {
        if (inGamut(c)) return c
        var lo = 0f
        var hi = 1f
        repeat(18) {
            val mid = 0.5f * (lo + hi)
            if (inGamut(OkLab(c.l, c.a * mid, c.b * mid))) lo = mid else hi = mid
        }
        return OkLab(c.l, c.a * lo, c.b * lo)
    }

    fun oklabToColor(c: OkLab): Color {
        val l_ = c.l + 0.3963377774 * c.a + 0.2158037573 * c.b
        val m_ = c.l - 0.1055613458 * c.a - 0.0638541728 * c.b
        val s_ = c.l - 0.0894841775 * c.a - 1.2914855480 * c.b
        val l = l_ * l_ * l_
        val m = m_ * m_ * m_
        val s = s_ * s_ * s_
        return Color(
            red = toSrgb(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
            green = toSrgb(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
            blue = toSrgb(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s),
            alpha = 1f,
        )
    }

    private fun chroma(c: OkLab): Float = hypot(c.a, c.b)

    private fun distSq(x: OkLab, y: OkLab): Float {
        val dl = x.l - y.l
        val da = x.a - y.a
        val db = x.b - y.b
        return 0.45f * dl * dl + da * da + db * db
    }
}
