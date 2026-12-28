package com.mochy.android.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun InterludeDotsRow(
    rightAligned: Boolean,
    progress: Float,
    active: Boolean,
    isIntro: Boolean = false,
) {
    val infinite = rememberInfiniteTransition(label = "dots")
    val clock by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "dotClock",
    )
    val effectiveRightAligned = if (isIntro) false else rightAligned
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = if (isIntro) 12.dp else 8.dp,
                bottom = if (isIntro) 10.dp else 8.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(
            11.dp,
            alignment = if (effectiveRightAligned) Alignment.End else Alignment.Start,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0..2) {
            val sliceStart = i / 3.0f
            val lit = ((progress - sliceStart) * 3.0f / 0.65f).coerceIn(0f, 1f)
            val bobDp = if (active) sin((clock * PI * 2.0) - i * 0.9).toFloat() * 2.2f else 0f
            val dotAlpha = 0.30f + 0.70f * lit
            Box(
                modifier = Modifier
                    .graphicsLayer { translationY = bobDp * density }
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = dotAlpha)),
            )
        }
    }
}
