package com.muz.snap30.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.engine.ImageCompressor
import com.muz.snap30.ui.theme.SnapColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ArchiveFilter(val label: String) {
    SEMUA("Semua"),
    BELUM_PIN("Belum Pin"),
    DIPIN("Dipin")
}

/**
 * Tab Arkib: memaparkan semua gambar melebihi 30 hari (Dipin & Belum Pin)
 * dalam grid tersusun mengikut bulan. Setiap gambar boleh ditekan untuk paparan penuh
 * (zoom, kongsi, pin, catatan, scan ganti, padam) dan tekan lama untuk pilih banyak.
 */
@Composable
fun ArchiveTabContent(
    archiveRecords: List<ScanRecord>,
    retentionDays: Int,
    selectedDates: Set<LocalDate>,
    repository: ScanRepository,
    onRecordTap: (ScanRecord) -> Unit,
    onRecordLongPress: (LocalDate) -> Unit,
    onBackupArchiveZip: (List<LocalDate>) -> Unit,
    onOpenCleanupSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val today = remember { LocalDate.now() }
    var activeFilter by remember { mutableStateOf(ArchiveFilter.SEMUA) }

    val unpinnedCount = remember(archiveRecords) { archiveRecords.count { !it.isPinned } }
    val pinnedCount = remember(archiveRecords) { archiveRecords.count { it.isPinned } }
    val totalArchiveBytes = remember(archiveRecords) { archiveRecords.sumOf { it.fileSizeBytes } }
    val unpinnedBytes = remember(archiveRecords) { archiveRecords.filter { !it.isPinned }.sumOf { it.fileSizeBytes } }

    val filteredRecords = remember(archiveRecords, activeFilter) {
        when (activeFilter) {
            ArchiveFilter.SEMUA -> archiveRecords
            ArchiveFilter.BELUM_PIN -> archiveRecords.filter { !it.isPinned }
            ArchiveFilter.DIPIN -> archiveRecords.filter { it.isPinned }
        }
    }

    val groupedByMonth = remember(filteredRecords) {
        filteredRecords
            .groupBy { YearMonth.from(it.localDate) }
            .toSortedMap(compareByDescending { it })
    }

    val isSelectionMode = selectedDates.isNotEmpty()
    val monthHeaderFmt = remember {
        DateTimeFormatter.ofPattern("MMMM yyyy", Locale("ms", "MY"))
    }

    if (archiveRecords.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.size(72.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                Text(
                    text = "Tiada Rekod Dalam Arkib",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Gambar borang yang melebihi $retentionDays hari akan berpindah ke sini secara automatik. Tiada fail dipadam tanpa pengesahan anda.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // Kad Ringkasan & Tindakan Pantas Arkib
        item(span = { GridItemSpan(maxLineSpan) }) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (unpinnedCount > 0) {
                        SnapColors.YellowNotice.copy(alpha = 0.13f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    }
                ),
                border = BorderStroke(
                    1.dp,
                    if (unpinnedCount > 0) SnapColors.YellowNotice.copy(alpha = 0.42f)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${archiveRecords.size} Rekod >$retentionDays Hari • ${FormatUtils.formatFileSize(totalArchiveBytes)}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (unpinnedCount > 0) {
                                    "$unpinnedCount belum Pin (${FormatUtils.formatFileSize(unpinnedBytes)}) • $pinnedCount di-Pin"
                                } else {
                                    "Semua $pinnedCount rekod lama sedang dikunci (Pin)."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onBackupArchiveZip(archiveRecords.map { it.localDate }) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderZip,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Backup ZIP", style = MaterialTheme.typography.labelMedium)
                        }

                        FilledTonalButton(
                            onClick = onOpenCleanupSheet,
                            enabled = unpinnedCount > 0,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CleaningServices,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Urus Padam ($unpinnedCount)", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Penapis Semua / Belum Pin / Dipin
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = activeFilter == ArchiveFilter.SEMUA,
                        onClick = { activeFilter = ArchiveFilter.SEMUA },
                        label = {
                            Text("Semua (${archiveRecords.size})", style = MaterialTheme.typography.labelSmall)
                        }
                    )
                    FilterChip(
                        selected = activeFilter == ArchiveFilter.BELUM_PIN,
                        onClick = { activeFilter = ArchiveFilter.BELUM_PIN },
                        label = {
                            Text("Belum Pin ($unpinnedCount)", style = MaterialTheme.typography.labelSmall)
                        }
                    )
                    FilterChip(
                        selected = activeFilter == ArchiveFilter.DIPIN,
                        onClick = { activeFilter = ArchiveFilter.DIPIN },
                        label = {
                            Text("Dipin ($pinnedCount)", style = MaterialTheme.typography.labelSmall)
                        }
                    )
                }
                Text(
                    text = "Tekan untuk buka penuh • Tekan lama untuk pilih banyak (Kongsi / PDF / Padam)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }
        }

        if (filteredRecords.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Tiada rekod dalam kategori \"${activeFilter.label}\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            groupedByMonth.forEach { (yearMonth, monthRecords) ->
                val monthBytes = monthRecords.sumOf { it.fileSizeBytes }
                val monthTitle = yearMonth.format(monthHeaderFmt)
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("ms", "MY")) else it.toString() }

                // Tajuk Bulan
                item(
                    key = "hdr_${yearMonth}",
                    span = { GridItemSpan(maxLineSpan) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = monthTitle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "${monthRecords.size} fail • ${FormatUtils.formatFileSize(monthBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Grid Gambar Untuk Bulan Tersebut
                items(monthRecords, key = { it.dateIso }) { rec ->
                    val isSelected = rec.localDate in selectedDates
                    ArchiveGridTile(
                        record = rec,
                        file = repository.getFileForRecord(rec),
                        ageDays = rec.ageDaysFrom(today),
                        isSelected = isSelected,
                        onTap = {
                            if (isSelectionMode) onRecordLongPress(rec.localDate)
                            else onRecordTap(rec)
                        },
                        onLongPress = { onRecordLongPress(rec.localDate) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchiveGridTile(
    record: ScanRecord,
    file: File,
    ageDays: Long,
    isSelected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    val dayNum = remember(record.dateIso) { record.localDate.dayOfMonth.toString() }
    val monthShort = remember(record.dateIso) {
        record.localDate.format(DateTimeFormatter.ofPattern("MMM", Locale("ms", "MY")))
    }

    var thumb by remember(file.absolutePath, record.savedAtMillis) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file.absolutePath, record.savedAtMillis) {
        thumb = if (file.exists()) {
            withContext(Dispatchers.IO) { ImageCompressor.decodeThumbnail(file, 280) }
        } else {
            null
        }
    }

    val border = when {
        isSelected -> BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
        record.isPinned -> BorderStroke(1.4.dp, Color(0xFFFBBF24).copy(alpha = 0.8f))
        else -> BorderStroke(1.dp, SnapColors.YellowNotice.copy(alpha = 0.45f))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.80f)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress
            ),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = border
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = record.dateIso,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.62f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.72f)
                                )
                            )
                        )
                )
            }

            // Tarikh bucu kiri atas
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
            ) {
                Text(
                    text = dayNum,
                    fontSize = 14.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = monthShort,
                    fontSize = 10.sp,
                    lineHeight = 11.sp,
                    color = Color.White.copy(alpha = 0.88f)
                )
            }

            // Status bucu kanan atas: Pilihan / Pin / Umur hari
            if (isSelected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            } else if (record.isPinned) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Dipin",
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = SnapColors.YellowNotice.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                ) {
                    Text(
                        text = "${ageDays}h",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            // Saiz fail + penunjuk catatan di bahagian bawah
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = FormatUtils.formatFileSize(record.fileSizeBytes).replace(" ", ""),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
                if (record.note.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Rounded.StickyNote2,
                        contentDescription = "Ada Catatan",
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}
