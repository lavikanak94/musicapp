package com.mochy.android.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import com.mochy.android.ui.theme.ArtworkPaletteExtractor
import com.mochy.android.ui.theme.MosaicPalette
import com.mochy.android.ui.theme.OkLab
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

// Exact AGSL port of /home/lavi/Musicapp/shaders/mesh15.frag (8-patch OKLab Voronoi mosaic + micro-dither).
private const val MESH_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uScrim;
uniform float uSharpness;
uniform float uBeat;
uniform float uLevel;
uniform float uBrightness;
uniform float3 uDeepLab;
uniform float3 uScrimRgb;
uniform float2 c0; uniform float2 c1; uniform float2 c2; uniform float2 c3;
uniform float2 c4; uniform float2 c5; uniform float2 c6; uniform float2 c7;
uniform float3 l0; uniform float3 l1; uniform float3 l2; uniform float3 l3;
uniform float3 l4; uniform float3 l5; uniform float3 l6; uniform float3 l7;

half3 linearToSrgb(float3 c) {
    float3 cl = clamp(c, 0.0, 1.0);
    float3 lo = 12.92 * cl;
    float3 hi = 1.055 * pow(cl, float3(1.0 / 2.4)) - 0.055;
    return half3(mix(hi, lo, step(cl, float3(0.0031308))));
}

float3 oklabToSrgb(float3 lab) {
    float l_ = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float m_ = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float s_ = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
    float l = l_ * l_ * l_;
    float m = m_ * m_ * m_;
    float s = s_ * s_ * s_;
    return float3(linearToSrgb(float3(
         4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    )));
}

