package org.cinito.online.ui.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular

/**
 * Compact, unified inline action row placed directly above torrent results in both
 * CatalogDetailsScreen and SearchScreen. Takes the first N items of the current
 * UI-sorted list when probing.
 */
@Composable
fun SwarmScanBar(
    scan: SwarmScanState,
    resultCount: Int,
    visibleCount: Int? = null,
    probingActive: Boolean,
    hasPendingReorder: Boolean,
    onStartScan: ((Int) -> Unit)?,
    onPauseScan: (() -> Unit)?,
    onResumeScan: (() -> Unit)?,
    onDiagnoseTop: (() -> Unit)?,
    onApplyReorder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CinemaSizes.touchMin),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                onStartScan != null && scan.status == SwarmScanStatus.Idle -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(3, 5).forEach { n ->
                            ScanActionChip(
                                label = "▶ Probar $n",
                                borderColor = CinemaColors.Secondary.copy(alpha = 0.45f),
                                containerColor = CinemaColors.Secondary.copy(alpha = 0.14f),
                                textColor = CinemaColors.Secondary,
                                enabled = true,
                                onClick = { onStartScan(n) },
                            )
                        }
                    }
                }

                onStartScan != null && scan.status == SwarmScanStatus.Running -> {
                    ScanActionChip(
                        label = "⏸ Pausar · ${scan.done}/${scan.total}",
                        borderColor = CinemaColors.Gold.copy(alpha = 0.5f),
                        containerColor = CinemaColors.Gold.copy(alpha = 0.16f),
                        textColor = CinemaColors.Gold,
                        enabled = onPauseScan != null,
                        onClick = { onPauseScan?.invoke() },
                    )
                }

                onStartScan != null && scan.status == SwarmScanStatus.Paused -> {
                    ScanActionChip(
                        label = "▶ Siguientes · ${scan.done}/${scan.total} ✓${scan.ok}",
                        borderColor = CinemaColors.Secondary.copy(alpha = 0.45f),
                        containerColor = CinemaColors.Secondary.copy(alpha = 0.14f),
                        textColor = CinemaColors.Secondary,
                        enabled = onResumeScan != null,
                        onClick = { onResumeScan?.invoke() },
                    )
                }

                onStartScan != null && scan.status == SwarmScanStatus.Completed -> {
                    Text(
                        text = "✓ ${scan.done}/${scan.total} probadas",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = CinemaColors.Secondary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                onDiagnoseTop != null -> {
                    ScanActionChip(
                        label = if (probingActive) "Probando…" else "▶ Probar 3",
                        borderColor = (if (probingActive) CinemaColors.Gold else CinemaColors.Secondary).copy(alpha = 0.5f),
                        containerColor = (if (probingActive) CinemaColors.Gold else CinemaColors.Secondary).copy(alpha = 0.14f),
                        textColor = if (probingActive) CinemaColors.Gold else CinemaColors.Secondary,
                        enabled = !probingActive,
                        onClick = { if (!probingActive) onDiagnoseTop() },
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            ) {
                Text(
                    text = when {
                        onStartScan != null && scan.status != SwarmScanStatus.Idle -> "✓ ${scan.ok} · ✗ ${scan.dead}"
                        visibleCount != null -> resultsCounter(found = resultCount, visible = visibleCount)
                        else -> "$resultCount opciones"
                    },
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = CinemaColors.TextSecondary,
                    maxLines = 1,
                )
                if (hasPendingReorder) {
                    ScanActionChip(
                        label = "Aplicar reorden",
                        borderColor = CinemaColors.Primary.copy(alpha = 0.5f),
                        containerColor = CinemaColors.PrimaryMuted,
                        textColor = CinemaColors.PrimarySoft,
                        enabled = true,
                        onClick = onApplyReorder,
                    )
                }
            }
        }

        if (onStartScan != null && scan.status == SwarmScanStatus.Running) {
            LinearProgressIndicator(
                progress = { if (scan.total > 0) scan.done.toFloat() / scan.total.toFloat() else 0f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CinemaSpacing.hair),
                color = CinemaColors.Secondary,
                trackColor = CinemaColors.SurfaceBright,
            )
        }
    }
}

/** Encontrados = total tras filtros. Visibles = lo que la lista muestra (ancla de scroll). */
private fun resultsCounter(found: Int, visible: Int): String {
    val foundLabel = if (found == 1) "1 encontrado" else "$found encontrados"
    if (visible == found) return foundLabel
    val visibleLabel = if (visible == 1) "1 visible" else "$visible visibles"
    return "$foundLabel · $visibleLabel"
}

@Composable
private fun ScanActionChip(
    label: String,
    borderColor: Color,
    containerColor: Color,
    textColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(CinemaRadius.sm),
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = textColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = CinemaSpacing.sm, vertical = 6.dp),
            )
        }
    }
}
