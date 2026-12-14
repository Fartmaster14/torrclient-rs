package com.torrclient.rs.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import kotlin.math.abs

private val PosterGradients: List<Pair<Color, Color>> = listOf(
    Color(0xFF1A2538) to Color(0xFF0E131B),
    Color(0xFF281D33) to Color(0xFF100E18),
    Color(0xFF1B2E2B) to Color(0xFF0D1514),
    Color(0xFF33221D) to Color(0xFF141010),
    Color(0xFF1D243A) to Color(0xFF0C101A),
    Color(0xFF2A261A) to Color(0xFF12110D),
)

@Composable
fun GeneratedPosterCard(
    hash: String,
    title: String,
    badge: String? = null,
    modifier: Modifier = Modifier,
    applyAspectRatio: Boolean = true,
    cornerRadius: Dp = 12.dp,
) {
    val pair = remember(hash) {
        val idx = abs(hash.hashCode()) % PosterGradients.size
        PosterGradients[idx]
    }
    val monogram = remember(title) {
        title.trim()
            .split(' ')
            .filter { it.isNotBlank() }
            .take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .joinToString("")
            .ifBlank { "TC" }
    }
    val shape = if (cornerRadius > 0.dp) RoundedCornerShape(cornerRadius) else RectangleShape
    val boxModifier = modifier
        .let { if (applyAspectRatio) it.aspectRatio(2f / 3f) else it }
        .background(Brush.linearGradient(listOf(pair.first, pair.second)), shape)
        .border(1.dp, CinemaColors.BorderSubtle, shape)
        .padding(12.dp)

    Box(
        modifier = boxModifier,
    ) {
        Text(
            text = monogram,
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
            color = CinemaColors.TextPrimary.copy(alpha = 0.14f),
            modifier = Modifier.align(Alignment.Center),
        )
        if (!badge.isNullOrBlank()) {
            Text(
                text = badge,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(CinemaColors.BgOverlay, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary.copy(alpha = 0.9f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(widthDp = 160, heightDp = 240)
@Composable
private fun GeneratedPosterCardPreview() {
    CinemaTheme {
        GeneratedPosterCard(
            hash = "2b3c4d5e6f7a8b9c0d",
            title = "Blade Runner 2049",
            badge = "1080p",
            modifier = Modifier.fillMaxSize(),
        )
    }
}