float hash12(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uRes, float2(1.0));
    float aspect = uRes.x / max(uRes.y, 1.0);
    float t = uTime;

    float2 p = uv - 0.5;
    p.x *= aspect;
    p *= 1.0 - 0.025 * sin(t * 0.17) - 0.045 * uBeat;
    float warp = 0.10 + 0.10 * uLevel;
    p += warp * float2(sin(p.y * 2.6 + t * 0.41), cos(p.x * 2.2 - t * 0.37));
    p += 0.55 * warp * float2(sin((p.x + p.y) * 4.3 - t * 0.63), cos((p.x - p.y) * 3.9 + t * 0.57));

    float d0 = dot(p - c0, p - c0);
    float d1 = dot(p - c1, p - c1);
    float d2 = dot(p - c2, p - c2);
    float d3 = dot(p - c3, p - c3);
    float d4 = dot(p - c4, p - c4);
    float d5 = dot(p - c5, p - c5);
    float d6 = dot(p - c6, p - c6);
    float d7 = dot(p - c7, p - c7);

    float dmin = min(min(min(d0, d1), min(d2, d3)), min(min(d4, d5), min(d6, d7)));
    float tau = 0.13 / max(1.0, uSharpness);

    float w0 = exp(-(d0 - dmin) / tau);
    float w1 = exp(-(d1 - dmin) / tau);
    float w2 = exp(-(d2 - dmin) / tau);
    float w3 = exp(-(d3 - dmin) / tau);
    float w4 = exp(-(d4 - dmin) / tau);
    float w5 = exp(-(d5 - dmin) / tau);
    float w6 = exp(-(d6 - dmin) / tau);
    float w7 = exp(-(d7 - dmin) / tau);

    float wsum = w0 + w1 + w2 + w3 + w4 + w5 + w6 + w7;
    float3 lab = (l0 * w0 + l1 * w1 + l2 * w2 + l3 * w3 + l4 * w4 + l5 * w5 + l6 * w6 + l7 * w7) / max(wsum, 0.0001);

    float coreR = 0.22 + 0.06 * uBeat;
    float glow = exp(-dmin / (coreR * coreR));
    lab.x *= 0.70 + 0.38 * glow;
    float valley = smoothstep(0.18, 0.55, sqrt(dmin));
    lab = mix(lab, float3(max(0.06, uDeepLab.x * 0.65), uDeepLab.y, uDeepLab.z), valley * 0.55);
    lab.x *= 0.92 + 0.14 * uLevel + 0.10 * uBeat;
    lab.yz *= 0.96 + 0.22 * uLevel + 0.08 * uBrightness;
    lab.x = min(lab.x, 0.80);

    float3 rgb = oklabToSrgb(lab);
    float vig = 1.0 - 0.30 * smoothstep(0.34, 0.98, length((uv - 0.5) * float2(1.08, 1.00)));
    rgb *= vig;
    rgb = mix(rgb, uScrimRgb * 0.16, clamp(uScrim * 0.68, 0.0, 0.52));

    float grain = (hash12(fragCoord + fract(t) * 100.0) - 0.5) / 255.0;
    return half4(clamp(rgb + grain, 0.0, 1.0), 1.0);
}
"""

private val ORBIT_AMP = arrayOf(
    0.46f to 0.34f, 0.40f to 0.38f, 0.36f to 0.40f, 0.30f to 0.28f,
    0.44f to 0.40f, 0.38f to 0.30f, 0.42f to 0.36f, 0.34f to 0.42f,
)
private val ORBIT_FREQ = arrayOf(
    0.23f to 0.31f, 0.29f to 0.19f, 0.17f to 0.27f, 0.37f to 0.33f,
    0.21f to 0.25f, 0.27f to 0.35f, 0.19f to 0.23f, 0.33f to 0.21f,
)
private val ORBIT_PHASE = arrayOf(
    0.0f to 1.7f, 2.1f to 0.4f, 4.2f to 3.1f, 1.3f to 5.0f,
    3.4f to 2.2f, 5.1f to 4.4f, 0.7f to 3.8f, 2.8f to 0.9f,
)

private fun buildPatchTargets(palette: MosaicPalette): List<OkLab> {
    val cols = palette.meshColors.ifEmpty { listOf(palette.primary, palette.secondary) }
    val shares = if (palette.meshShares.size == cols.size) palette.meshShares else List(cols.size) { 1f / cols.size }
    val n = cols.size.coerceAtMost(8)
    val counts = IntArray(n) { 1 }
    var used = n
    val rema = ArrayList<Pair<Float, Int>>(n)
    for (i in 0 until n) {
        val extra = (shares[i] * 8f - 1f).coerceAtLeast(0f)
        val f = floor(extra).toInt()
        counts[i] += f
        used += f
        rema.add((extra - f) to i)
    }
    rema.sortByDescending { it.first }
    var r = 0
    while (used < 8) {
        counts[rema[r % n].second]++
        used++
        r++
    }
    while (used > 8) {
        val idx = counts.indices.maxBy { counts[it] }
        counts[idx]--
        used--
    }
    val out = ArrayList<OkLab>(8)
    var round = 0
    while (out.size < 8) {
        for (i in 0 until n) {
            if (out.size >= 8) break
            if (counts[i] > round) {
                val c = cols[i]
                out.add(ArtworkPaletteExtractor.rgbToOklab(c.red, c.green, c.blue))
            }
        }
        round++
    }
    return out
}

/**
 * Isolated mutable animation state read strictly inside Canvas's draw lambda
 * so 30/60fps mosaic motion triggers ZERO Compose tree recompositions!
 */
private class MeshClockState(initialLabs: List<OkLab>, initialDeep: OkLab) {
    val curLabs = Array(8) { initialLabs[it] }
    var deepCur: OkLab = initialDeep
    var driftTime: Float = 0f
    var beatPulse: Float = 0f
    var level: Float = 0.18f
    var brightness: Float = 0.15f
    var frameCounter by mutableIntStateOf(0)
}

@Composable
fun MeshBackdrop(
    palette: MosaicPalette,
    isPlaying: Boolean,
    scrim: Float = 0.18f,
    sharpness: Float = 3.2f,
    ambientMotion: String = "On",
    modifier: Modifier = Modifier,
) {
    val targetLabs = remember(palette) { buildPatchTargets(palette) }
    val deepTarget = remember(palette) {
        ArtworkPaletteExtractor.rgbToOklab(palette.deep.red, palette.deep.green, palette.deep.blue)
    }
    val anim = remember { MeshClockState(targetLabs, deepTarget) }

    val motionActive = when (ambientMotion.lowercase(java.util.Locale.US)) {
        "static" -> false
        "paused" -> isPlaying
        else -> true
    }

    LaunchedEffect(motionActive, isPlaying, targetLabs, deepTarget) {
        var lastNs = 0L
        var accumNs = 0L
        var settled = false
        // 15 fps draw-only clock matching desktop MeshBackdrop.qml -> silky & zero UI frame starvation!
        val stepIntervalNs = 66_666_666L
        while (isActive && !settled) {
            withFrameNanos { nowNs ->
                if (lastNs == 0L) {
                    lastNs = nowNs
                    return@withFrameNanos
                }
                val dtNs = (nowNs - lastNs).coerceIn(0L, 100_000_000L)
                lastNs = nowNs
                accumNs += dtNs
                if (accumNs < stepIntervalNs) return@withFrameNanos

                val dt = (accumNs / 1_000_000_000f).coerceAtMost(0.1f)
                accumNs = 0L
                val ease = 1f - exp(-dt / 0.35f)
                if (motionActive) {
                    val speed = if (isPlaying) 0.90f else 0.36f
                    anim.driftTime += dt * speed
                    anim.beatPulse = if (isPlaying) (0.5f + 0.5f * sin(anim.driftTime * 2.1f)) * 0.45f else 0f
                    anim.level = if (isPlaying) 0.54f + 0.12f * sin(anim.driftTime * 1.4f) else 0.22f
                    anim.brightness = if (isPlaying) 0.42f else 0.18f
                } else {
                    anim.beatPulse = 0f
                    anim.level = if (isPlaying) 0.48f else 0.20f
                    anim.brightness = if (isPlaying) 0.36f else 0.16f
                }
                var maxDelta = 0f
                for (i in 0 until 8) {
                    val cur = anim.curLabs[i]
                    val tgt = targetLabs[i]
                    val nl = cur.l + (tgt.l - cur.l) * ease
                    val na = cur.a + (tgt.a - cur.a) * ease
                    val nb = cur.b + (tgt.b - cur.b) * ease
                    maxDelta = maxOf(maxDelta, abs(nl - cur.l), abs(na - cur.a), abs(nb - cur.b))
                    anim.curLabs[i] = OkLab(nl, na, nb)
                }
                anim.deepCur = OkLab(
                    anim.deepCur.l + (deepTarget.l - anim.deepCur.l) * ease,
                    anim.deepCur.a + (deepTarget.a - anim.deepCur.a) * ease,
                    anim.deepCur.b + (deepTarget.b - anim.deepCur.b) * ease,
                )
                anim.frameCounter++
                if (!motionActive && maxDelta < 0.002f) {
                    settled = true
                }
            }
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { RuntimeShader(MESH_AGSL) }
        val brush = remember(shader) { ShaderBrush(shader) }
        // Exact match to desktop MeshBackdrop.qml: render mosaic at 1/4 resolution offscreen (16x fewer pixels!),
        // then let GPU bilinear filter upscale 4x -> eliminates UI frame starvation & jank!
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize(0.25f)
                    .graphicsLayer(
                        compositingStrategy = CompositingStrategy.Offscreen,
                        scaleX = 4.02f,
                        scaleY = 4.02f,
                    ),
            ) {
                @Suppress("UNUSED_VARIABLE")
                val tick = anim.frameCounter
                val t = anim.driftTime
                val aspect = (size.width / size.height.coerceAtLeast(1f)).coerceAtLeast(0.25f)
                val orbitX = maxOf(aspect, 0.72f)
                val orbitY = if (aspect < 0.72f) 1.24f else 1.0f
                shader.setFloatUniform("uRes", size.width, size.height)
                shader.setFloatUniform("uTime", t)
                shader.setFloatUniform("uScrim", scrim)
                shader.setFloatUniform("uSharpness", sharpness)
                shader.setFloatUniform("uBeat", anim.beatPulse)
                shader.setFloatUniform("uLevel", anim.level)
                shader.setFloatUniform("uBrightness", anim.brightness)
                shader.setFloatUniform("uDeepLab", anim.deepCur.l, anim.deepCur.a, anim.deepCur.b)
                shader.setFloatUniform("uScrimRgb", palette.deep.red, palette.deep.green, palette.deep.blue)
                for (i in 0 until 8) {
                    val cx = ORBIT_AMP[i].first * orbitX * sin(t * ORBIT_FREQ[i].first + ORBIT_PHASE[i].first)
                    val cy = ORBIT_AMP[i].second * orbitY * cos(t * ORBIT_FREQ[i].second + ORBIT_PHASE[i].second)
                    shader.setFloatUniform("c$i", cx, cy)
                    val l = anim.curLabs[i]
                    shader.setFloatUniform("l$i", l.l, l.a, l.b)
                }
                drawRect(brush = brush)
            }
        }
    } else {
        Canvas(modifier = modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(palette.primary, palette.secondary, palette.deep),
                ),
            )
        }
    }
}
