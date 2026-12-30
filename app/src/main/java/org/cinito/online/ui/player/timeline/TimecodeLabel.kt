package org.cinito.online.ui.player.timeline

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import org.cinito.online.R
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

/**
 * Tiempo mostrado junto a la pista; tocarlo abre "Ir a un tiempo" para llegar a un minuto exacto
 * sin depender del arrastre. [onJumpTo] recibe milisegundos ya validados.
 */
@Composable
internal fun TimecodeLabel(
    text: String,
    durationMs: Long,
    onJumpTo: (Long) -> Unit,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    onDialogOpenChange: (Boolean) -> Unit = {},
) {
    var dialogOpen by remember { mutableStateOf(false) }
    val jumpLabel = stringResource(R.string.timeline_jump_click)

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = CinemaSizes.touchMin)
            .clickable(
                enabled = durationMs > 0L,
                role = Role.Button,
                onClickLabel = jumpLabel,
                onClick = {
                    dialogOpen = true
                    onDialogOpenChange(true)
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = text, style = style, color = color)
    }

    if (dialogOpen) {
        JumpToTimeDialog(
            durationMs = durationMs,
            onConfirm = { targetMs ->
                dialogOpen = false
                onDialogOpenChange(false)
                onJumpTo(targetMs)
            },
            onDismiss = {
                dialogOpen = false
                onDialogOpenChange(false)
            },
        )
    }
}

/**
 * Diálogo "Ir a un tiempo". Acepta `85` (minutos), `M:SS` o `H:MM:SS`; valida formato y duración.
 */
@Composable
internal fun JumpToTimeDialog(
    durationMs: Long,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val parsedMs = TimelineScrubMath.parseTimecode(input)
    val errorText = when {
        input.isBlank() -> null
        parsedMs == null -> stringResource(R.string.timeline_jump_error_format)
        durationMs > 0L && parsedMs > durationMs -> stringResource(R.string.timeline_jump_error_range)
        else -> null
    }
    val canConfirm = parsedMs != null && errorText == null

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        titleContentColor = CinemaColors.TextPrimary,
        title = { Text(stringResource(R.string.timeline_jump_title)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                isError = errorText != null,
                label = { Text(stringResource(R.string.timeline_jump_hint)) },
                supportingText = { if (errorText != null) Text(errorText) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { parsedMs?.let { if (canConfirm) onConfirm(it) } },
                ),
                modifier = Modifier.padding(top = CinemaSpacing.xxs),
            )
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = { if (parsedMs != null) onConfirm(parsedMs) },
                modifier = Modifier.defaultMinSize(minHeight = CinemaSizes.touchMin),
            ) {
                Text(stringResource(R.string.timeline_jump_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = CinemaSizes.touchMin),
            ) {
                Text(stringResource(R.string.timeline_jump_cancel))
            }
        },
    )
}
