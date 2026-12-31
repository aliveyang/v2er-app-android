package me.ghui.v2er.v3.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

@Composable
fun UserAvatar(
    avatarUrl: String,
    contentDescription: String? = null,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier,
    fallbackText: String = "",
    onClick: (() -> Unit)? = null,
) {
    val containerModifier = modifier
        .size(size)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .let { base ->
            if (onClick != null) base.clickable(onClick = onClick) else base
        }

    val normalizedUrl = remember(avatarUrl) {
        val trimmed = avatarUrl.trim()
        if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    }
    var loadFailed by remember(normalizedUrl) { mutableStateOf(false) }

    Box(
        modifier = containerModifier,
        contentAlignment = Alignment.Center,
    ) {
        if (normalizedUrl.isNotBlank() && !loadFailed) {
            val context = LocalContext.current
            val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
            val request = remember(normalizedUrl, sizePx, context) {
                ImageRequest.Builder(context)
                    .data(normalizedUrl)
                    .size(sizePx, sizePx)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { loadFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val initial = fallbackText.trim().take(1).uppercase()
            if (initial.isNotEmpty()) {
                val fontSize = (size.value * 0.44f).coerceIn(9f, 22f).sp
                Text(
                    text = initial,
                    fontSize = fontSize,
                    lineHeight = fontSize,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(size * 0.56f),
                )
            }
        }
    }
}
