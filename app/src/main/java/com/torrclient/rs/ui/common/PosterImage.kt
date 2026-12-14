package com.torrclient.rs.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Size
import com.torrclient.rs.ui.theme.CinemaColors

@Composable
fun PosterImage(
    posterUrl: String,
    hash: String,
    title: String,
    badge: String? = null,
    modifier: Modifier = Modifier,
    downsampleSize: Size = Size(300, 450),
    applyAspectRatio: Boolean = true,
    cornerRadius: Dp = 12.dp,
) {
    val context = LocalContext.current
    var isError by remember(posterUrl) { mutableStateOf(false) }

    if (posterUrl.isBlank() || isError) {
        GeneratedPosterCard(
            hash = hash,
            title = title,
            badge = badge,
            modifier = modifier,
            applyAspectRatio = applyAspectRatio,
            cornerRadius = cornerRadius,
        )
        return
    }

    val request = remember(posterUrl, downsampleSize, context) {
        ImageRequest.Builder(context)
            .data(posterUrl)
            .size(downsampleSize)
            .precision(Precision.INEXACT)
            .build()
    }
    var imageModifier = modifier
    if (applyAspectRatio) {
        imageModifier = imageModifier.aspectRatio(2f / 3f)
    }
    imageModifier = if (cornerRadius > 0.dp) {
        val shape = RoundedCornerShape(cornerRadius)
        imageModifier
            .clip(shape)
            .background(CinemaColors.BgSurface, shape)
    } else {
        imageModifier.background(CinemaColors.BgSurface)
    }

    AsyncImage(
        model = request,
        contentDescription = title,
        contentScale = ContentScale.Crop,
        onError = { isError = true },
        modifier = imageModifier,
    )
}
