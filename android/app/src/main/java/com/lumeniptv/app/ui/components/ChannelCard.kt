package com.lumeniptv.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lumeniptv.app.data.Channel
import com.lumeniptv.app.ui.theme.LumenColors
import kotlin.math.abs

@Composable
fun ChannelCard(
    channel: Channel,
    indexNumber: Int,
    isActive: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = if (isActive) LumenColors.ActiveTint else LumenColors.Surface
    val borderColor = if (isActive) LumenColors.Accent.copy(alpha = 0.6f) else LumenColors.Hairline

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isActive) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(32.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(LumenColors.Accent)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            // Channel Logo or Monogram Squircle
            ChannelLogoBadge(channel = channel, sizeDp = 44)

            Spacer(modifier = Modifier.width(12.dp))

            // Channel Name + Category + Source Host
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = channel.name,
                    color = if (isActive) LumenColors.Accent else LumenColors.TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val hostPart = channel.sourceHost()?.let { " · $it" } ?: ""
                Text(
                    text = "%02d · %s%s".format(indexNumber, channel.group, hostPart),
                    color = if (isActive) LumenColors.Accent.copy(alpha = 0.8f) else LumenColors.TextDim,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = if (isFavorite) "Quitar favorito" else "Añadir favorito",
                    tint = if (isFavorite) LumenColors.Gold else LumenColors.TextDim,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun ChannelLogoBadge(channel: Channel, sizeDp: Int) {
    var logoFailed by remember(channel.logo) { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(shape)
            .background(
                if (!channel.logo.isNullOrBlank() && !logoFailed) {
                    Color(0xFF0A0E16)
                } else {
                    monogramColor(channel.group)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!channel.logo.isNullOrBlank() && !logoFailed) {
            AsyncImage(
                model = channel.logo,
                contentDescription = channel.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
                onError = { logoFailed = true }
            )
        } else {
            Text(
                text = channel.initials(),
                color = Color.White,
                fontSize = (sizeDp * 0.31f).sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

fun monogramColor(seed: String): Color {
    val palette = listOf(
        Color(0xFF0E7490),
        Color(0xFF4F46E5),
        Color(0xFF9333EA),
        Color(0xFFDB2777),
        Color(0xFF059669),
        Color(0xFFD97706)
    )
    return palette[abs(seed.hashCode()) % palette.size]
}
