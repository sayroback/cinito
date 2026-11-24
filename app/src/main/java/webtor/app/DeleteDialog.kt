package webtor.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.cinito.online.R

@Composable
fun DeleteDialog(
    @Suppress("UNUSED_PARAMETER") title: String,
    @Suppress("UNUSED_PARAMETER") onKeepFiles: () -> Unit = {},
    onEraseFiles: () -> Unit,
    onDismiss: () -> Unit,
    freedBytes: Long = 0L,
    inMyList: Boolean = true,
) {
    val sizeText = formatBytes(freedBytes.coerceAtLeast(0L))
    val bodyRes = if (inMyList) {
        R.string.dialog_delete_body
    } else {
        R.string.dialog_delete_body_not_in_list
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = stringResource(R.string.dialog_delete_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Text(text = stringResource(bodyRes, sizeText))
        },
        confirmButton = {
            TextButton(onClick = onEraseFiles) {
                Text(
                    text = stringResource(R.string.dialog_delete_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_delete_cancel))
            }
        },
    )
}

@Composable
fun ClearAllDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = stringResource(R.string.dialog_delete_all_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Text(text = stringResource(R.string.dialog_delete_all_body))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.dialog_delete_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_delete_cancel))
            }
        },
    )
}
