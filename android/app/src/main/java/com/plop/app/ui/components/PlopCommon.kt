package com.plop.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plop.app.data.model.AgentPolicy
import com.plop.app.data.model.Formatters
import com.plop.app.ui.theme.PondColors
import com.plop.app.ui.theme.jobStatusStyle
import com.plop.app.ui.theme.tagColor
import com.plop.app.ui.theme.tagSoftColor
import java.time.Instant

@Composable
fun PondCard(
    modifier: Modifier = Modifier,
    containerColor: Color = PondColors.Surface,
    borderColor: Color = PondColors.Border,
    borderWidth: Dp = 1.5.dp,
    cornerRadius: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun StatusPill(
    status: String,
    modifier: Modifier = Modifier,
) {
    val style = jobStatusStyle(status)
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(style.bg)
            .border(1.dp, style.border, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(style.fg),
        )
        Text(
            text = style.label,
            color = style.fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun TagChip(
    label: String,
    colorName: String? = null,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val dot = tagColor(colorName)
    val bg = if (selected) dot else tagSoftColor(colorName)
    val fg = if (selected) Color.White else PondColors.Ink
    val borderColor = if (selected) dot else PondColors.Border
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.25.dp, borderColor, CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (selected) Color.White else dot),
        )
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun VisibilityBadge(visibility: String, modifier: Modifier = Modifier) {
    val isHousehold = visibility == "household"
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (isHousehold) PondColors.TealSoft else PondColors.Well)
            .border(1.dp, if (isHousehold) Color(0xFF99F6E4) else PondColors.Border, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = if (isHousehold) "Household" else "Private",
            color = if (isHousehold) PondColors.TealDark else PondColors.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun InfoBanner(
    text: String,
    icon: ImageVector? = null,
    isError: Boolean = false,
    isSuccess: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        isError -> PondColors.RoseSoft
        isSuccess -> PondColors.MatchaSoft
        else -> PondColors.TealSoft
    }
    val fg = when {
        isError -> PondColors.Rose
        isSuccess -> PondColors.MatchaDark
        else -> PondColors.TealDark
    }
    val border = when {
        isError -> Color(0xFFFECDD3)
        isSuccess -> Color(0xFFBBF7D0)
        else -> Color(0xFF99F6E4)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        }
        Text(text = text, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp))
    }
}

@Composable
fun WorkerPresenceChip(policies: List<AgentPolicy>, modifier: Modifier = Modifier) {
    val workers = policies.filter { it.mode == "worker" }
    val nowMs = System.currentTimeMillis()
    val onlineWorker = workers.firstOrNull { w ->
        val seen = w.last_seen_utc?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        seen != null && (nowMs - seen) < 120_000L
    }
    val latestSeen = workers.mapNotNull { it.last_seen_utc }.maxOrNull()
    val dotColor = if (onlineWorker != null) PondColors.Matcha else PondColors.Koi
    val text = when {
        onlineWorker != null -> "${onlineWorker.label.ifBlank { "Agent" }} online"
        workers.isEmpty() -> "No worker paired"
        latestSeen != null -> "Waiting · seen ${Formatters.formatRelativeTime(latestSeen)}"
        else -> "Agent offline — jobs wait"
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(PondColors.Surface)
            .border(1.25.dp, PondColors.Border, CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = text,
            color = PondColors.Ink,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun EmptyPondCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    PondCard(
        modifier = modifier,
        containerColor = PondColors.Well.copy(alpha = 0.65f),
        borderColor = PondColors.Border,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
            if (action != null) {
                Spacer(Modifier.size(4.dp))
                action()
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            if (!subtitle.isNullOrBlank()) {
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}
