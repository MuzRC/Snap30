package com.muz.snap30.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.muz.snap30.BuildConfig
import com.muz.snap30.data.AppSettings
import com.muz.snap30.data.AppThemeMode
import com.muz.snap30.data.CompressQuality
import com.muz.snap30.data.ErrorLogSnapshot
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.StorageSummary
import com.muz.snap30.engine.AiKeyTestResult
import com.muz.snap30.engine.ImageCompressor
import com.muz.snap30.ui.theme.SnapColors
import com.muz.snap30.updater.RemoteUpdateInfo
import com.muz.snap30.updater.UpdateCheckResult
import com.muz.snap30.updater.UpdateDownloadState
import com.muz.snap30.viewmodel.AiKeyTestUiState
import com.muz.snap30.viewmodel.UpdateCheckUiState
import com.muz.snap30.worker.PermissionHealthStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

@Composable
fun RecordViewerDialog(
    record: ScanRecord,
    file: File,
    onTogglePin: () -> Unit,
    onUpdateNote: (String) -> Unit,
    onShare: () -> Unit,
    onRescanReplace: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var bmp by remember(file.absolutePath, record.savedAtMillis) { mutableStateOf<Bitmap?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var showNoteDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(file.absolutePath, record.savedAtMillis) {
        bmp = withContext(Dispatchers.IO) { ImageCompressor.decodeFullForViewer(file, 2200) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0A0F0F)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = record.formattedDisplayDate(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        val pinTag = if (record.isPinned) " • Dikunci (Pin)" else ""
                        Text(
                            text = "${FormatUtils.formatFileSize(record.fileSizeBytes)}$pinTag",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                    }
                    IconButton(onClick = { showNoteDialog = true }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit Catatan", tint = Color.White)
                    }
                }

                if (record.note.isNotBlank()) {
                    Surface(
                        color = Color.White.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "Catatan: ${record.note}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 4.5f)
                                scale = newScale
                                offset = if (newScale > 1f) {
                                    Offset(offset.x + pan.x, offset.y + pan.y)
                                } else {
                                    Offset.Zero
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp!!.asImageBitmap(),
                            contentDescription = record.dateIso,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                )
                        )
                    } else {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF101919))
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ViewerActionItem(
                        icon = Icons.Rounded.PushPin,
                        label = if (record.isPinned) "Buka Pin" else "Pin",
                        tint = if (record.isPinned) Color(0xFFFBBF24) else Color.White,
                        onClick = onTogglePin
                    )
                    ViewerActionItem(
                        icon = Icons.Rounded.Share,
                        label = "Kongsi",
                        tint = Color.White,
                        onClick = onShare
                    )
                    ViewerActionItem(
                        icon = Icons.Rounded.DocumentScanner,
                        label = "Scan Ganti",
                        tint = Color(0xFF2DD4BF),
                        onClick = onRescanReplace
                    )
                    ViewerActionItem(
                        icon = Icons.Rounded.Delete,
                        label = "Padam",
                        tint = Color(0xFFF87171),
                        onClick = { showDeleteConfirm = true }
                    )
                }
            }
        }
    }

    if (showNoteDialog) {
        var noteText by remember(record.note) { mutableStateOf(record.note) }
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text("Catatan Rekod") },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it.take(120) },
                    placeholder = { Text("Taip nota ringkas (1 baris)...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateNote(noteText)
                        showNoteDialog = false
                    }
                ) {
                    Text("Simpan")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Padam Gambar?") },
            text = { Text("Gambar borang tarikh ${record.formattedDisplayDate()} akan dipadam secara kekal daripada Snap30.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    }
                ) {
                    Text("Ya, Padam", color = SnapColors.RedWarning, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

@Composable
private fun ViewerActionItem(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.height(2.dp))
            Text(label, color = tint, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpiredCleanupSheet(
    expiredRecords: List<ScanRecord>,
    retentionDays: Int,
    repository: ScanRepository,
    onPreviewRecord: (ScanRecord) -> Unit,
    onTogglePin: (LocalDate) -> Unit,
    onExportExpiredZip: (List<LocalDate>) -> Unit,
    onConfirmDeleteAll: (List<LocalDate>) -> Unit,
    onDismiss: () -> Unit
) {
    var showStep2Confirm by remember { mutableStateOf(false) }
    val totalBytes = remember(expiredRecords) { expiredRecords.sumOf { it.fileSizeBytes } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Urus Padam Rekod >$retentionDays Hari",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (expiredRecords.isEmpty()) {
                    "Tiada gambar belum di-Pin yang melebihi $retentionDays hari buat masa ini."
                } else {
                    "${expiredRecords.size} gambar (${FormatUtils.formatFileSize(totalBytes)}) sedia disemak. Tekan mana-mana gambar untuk buka penuh, atau tekan Pin untuk kekalkan."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (expiredRecords.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(expiredRecords, key = { it.dateIso }) { rec ->
                        ExpiredItemRow(
                            record = rec,
                            file = repository.getFileForRecord(rec),
                            onPreviewClick = { onPreviewRecord(rec) },
                            onPinClick = { onTogglePin(rec.localDate) }
                        )
                    }
                }

                OutlinedButton(
                    onClick = { onExportExpiredZip(expiredRecords.map { it.localDate }) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Backup ke ZIP Dulu (Pilihan)")
                }

                Button(
                    onClick = { showStep2Confirm = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SnapColors.RedWarning)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Padam Semua (${expiredRecords.size} Fail)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showStep2Confirm && expiredRecords.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showStep2Confirm = false },
            title = { Text("Sahkan Pemadaman Kekal") },
            text = {
                Text(
                    "Pasti mahu padam ${expiredRecords.size} gambar (${FormatUtils.formatFileSize(totalBytes)}) " +
                        "secara kekal? Fail yang telah di-Pin tidak akan terjejas."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showStep2Confirm = false
                        onConfirmDeleteAll(expiredRecords.map { it.localDate })
                    }
                ) {
                    Text("Ya, Padam Semua", color = SnapColors.RedWarning, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStep2Confirm = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

@Composable
private fun ExpiredItemRow(
    record: ScanRecord,
    file: File,
    onPreviewClick: () -> Unit,
    onPinClick: () -> Unit
) {
    var thumb by remember(file.absolutePath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file.absolutePath) {
        thumb = withContext(Dispatchers.IO) { ImageCompressor.decodeThumbnail(file, 140) }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onPreviewClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb!!.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.formattedDisplayDate(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Umur ${record.ageDaysFrom()} hari • ${FormatUtils.formatFileSize(record.fileSizeBytes)} • Tekan untuk lihat",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onPinClick) {
                Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Pin")
            }
        }
    }
}

@Composable
fun SettingsTabContent(
    settings: AppSettings,
    summary: StorageSummary,
    permissionHealth: PermissionHealthStatus,
    errorLogCount: Int,
    errorLogSizeBytes: Long,
    aiKeyTestState: AiKeyTestUiState,
    updateCheckState: UpdateCheckUiState,
    updateDownloadState: UpdateDownloadState,
    onQualityChange: (CompressQuality) -> Unit,
    onThemeChange: (AppThemeMode) -> Unit,
    onReminderToggle: (Boolean) -> Unit,
    onBiometricToggle: (Boolean) -> Unit,
    onSaveGeminiApiKey: (String) -> Unit,
    onTestGeminiApiKey: (String) -> Unit,
    onRequestNotification: () -> Unit,
    onRequestExactAlarm: () -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onRequestInstallPerm: () -> Unit,
    onExportAllZip: () -> Unit,
    onOpenArchiveTab: () -> Unit,
    onOpenErrorLog: () -> Unit,
    onCheckUpdate: () -> Unit,
    onStartUpdateDownload: (RemoteUpdateInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onInstallReadyApk: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var apiKeyDraft by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var showApiKey by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Kad Pengesan Tarikh AI (Google AI Studio)
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Pengesan Tarikh AI (Google AI Studio)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = if (settings.hasGeminiApiKey) SnapColors.GreenOk.copy(alpha = 0.16f)
                        else SnapColors.YellowNotice.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = if (settings.hasGeminiApiKey) "Sedia" else "Belum Isi",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (settings.hasGeminiApiKey) SnapColors.GreenOk else SnapColors.YellowNotice,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                Text(
                    text = "AI Gemini membaca tarikh tulisan tangan dan menegakkan borang secara automatik. Kunci API (percuma di aistudio.google.com/apikey) disimpan hanya dalam telefon ini.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it.trim() },
                    label = { Text("Google AI Studio API Key", style = MaterialTheme.typography.labelSmall) },
                    placeholder = { Text("AQ.A... / AIzaSy...", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showApiKey) "Sembunyi" else "Tunjuk"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.bodySmall
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onSaveGeminiApiKey(apiKeyDraft) },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Text("Simpan Key", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { onTestGeminiApiKey(apiKeyDraft) },
                        enabled = apiKeyDraft.length >= 16 && aiKeyTestState !is AiKeyTestUiState.Testing,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        if (aiKeyTestState is AiKeyTestUiState.Testing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Menguji...", maxLines = 1, softWrap = false)
                        } else {
                            Text("Uji Sambungan", maxLines = 1, softWrap = false)
                        }
                    }
                }

                when (aiKeyTestState) {
                    is AiKeyTestUiState.Done -> {
                        when (val res = aiKeyTestState.result) {
                            is AiKeyTestResult.Ok -> {
                                Text(
                                    text = "Berjaya! Kunci API aktif (Model: ${res.modelUsed}).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SnapColors.GreenOk,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            is AiKeyTestResult.Error -> {
                                Text(
                                    text = res.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SnapColors.RedWarning
                                )
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }

        // 2. Kad Kualiti, Tema & Keselamatan
        SettingsSectionCard(
            icon = Icons.Rounded.Tune,
            title = "Paparan, Kualiti & Keselamatan"
        ) {
            Text("Kualiti Compress (JPEG)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompressQuality.entries.forEach { q ->
                    SelectableOptionTile(
                        title = q.label,
                        subtitle = q.approxSizeLabel,
                        selected = settings.compressQuality == q,
                        onClick = { onQualityChange(q) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

            Text("Tema Paparan", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppThemeMode.entries.forEach { mode ->
                    SelectableOptionTile(
                        title = mode.label,
                        subtitle = null,
                        selected = settings.themeMode == mode,
                        onClick = { onThemeChange(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Fingerprint, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Kunci App (Cap Jari / PIN)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Minta pengesahan peranti setiap kali membuka Snap30.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Switch(checked = settings.biometricLockEnabled, onCheckedChange = onBiometricToggle)
            }
        }

        // 3. Kad Peringatan Pagi & Kesihatan Sistem
        SettingsSectionCard(
            icon = Icons.Rounded.NotificationsActive,
            title = "Peringatan Pagi & Kesihatan Sistem"
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Peringatan Pagi (06:00–08:00)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "High Priority (ping lembut) selang 1 jam jika borang hari ini belum discan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Switch(checked = settings.reminderEnabled, onCheckedChange = onReminderToggle)
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HealthStatusRow("Notifikasi", permissionHealth.hasNotification, onRequestNotification)
                    HealthStatusRow("Jadual Tepat (Exact Alarm)", permissionHealth.hasExactAlarm, onRequestExactAlarm)
                    HealthStatusRow("Abaikan Sekatan Bateri", permissionHealth.isBatteryUnrestricted, onRequestBatteryOpt)
                    HealthStatusRow("Pasang Kemaskini APK", permissionHealth.canInstallApk, onRequestInstallPerm)
                }
            }
        }

        // 4. Kad Arkib Private & Backup
        SettingsSectionCard(
            icon = Icons.Rounded.FolderZip,
            title = "Arkib Private (${summary.totalCount} fail • ${FormatUtils.formatFileSize(summary.totalBytes)})"
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onExportAllZip,
                    enabled = summary.totalCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Export ZIP",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onOpenArchiveTab,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Arkib (${summary.expiredUnpinnedCount})",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 5. Kad Diagnostik & Kemaskini Aplikasi
        SettingsSectionCard(
            icon = Icons.Rounded.SystemUpdate,
            title = "Diagnostik & Kemaskini"
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.BugReport,
                    contentDescription = null,
                    tint = if (errorLogCount > 0) SnapColors.YellowNotice else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Log Ralat (Error Log)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (errorLogCount > 0) {
                            "$errorLogCount ralat • ${FormatUtils.formatFileSize(errorLogSizeBytes)}"
                        } else {
                            "Tiada ralat direkodkan."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                OutlinedButton(
                    onClick = onOpenErrorLog,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("Buka Log", maxLines = 1, softWrap = false)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Kemaskini (GitHub)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} • Build ${BuildConfig.VERSION_CODE}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = onCheckUpdate,
                    enabled = updateCheckState !is UpdateCheckUiState.Checking &&
                        updateDownloadState !is UpdateDownloadState.Downloading,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Semak Update", maxLines = 1, softWrap = false)
                }
            }

            when (updateCheckState) {
                is UpdateCheckUiState.Checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Menyemak versi terkini di GitHub...", style = MaterialTheme.typography.bodySmall)
                    }
                }
                is UpdateCheckUiState.Done -> {
                    when (val res = updateCheckState.result) {
                        is UpdateCheckResult.UpToDate -> {
                            Text(
                                text = "Snap30 sudah menggunakan versi terkini (v${res.currentVersion}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = SnapColors.GreenOk,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        is UpdateCheckResult.Error -> {
                            Text(
                                text = res.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = SnapColors.RedWarning
                            )
                        }
                        is UpdateCheckResult.UpdateAvailable -> {
                            val info = res.info
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val sizeLabel = if (info.expectedSizeBytes > 0L) {
                                        " • ${FormatUtils.formatFileSize(info.expectedSizeBytes)}"
                                    } else ""
                                    Text(
                                        text = "Versi Baharu: v${info.versionName}$sizeLabel",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = info.releaseNotes,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    if (updateDownloadState !is UpdateDownloadState.Downloading &&
                                        updateDownloadState !is UpdateDownloadState.Verifying
                                    ) {
                                        Button(
                                            onClick = { onStartUpdateDownload(info) },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Muat Turun & Pasang")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                UpdateCheckUiState.Idle -> Unit
            }

            when (updateDownloadState) {
                is UpdateDownloadState.Downloading -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Memuat turun v${updateDownloadState.versionName}: " +
                                    "${FormatUtils.formatFileSize(updateDownloadState.downloadedBytes)} / " +
                                    FormatUtils.formatFileSize(updateDownloadState.totalBytes),
                                style = MaterialTheme.typography.labelSmall
                            )
                            TextButton(onClick = onCancelUpdateDownload) {
                                Text("Batal", color = SnapColors.RedWarning)
                            }
                        }
                        LinearProgressIndicator(
                            progress = { updateDownloadState.progressFraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                is UpdateDownloadState.Verifying -> {
                    Text(
                        text = "Mengesahkan saiz tepat & SHA-256 APK...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                is UpdateDownloadState.ReadyToInstall -> {
                    Button(
                        onClick = { onInstallReadyApk(updateDownloadState.apkPath) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Pasang Snap30 v${updateDownloadState.versionName} (${FormatUtils.formatFileSize(updateDownloadState.apkSizeBytes)})")
                    }
                }
                is UpdateDownloadState.Failed -> {
                    Text(
                        text = "Ralat muat turun: ${updateDownloadState.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SnapColors.RedWarning
                    )
                }
                UpdateDownloadState.Idle -> Unit
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun SelectableOptionTile(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    }
    val titleColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(11.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.3.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = if (subtitle != null) 9.dp else 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = titleColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = subtitleColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAiKeySheet(
    currentKey: String,
    aiKeyTestState: AiKeyTestUiState,
    onSaveKey: (String) -> Unit,
    onTestKey: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var apiKeyDraft by remember(currentKey) { mutableStateOf(currentKey) }
    var showApiKey by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Aktifkan Pengesan Tarikh AI",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "Tampal kunci API Google AI Studio percuma anda di sini, tekan Simpan, kemudian tekan Baca Semula (AI).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it.trim() },
                label = { Text("Google AI Studio API Key", style = MaterialTheme.typography.labelSmall) },
                placeholder = { Text("AQ.A... / AIzaSy...", style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showApiKey) "Sembunyi" else "Tunjuk"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                textStyle = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onSaveKey(apiKeyDraft)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Simpan & Tutup")
                }
                OutlinedButton(
                    onClick = { onTestKey(apiKeyDraft) },
                    enabled = apiKeyDraft.length >= 16 && aiKeyTestState !is AiKeyTestUiState.Testing,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (aiKeyTestState is AiKeyTestUiState.Testing) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Menguji...")
                    } else {
                        Text("Uji Sambungan")
                    }
                }
            }
            when (aiKeyTestState) {
                is AiKeyTestUiState.Done -> {
                    when (val res = aiKeyTestState.result) {
                        is AiKeyTestResult.Ok -> {
                            Text(
                                text = "Berjaya! Kunci API aktif (Model: ${res.modelUsed}).",
                                style = MaterialTheme.typography.labelSmall,
                                color = SnapColors.GreenOk,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        is AiKeyTestResult.Error -> {
                            Text(
                                text = res.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = SnapColors.RedWarning
                            )
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
fun ErrorLogDialog(
    snapshot: ErrorLogSnapshot,
    onRefresh: () -> Unit,
    onCopyAll: (String) -> Unit,
    onShareLogFile: () -> Unit,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    var showClearConfirm by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Tutup")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Log Ralat (Error Log)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${snapshot.entryCount} rekod • ${FormatUtils.formatFileSize(snapshot.fileSizeBytes)} • Terkini di atas",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Muat Semula")
                        }
                    }
                }

                if (snapshot.entriesNewestFirst.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = SnapColors.GreenOk,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "Tiada Ralat Direkodkan",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Semua ralat (AI, Scan, Storan, Peringatan, Updater & Crash) akan direkodkan secara automatik di sini.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item { Spacer(modifier = Modifier.height(6.dp)) }
                        items(snapshot.entriesNewestFirst) { entry ->
                            val isCrash = entry.contains("[CRASH]")
                            val isWarn = entry.contains("[WARN]")
                            val accent = when {
                                isCrash -> SnapColors.RedWarning
                                isWarn -> SnapColors.YellowNotice
                                else -> MaterialTheme.colorScheme.error
                            }
                            Card(
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                ),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = entry,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(10.dp)
                                    )
                                }
                            }
                        }
                        item { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onCopyAll(snapshot.rawTextNewestFirst) },
                            enabled = snapshot.entryCount > 0,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Salin")
                        }
                        Button(
                            onClick = onShareLogFile,
                            enabled = snapshot.entryCount > 0,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Kongsi .txt")
                        }
                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            enabled = snapshot.entryCount > 0,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Padam Log",
                                tint = if (snapshot.entryCount > 0) SnapColors.RedWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Padam Semua Log Ralat?") },
            text = { Text("Semua ${snapshot.entryCount} rekod ralat dalam simpanan app akan dikosongkan.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearLogs()
                    }
                ) {
                    Text("Ya, Padam", color = SnapColors.RedWarning, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

@Composable
private fun HealthStatusRow(
    label: String,
    ok: Boolean,
    onFix: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
            contentDescription = null,
            tint = if (ok) SnapColors.GreenOk else SnapColors.YellowNotice,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        if (!ok) {
            TextButton(onClick = onFix) {
                Text("Baiki", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        } else {
            Text(
                text = "Aktif",
                style = MaterialTheme.typography.labelSmall,
                color = SnapColors.GreenOk,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
