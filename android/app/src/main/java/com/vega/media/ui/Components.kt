package com.vega.media.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.vega.media.core.SPEEDS
import com.vega.media.core.formatSpeed

val LocalBaseUrl = staticCompositionLocalOf { "" }

fun libIcon(lib: String): ImageVector = when (lib) {
    "movies" -> Icons.Filled.Movie
    "series" -> Icons.Filled.Tv
    "audiobooks" -> Icons.Filled.Headphones
    else -> Icons.Filled.Folder
}

/** Brand mark: indigo squircle with a white play triangle, golden star and wave line. */
@Composable
fun VegaLogo(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(Color(0xFF7C86F2), Color(0xFF4F5BD5), Color(0xFF323DA8)),
                start = Offset.Zero,
                end = Offset(s, s),
            ),
            cornerRadius = CornerRadius(s * 0.235f, s * 0.235f),
        )
        val wave = Path().apply {
            moveTo(s * 0.203f, s * 0.711f)
            cubicTo(s * 0.316f, s * 0.767f, s * 0.413f, s * 0.767f, s * 0.5f, s * 0.711f)
            cubicTo(s * 0.587f, s * 0.767f, s * 0.684f, s * 0.767f, s * 0.797f, s * 0.711f)
        }
        drawPath(
            wave,
            Color.White.copy(alpha = 0.55f),
            style = Stroke(width = s * 0.053f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val play = Path().apply {
            moveTo(s * 0.391f, s * 0.284f)
            cubicTo(s * 0.391f, s * 0.248f, s * 0.430f, s * 0.226f, s * 0.461f, s * 0.245f)
            lineTo(s * 0.733f, s * 0.406f)
            cubicTo(s * 0.763f, s * 0.423f, s * 0.763f, s * 0.467f, s * 0.733f, s * 0.484f)
            lineTo(s * 0.461f, s * 0.645f)
            cubicTo(s * 0.430f, s * 0.664f, s * 0.391f, s * 0.642f, s * 0.391f, s * 0.606f)
            close()
        }
        drawPath(play, Color.White)
        val cx = s * 0.242f
        val cy = s * 0.15f
        val outer = s * 0.145f
        val inner = s * 0.048f
        val star = Path().apply {
            moveTo(cx, cy - outer)
            lineTo(cx + inner, cy - inner)
            lineTo(cx + outer, cy)
            lineTo(cx + inner, cy + inner)
            lineTo(cx, cy + outer)
            lineTo(cx - inner, cy + inner)
            lineTo(cx - outer, cy)
            lineTo(cx - inner, cy - inner)
            close()
        }
        drawPath(
            star,
            Brush.linearGradient(
                listOf(Color(0xFFFFE2A6), Color(0xFFE8A33D)),
                start = Offset(cx - outer, cy - outer),
                end = Offset(cx + outer, cy + outer),
            ),
        )
    }
}

/** Deterministic gradient used behind covers without artwork. */
fun placeholderBrush(seed: Int): Brush {
    val hue = (((seed % 360) + 360) % 360).toFloat()
    val a = Color.hsl(hue, 0.42f, 0.62f).copy(alpha = 0.92f)
    val b = Color.hsl((hue + 40f) % 360f, 0.45f, 0.45f).copy(alpha = 0.92f)
    return Brush.linearGradient(listOf(a, b, Color(0xFF1B1F3A).copy(alpha = 0.72f)))
}

/**
 * Cover image loaded through the pinned HTTPS client (Coil's singleton is
 * rebuilt on login). Falls back to a library-tinted gradient with an icon.
 */
@Composable
fun CoverArt(
    image: String?,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    seed: Int = 0,
    library: String = "",
    iconSize: Dp = 30.dp,
) {
    val base = LocalBaseUrl.current
    val model = when {
        image.isNullOrBlank() -> null
        image.startsWith("http") -> image
        else -> base + image
    }
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .clip(shape)
            .background(placeholderBrush(seed)),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null) {
            val context = LocalContext.current
            AsyncImage(
                model = ImageRequest.Builder(context).data(model).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                libIcon(library),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(color = color.copy(alpha = 0.14f), shape = RoundedCornerShape(50), modifier = modifier) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun NoticeBanner(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(color = color.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp), modifier = modifier.fillMaxWidth()) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

@Composable
fun LoadingBox(text: String = "正在加载…", modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ErrorBox(message: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            message.ifBlank { "加载失败，请重试" },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            Spacer(Modifier.height(14.dp))
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) { Text("重试") }
        }
    }
}

@Composable
fun EmptyBox(
    icon: ImageVector,
    title: String,
    desc: String = "",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), shape = RoundedCornerShape(18.dp)) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(14.dp).size(28.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (desc.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction, shape = RoundedCornerShape(12.dp)) { Text(actionLabel) }
        }
    }
}

/** Small header used above sections on the home page. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    trailing: String = "",
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Surface(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(9.dp)) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(6.dp).size(17.dp))
            }
            Spacer(Modifier.width(10.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing.isNotBlank()) {
            Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Seek bar that shows the scrub position while dragging and commits the seek
 * when the finger lifts. [onScrub] reports the dragged position (null when idle).
 */
@Composable
fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    onScrub: (Long?) -> Unit = {},
) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    val max = if (durationMs > 0) durationMs.toFloat() else 1f
    val shown = (scrub ?: positionMs.toFloat()).coerceIn(0f, max)
    Slider(
        value = shown,
        onValueChange = {
            scrub = it
            onScrub(it.toLong())
        },
        onValueChangeFinished = {
            val target = scrub
            scrub = null
            onScrub(null)
            if (target != null) onSeek(target.toLong())
        },
        enabled = enabled && durationMs > 0,
        valueRange = 0f..max,
        colors = SliderDefaults.colors(
            thumbColor = activeColor,
            activeTrackColor = activeColor,
            inactiveTrackColor = activeColor.copy(alpha = 0.22f),
            disabledThumbColor = activeColor.copy(alpha = 0.5f),
            disabledActiveTrackColor = activeColor.copy(alpha = 0.4f),
            disabledInactiveTrackColor = activeColor.copy(alpha = 0.15f),
        ),
        modifier = modifier,
    )
}

/** One-tap speed chips (1×, 1.25×, 1.5×, 1.75×, 2×). */
@Composable
fun SpeedChips(selected: Float, onSelect: (Float) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SPEEDS.forEach { rate ->
            FilterChip(
                selected = kotlin.math.abs(selected - rate) < 0.001f,
                onClick = { onSelect(rate) },
                label = { Text(formatSpeed(rate)) },
                shape = RoundedCornerShape(10.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

/** Full-width text button used for inline actions in lists. */
@Composable
fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) { Text(text) }
}

/** Thin progress line used on cards. */
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.18f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .clip(RoundedCornerShape(50))
                .background(color),
        )
    }
}

/** Clickable row wrapper with a ripple. */
@Composable
fun ClickableRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)) { content() }
}
