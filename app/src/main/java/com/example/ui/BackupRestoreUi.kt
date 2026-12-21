package com.example.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.SlatePineCard
import com.example.ui.theme.SlatePineOutline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRestoreCard(viewModel: SentieroViewModel) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = SlatePineCard,
        border = BorderStroke(1.dp, SlatePineOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        BackupRestoreContent(
            viewModel = viewModel,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
fun BackupRestoreDialog(
    viewModel: SentieroViewModel,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                BackupRestoreContent(viewModel = viewModel)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
fun BackupRestoreContent(
    viewModel: SentieroViewModel,
    modifier: Modifier = Modifier
) {
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val busy by viewModel.backupBusy.collectAsStateWithLifecycle()

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri, restoreSettings = true)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) viewModel.linkAndSyncBackupFolder(uri)
    }

    val linkedLabel = remember(prefs.backupTreeUri) {
        prefs.backupTreeUri?.let { raw ->
            runCatching {
                Uri.decode(Uri.parse(raw).lastPathSegment ?: raw)
            }.getOrDefault(raw)
        }
    }

    val lastBackupLabel = remember(prefs.lastBackupMs) {
        if (prefs.lastBackupMs <= 0L) null
        else SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(prefs.lastBackupMs))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = CairnIcons.CloudSync,
                contentDescription = null,
                tint = GlacierTeal,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(R.string.backup_card_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }

        Text(
            text = stringResource(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) R.string.backup_desc_scoped
                else R.string.backup_desc_legacy
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (lastBackupLabel != null) {
            Text(
                text = stringResource(R.string.backup_last_sync, lastBackupLabel),
                style = MaterialTheme.typography.labelSmall,
                color = GlacierTeal
            )
        }

        // 1. Linked SAF Auto-Sync Folder
        if (linkedLabel == null) {
            OutlinedButton(
                onClick = { folderPickerLauncher.launch(null) },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("link_backup_folder_button")
            ) {
                Icon(CairnIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.backup_link_folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = GlacierTeal.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, GlacierTeal.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.backup_folder_connected, linkedLabel),
                        style = MaterialTheme.typography.labelMedium,
                        color = GlacierTeal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.syncLinkedBackupFolderNow() },
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.backup_sync_now), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { viewModel.restoreFromLinkedBackupFolder() },
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.backup_restore_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { folderPickerLauncher.launch(null) }, enabled = !busy) {
                            Text(stringResource(R.string.backup_change_folder))
                        }
                        TextButton(onClick = { viewModel.unlinkBackupFolder() }, enabled = !busy) {
                            Text(stringResource(R.string.backup_unlink_folder))
                        }
                    }
                }
            }
        }

        // 2. One-tap File Export & Restore
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                    exportFileLauncher.launch("cairn_backup_$stamp.json")
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AlpineOrange,
                    contentColor = Color(0xFF190801)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("export_full_backup_button")
            ) {
                Icon(CairnIcons.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.backup_export_file),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = { importFileLauncher.launch(arrayOf("*/*")) },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_full_backup_button")
            ) {
                Icon(CairnIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.backup_restore_file),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
