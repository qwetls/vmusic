package com.xeylabs.vmusic.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xeylabs.vmusic.R
import com.xeylabs.vmusic.data.update.UpdateException
import com.xeylabs.vmusic.data.update.UpdateInfo
import com.xeylabs.vmusic.data.update.UpdateManager
import com.xeylabs.vmusic.ui.theme.Typography
import com.xeylabs.vmusic.ui.theme.VmusicAppTheme
import kotlinx.coroutines.launch
import java.io.File

private sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(val progress: Float) : UpdateDownloadState
    data class Ready(val file: File) : UpdateDownloadState
    data class NeedsPermission(val file: File) : UpdateDownloadState
    data class Error(val message: String) : UpdateDownloadState
}

@Composable
fun UpdateDialog(
    updateInfo: UpdateInfo,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = VmusicAppTheme.colors
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val updateManager = remember { UpdateManager.getInstance(context) }
    var downloadState by remember { mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle) }
    val isDownloading = downloadState is UpdateDownloadState.Downloading

    fun startDownload() {
        downloadState = UpdateDownloadState.Downloading(0f)
        scope.launch {
            try {
                val file = updateManager.downloadUpdate(updateInfo) { progress ->
                    downloadState = UpdateDownloadState.Downloading(progress)
                }
                downloadState = UpdateDownloadState.Ready(file)
            } catch (e: UpdateException) {
                downloadState = UpdateDownloadState.Error(
                    e.message ?: context.getString(R.string.update_download_failed)
                )
            } catch (e: Exception) {
                downloadState = UpdateDownloadState.Error(
                    context.getString(R.string.update_download_failed)
                )
            }
        }
    }

    fun installDownloaded(file: File) {
        if (!updateManager.hasInstallPermission()) {
            downloadState = UpdateDownloadState.NeedsPermission(file)
            return
        }
        try {
            updateManager.installApk(file)
        } catch (e: Exception) {
            downloadState = UpdateDownloadState.Error(
                context.getString(R.string.update_download_failed)
            )
        }
    }

    Dialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .clip(RoundedCornerShape(24.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(24.dp))
                .padding(24.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.dp, colors.border, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NewReleases,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column {
                        Text(
                            text = stringResource(R.string.update_available),
                            style = Typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "vmusic v${updateInfo.versionName}",
                            style = Typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = colors.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                when (val state = downloadState) {
                    is UpdateDownloadState.Idle -> {
                        if (updateInfo.releaseNotes.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.update_whats_new),
                                style = Typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                color = colors.textMuted
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((130).dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.card)
                                    .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                                    .padding(12.dp)
                                    .verticalScroll(scrollState)
                            ) {
                                Text(
                                    text = updateInfo.releaseNotes,
                                    style = Typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
                                    color = colors.textPrimary
                                )
                            }

                            Spacer(modifier = Modifier.height(20.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = stringResource(R.string.update_later),
                                    color = colors.textSecondary,
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }

                            Button(
                                onClick = { startDownload() },
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.textPrimary,
                                    contentColor = colors.background
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.update_now),
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.Downloading -> {
                        val percent = (state.progress * 100).toInt()
                        Text(
                            text = stringResource(R.string.update_downloading, percent),
                            style = Typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.accent,
                            trackColor = colors.border
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                enabled = false,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = stringResource(R.string.update_later),
                                    color = colors.textSecondary,
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.Ready -> {
                        Text(
                            text = stringResource(R.string.update_ready_text, updateInfo.versionName),
                            style = Typography.bodyMedium,
                            color = colors.textPrimary
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = stringResource(R.string.update_later),
                                    color = colors.textSecondary,
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }

                            Button(
                                onClick = { installDownloaded(state.file) },
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.textPrimary,
                                    contentColor = colors.background
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.update_install_now),
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.NeedsPermission -> {
                        Text(
                            text = stringResource(R.string.update_permission_title),
                            style = Typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.textPrimary
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = stringResource(R.string.update_permission_dialog_text),
                            style = Typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { updateManager.openUnknownSourcesSettings() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = stringResource(R.string.update_open_settings),
                                    color = colors.textSecondary,
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }

                            Button(
                                onClick = { installDownloaded(state.file) },
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.textPrimary,
                                    contentColor = colors.background
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.update_install_now),
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.Error -> {
                        Text(
                            text = state.message,
                            style = Typography.bodyMedium,
                            color = colors.textPrimary
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = stringResource(R.string.update_later),
                                    color = colors.textSecondary,
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }

                            Button(
                                onClick = { startDownload() },
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.textPrimary,
                                    contentColor = colors.background
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.update_retry),
                                    style = Typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
