package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.cast.WebOsRemoteKey
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

/**
 * Control TV (LG SSAP): cruceta, OK y atajos de menú nativo. Vive en su propia hoja
 * para que no compita con el panel ni con el transporte. Teclas de 48 dp con separación uniforme.
 */
@Composable
internal fun CastDpadSheetContent(
    onSendRemoteKey: (WebOsRemoteKey) -> Unit,
    commandNotice: String?,
) {
    val paneTitle = stringResource(R.string.cast_dpad_title)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm)
            .semantics { this.paneTitle = paneTitle },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        Text(
            text = stringResource(R.string.cast_dpad_title),
            style = MaterialTheme.typography.titleMedium,
            color = CinemaColors.TextPrimary,
        )
        commandNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.Danger,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            text = stringResource(R.string.cast_dpad_hint),
            style = MaterialTheme.typography.labelMedium,
            color = CinemaColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(CinemaSpacing.xxs))
        DpadKey(Icons.Default.KeyboardArrowUp, stringResource(R.string.cast_dpad_up)) {
            onSendRemoteKey(WebOsRemoteKey.UP)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DpadKey(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.cast_dpad_left)) {
                onSendRemoteKey(WebOsRemoteKey.LEFT)
            }
            DpadOkKey(stringResource(R.string.cast_dpad_ok)) {
                onSendRemoteKey(WebOsRemoteKey.ENTER)
            }
            DpadKey(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.cast_dpad_right)) {
                onSendRemoteKey(WebOsRemoteKey.RIGHT)
            }
        }
        DpadKey(Icons.Default.KeyboardArrowDown, stringResource(R.string.cast_dpad_down)) {
            onSendRemoteKey(WebOsRemoteKey.DOWN)
        }
        Spacer(Modifier.size(CinemaSpacing.xxs))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            DpadTextKey(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cast_dpad_back)) {
                onSendRemoteKey(WebOsRemoteKey.BACK)
            }
            DpadTextKey(Icons.Default.Info, stringResource(R.string.cast_dpad_info)) {
                onSendRemoteKey(WebOsRemoteKey.INFO)
            }
            DpadTextKey(Icons.Default.Home, stringResource(R.string.cast_dpad_home)) {
                onSendRemoteKey(WebOsRemoteKey.HOME)
            }
        }
    }
}

@Composable
private fun DpadKey(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .size(CinemaSizes.touchMin)
            .semantics { role = Role.Button },
        shape = CircleShape,
        color = CinemaColors.SurfaceElevated,
        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = CinemaColors.TextPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun DpadOkKey(description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .size(CinemaSizes.touchMin)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        shape = CircleShape,
        color = CinemaColors.PrimaryMuted,
        border = BorderStroke(1.dp, CinemaColors.Primary),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = "OK",
                style = MaterialTheme.typography.labelLarge,
                color = CinemaColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DpadTextKey(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
    ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(CinemaSpacing.xxs))
        Text(text = label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
