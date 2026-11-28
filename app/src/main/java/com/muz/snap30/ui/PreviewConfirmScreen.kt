package com.muz.snap30.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.data.ImageFilterMode
import com.muz.snap30.engine.DateCheckSeverity
import com.muz.snap30.engine.ImageCompressor
import com.muz.snap30.ui.theme.SnapColors
import com.muz.snap30.viewmodel.PendingScanPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewConfirmScreen(
    preview: PendingScanPreview,
    hasAiKey: Boolean,
    onSelectFilter: (ImageFilterMode) -> Unit,
    onRotate90: () -> Unit,
    onRunAiAssist: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onNoteChange: (String) -> Unit,
    onSelectManualDate: (LocalDate) -> Unit,
    onConfirmSave: (LocalDate) -> Unit,
    onRescan: () -> Unit,
    onCancel: () -> Unit
) {
    var scale by remember(preview.previewBitmap) { mutableFloatStateOf(1f) }
    var offset by remember(preview.previewBitmap) { mutableStateOf(Offset.Zero) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showRawOcrText by remember(preview.ocrResult) { mutableStateOf(false) }
    var peekConflictFile by remember { mutableStateOf<Pair<LocalDate, File>?>(null) }

    val eval = preview.evaluation
    val isBusyReading = preview.isAnalyzingOcr || preview.isAnalyzingAi
    val severityColor = when (eval.severity) {
        DateCheckSeverity.GREEN_OK -> SnapColors.GreenOk
        DateCheckSeverity.BLUE_CHOICE -> SnapColors.BlueChoice
        DateCheckSeverity.YELLOW_NOTICE -> SnapColors.YellowNotice
        DateCheckSeverity.RED_WARNING -> SnapColors.RedWarning
    }
    val severityIcon = when (eval.severity) {
        DateCheckSeverity.GREEN_OK -> Icons.Rounded.CheckCircle
        DateCheckSeverity.BLUE_CHOICE -> Icons.Rounded.Info
        DateCheckSeverity.YELLOW_NOTICE -> Icons.Rounded.Warning
        DateCheckSeverity.RED_WARNING -> Icons.Rounded.Error
    }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCancel) {
                    Icon(Icons.Rounded.Close, contentDescription = "Batal")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pratonton Sebelum Simpan",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Saiz mampat: ${FormatUtils.formatFileSize(preview.jpegBytes.size.toLong())} • ${preview.imageWidth}×${preview.imageHeight}px",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRotate90,
                    enabled = !preview.isReprocessing && !preview.isSaving
                ) {
                    Icon(Icons.Rounded.RotateRight, contentDescription = "Pusing 90°")
                }
                TextButton(onClick = onRescan) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Scan Semula")
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.88f))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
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
                Image(
                    bitmap = preview.previewBitmap.asImageBitmap(),
                    contentDescription = "Pratonton Dokumen",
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

                if (preview.isReprocessing) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.Black.copy(alpha = 0.65f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Text("Memproses...", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ImageFilterMode.entries.forEach { mode ->
                        FilterChip(
                            selected = preview.filterMode == mode,
                            onClick = { onSelectFilter(mode) },
                            label = {
                                Text(mode.label, style = MaterialTheme.typography.labelSmall)
                            }
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    FilterChip(
                        selected = preview.manualOverrideDate != null,
                        onClick = { showDatePicker = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text("Tarikh", style = MaterialTheme.typography.labelSmall) }
                    )
                }

                OutlinedTextField(
                    value = preview.note,
                    onValueChange = onNoteChange,
                    placeholder = { Text("Catatan ringkas (pilihan)...", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodySmall
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isBusyReading) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            severityColor.copy(alpha = 0.13f)
                        }
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (isBusyReading) MaterialTheme.colorScheme.outline
                        else severityColor.copy(alpha = 0.5f)
                    )
                ) {
                    if (isBusyReading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.2.dp)
                            Text(
                                text = if (preview.isAnalyzingAi) {
                                    "AI Gemini sedang membaca tulisan tangan..."
                                } else {
                                    "Menyemak haribulan tulisan tangan (OCR Offline)..."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = severityIcon,
                                    contentDescription = null,
                                    tint = severityColor,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = eval.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = severityColor
                                    )
                                    Text(
                                        text = eval.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            preview.aiErrorMessage?.let { aiErr ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = SnapColors.RedWarning.copy(alpha = 0.12f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = aiErr,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SnapColors.RedWarning,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                    )
                                }
                            }

                            val crop = preview.ocrResult?.dateCropBitmap
                            if (crop != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                                        .padding(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Image(
                                        bitmap = crop.asImageBitmap(),
                                        contentDescription = "Keratan Tarikh Dikesan",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .heightIn(min = 32.dp, max = 48.dp)
                                            .width(128.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.White)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Keratan Tarikh Dikesan:",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = preview.ocrResult.rawMatchedText ?: "-",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            val rawOcr = preview.ocrResult?.fullRecognizedText.orEmpty()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)
                                ) {
                                    Text(
                                        text = preview.ocrSourceLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (hasAiKey) {
                                        FilledTonalButton(
                                            onClick = onRunAiAssist,
                                            enabled = !preview.isSaving && !preview.isReprocessing,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Bantu Baca (AI)", style = MaterialTheme.typography.labelSmall)
                                        }
                                    } else {
                                        TextButton(
                                            onClick = onOpenAiSettings,
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Aktifkan AI", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }

                                    TextButton(
                                        onClick = { showRawOcrText = !showRawOcrText },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.TextSnippet,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = if (showRawOcrText) "Tutup" else "Teks",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }

                            if (showRawOcrText) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = rawOcr.ifBlank { "(Tiada teks dikesan pada gambar ini)" }
                                            .take(450),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }

                            if (eval.existingConflictDate != null && eval.existingConflictFile != null) {
                                val conflictLabel = eval.existingConflictDate.format(
                                    DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH)
                                )
                                OutlinedButton(
                                    onClick = {
                                        peekConflictFile = eval.existingConflictDate to eval.existingConflictFile
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Visibility,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Jeling Gambar Sedia Ada ($conflictLabel)")
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                eval.saveOptions.forEach { option ->
                                    if (option.isPrimary) {
                                        Button(
                                            onClick = { onConfirmSave(option.targetDate) },
                                            enabled = !preview.isSaving && !preview.isReprocessing,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(46.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = if (option.isOverwrite) {
                                                ButtonDefaults.buttonColors(containerColor = SnapColors.YellowNotice)
                                            } else {
                                                ButtonDefaults.buttonColors()
                                            }
                                        ) {
                                            if (preview.isSaving) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.onPrimary
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text("Menyimpan...")
                                            } else {
                                                Text(option.buttonLabel, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { onConfirmSave(option.targetDate) },
                                            enabled = !preview.isSaving && !preview.isReprocessing,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(44.dp),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text(option.buttonLabel, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = (preview.manualOverrideDate ?: eval.recommendedSaveDate)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            onSelectManualDate(picked)
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("Pilih")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Batal")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    peekConflictFile?.let { (conflictDate, conflictFile) ->
        ConflictImagePeekDialog(
            date = conflictDate,
            file = conflictFile,
            onDismiss = { peekConflictFile = null }
        )
    }
}

@Composable
private fun ConflictImagePeekDialog(
    date: LocalDate,
    file: File,
    onDismiss: () -> Unit
) {
    var bmp by remember(file.absolutePath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file.absolutePath) {
        bmp = withContext(Dispatchers.IO) { ImageCompressor.decodeFullForViewer(file, 1600) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 560.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val fmt = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH))
                    Text(
                        text = "Gambar Sedia Ada: $fmt",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup")
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp!!.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        CircularProgressIndicator()
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Bandingkan gambar lama ini dengan borang baharu anda untuk pastikan tiada salah tulis haribulan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
