package com.muz.snap30.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muz.snap30.BuildConfig
import com.muz.snap30.data.AppSettings
import com.muz.snap30.data.FormatUtils
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import com.muz.snap30.data.StorageSummary
import com.muz.snap30.engine.ImageCompressor
import com.muz.snap30.ui.theme.SnapColors
import com.muz.snap30.updater.UpdateDownloadState
import com.muz.snap30.viewmodel.HomeTab
import com.muz.snap30.worker.PermissionHealthStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun HomeScreen(
    activeTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    records: List<ScanRecord>,
    archiveRecords: List<ScanRecord>,
    advanceRecords: List<ScanRecord>,
    summary: StorageSummary,
    settings: AppSettings,
    permissionHealth: PermissionHealthStatus,
    errorLogCount: Int,
    selectedDates: Set<LocalDate>,
    isDecodingScan: Boolean,
    updateDownloadState: UpdateDownloadState,
    repository: ScanRepository,
    snackbarHostState: SnackbarHostState,
    onScanClick: (LocalDate?) -> Unit,
    onImportClick: () -> Unit,
    onRecordTap: (ScanRecord) -> Unit,
    onRecordLongPress: (LocalDate) -> Unit,
    onClearSelection: () -> Unit,
    onShareSelectedImages: () -> Unit,
    onShareSelectedPdf: () -> Unit,
    onDeleteSelectedRecords: () -> Unit,
    onOpenArchiveClick: () -> Unit,
    onInstallReadyApk: (String) -> Unit,
    archiveTabContent: @Composable () -> Unit,
    settingsTabContent: @Composable () -> Unit
) {
    val today = remember { LocalDate.now() }
    val recordByIso = remember(records) { records.associateBy { it.dateIso } }
    val last30Dates = remember(today, settings.retentionDays) {
        (0 until settings.retentionDays).map { today.minusDays(it.toLong()) }
    }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }

    val isSelectionMode = selectedDates.isNotEmpty() &&
        (activeTab == HomeTab.RECORDS || activeTab == HomeTab.ARCHIVE)
    val hasSettingsAttention = (settings.reminderEnabled && !permissionHealth.isReminderHealthy) ||
        !settings.hasGeminiApiKey ||
        errorLogCount > 0

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (isSelectionMode) {
                SelectionTopBar(
                    selectedCount = selectedDates.size,
                    onClear = onClearSelection,
                    onShareImages = onShareSelectedImages,
                    onSharePdf = onShareSelectedPdf,
                    onDeleteSelected = { showBulkDeleteConfirm = true }
                )
            } else {
                HomeTopBar(
                    activeTab = activeTab,
                    archiveCount = archiveRecords.size,
                    archiveTotalBytes = archiveRecords.sumOf { it.fileSizeBytes },
                    summary = summary,
                    settings = settings,
                    permissionHealth = permissionHealth
                )
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
            ) {
                UpdateBannerStrip(
                    state = updateDownloadState,
                    onInstallClick = onInstallReadyApk
                )

                // Bar tindakan pantas Scan + Import hanya pada tab Rekod (bukan mod pilih banyak)
                if (activeTab == HomeTab.RECORDS && !isSelectionMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { onScanClick(null) },
                            enabled = !isDecodingScan,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            shape = RoundedCornerShape(13.dp)
                        ) {
                            if (isDecodingScan) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Memproses...", fontWeight = FontWeight.SemiBold)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.DocumentScanner,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                val hasToday = recordByIso.containsKey(
                                    today.format(DateTimeFormatter.ISO_LOCAL_DATE)
                                )
                                Text(
                                    text = if (hasToday) "Scan Borang Lagi" else "Scan Hari Ini",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        FilledTonalButton(
                            onClick = onImportClick,
                            enabled = !isDecodingScan,
                            modifier = Modifier.height(46.dp),
                            shape = RoundedCornerShape(13.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = "Import Gambar",
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import", fontWeight = FontWeight.Medium)
                        }
                    }
                }

                // Bar Navigasi 3-Tab Bawah (Rekod | Arkib | Tetapan)
                if (!isSelectionMode) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                    )
                    SnapBottomTabBar(
                        activeTab = activeTab,
                        archiveExpiredCount = summary.expiredUnpinnedCount,
                        hasSettingsBadge = hasSettingsAttention,
                        onSelectTab = onSelectTab
                    )
                }
            }
        }
    ) { innerPadding ->
        Crossfade(
            targetState = activeTab,
            label = "home_tab_switch",
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) { tab ->
            when (tab) {
                HomeTab.RECORDS -> {
                    RecordsGridBody(
                        last30Dates = last30Dates,
                        today = today,
                        recordByIso = recordByIso,
                        advanceRecords = advanceRecords,
                        summary = summary,
                        settings = settings,
                        selectedDates = selectedDates,
                        isSelectionMode = isSelectionMode,
                        repository = repository,
                        onScanClick = onScanClick,
                        onRecordTap = onRecordTap,
                        onRecordLongPress = onRecordLongPress,
                        onOpenArchiveClick = onOpenArchiveClick
                    )
                }

                HomeTab.ARCHIVE -> {
                    archiveTabContent()
                }

                HomeTab.SETTINGS -> {
                    settingsTabContent()
                }
            }
        }
    }

    if (showBulkDeleteConfirm && selectedDates.isNotEmpty()) {
        val selectedPinnedCount = records.count { it.localDate in selectedDates && it.isPinned }
        val warningExtra = if (selectedPinnedCount > 0) {
            "\n\nPerhatian: $selectedPinnedCount daripada gambar dipilih sedang di-Pin dan akan turut dipadam."
        } else ""

        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text("Padam ${selectedDates.size} Gambar Terpilih?") },
            text = {
                Text(
                    "Semua ${selectedDates.size} gambar yang anda pilih akan dipadam secara kekal daripada Snap30.$warningExtra"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBulkDeleteConfirm = false
                        onDeleteSelectedRecords()
                    }
                ) {
                    Text("Ya, Padam", color = SnapColors.RedWarning, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

@Composable
private fun RecordsGridBody(
    last30Dates: List<LocalDate>,
    today: LocalDate,
    recordByIso: Map<String, ScanRecord>,
    advanceRecords: List<ScanRecord>,
    summary: StorageSummary,
    settings: AppSettings,
    selectedDates: Set<LocalDate>,
    isSelectionMode: Boolean,
    repository: ScanRepository,
    onScanClick: (LocalDate?) -> Unit,
    onRecordTap: (ScanRecord) -> Unit,
    onRecordLongPress: (LocalDate) -> Unit,
    onOpenArchiveClick: () -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(5),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (summary.expiredUnpinnedCount > 0) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Card(
                    onClick = onOpenArchiveClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = SnapColors.YellowNotice.copy(alpha = 0.16f)
                    ),
                    border = BorderStroke(1.dp, SnapColors.YellowNotice.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = SnapColors.YellowNotice,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${summary.expiredUnpinnedCount} Fail >${settings.retentionDays} Hari • ${FormatUtils.formatFileSize(summary.expiredUnpinnedBytes)}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = SnapColors.YellowNotice
                            )
                            Text(
                                text = "Tiada auto-padam. Tekan untuk lihat & urus di tab Arkib.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "Arkib",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = SnapColors.YellowNotice
                        )
                    }
                }
            }
        }

        if (advanceRecords.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Gambar Awal (Tarikh Hadapan)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SnapColors.BlueChoice
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(advanceRecords, key = { it.dateIso }) { rec ->
                            AdvanceRecordChip(
                                record = rec,
                                file = repository.getFileForRecord(rec),
                                isSelected = rec.localDate in selectedDates,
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

        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Kalendar ${settings.retentionDays} Hari Terakhir",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Tekan lama untuk pilih banyak",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }

        items(last30Dates, key = { it.toString() }) { date ->
            val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val record = recordByIso[iso]
            val isToday = date == today
            val isSelected = date in selectedDates

            DayGridTile(
                date = date,
                record = record,
                file = record?.let { repository.getFileForRecord(it) },
                isToday = isToday,
                isSelected = isSelected,
                onTap = {
                    if (isSelectionMode) {
                        if (record != null) onRecordLongPress(date)
                    } else if (record != null) {
                        onRecordTap(record)
                    } else {
                        onScanClick(date)
                    }
                },
                onLongPress = {
                    if (record != null) onRecordLongPress(date)
                }
            )
        }
    }
}

@Composable
private fun SnapBottomTabBar(
    activeTab: HomeTab,
    archiveExpiredCount: Int,
    hasSettingsBadge: Boolean,
    onSelectTab: (HomeTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SnapBottomTabItem(
            label = "Rekod",
            icon = Icons.Rounded.CalendarMonth,
            selected = activeTab == HomeTab.RECORDS,
            badgeCount = 0,
            showDot = false,
            onClick = { onSelectTab(HomeTab.RECORDS) },
            modifier = Modifier.weight(1f)
        )
        SnapBottomTabItem(
            label = "Arkib",
            icon = Icons.Rounded.Archive,
            selected = activeTab == HomeTab.ARCHIVE,
            badgeCount = archiveExpiredCount,
            showDot = false,
            onClick = { onSelectTab(HomeTab.ARCHIVE) },
            modifier = Modifier.weight(1f)
        )
        SnapBottomTabItem(
            label = "Tetapan",
            icon = Icons.Rounded.Settings,
            selected = activeTab == HomeTab.SETTINGS,
            badgeCount = 0,
            showDot = hasSettingsBadge,
            onClick = { onSelectTab(HomeTab.SETTINGS) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SnapBottomTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int,
    showDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(21.dp)
                )
                if (badgeCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = SnapColors.YellowNotice,
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Text(
                            text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                            fontSize = 8.sp,
                            lineHeight = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                } else if (showDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(SnapColors.YellowNotice)
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HomeTopBar(
    activeTab: HomeTab,
    archiveCount: Int,
    archiveTotalBytes: Long,
    summary: StorageSummary,
    settings: AppSettings,
    permissionHealth: PermissionHealthStatus
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when (activeTab) {
                            HomeTab.RECORDS -> "Snap30"
                            HomeTab.ARCHIVE -> "Arkib"
                            HomeTab.SETTINGS -> "Tetapan"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )

                    when (activeTab) {
                        HomeTab.RECORDS -> {
                            if (settings.reminderEnabled) {
                                val healthy = permissionHealth.isReminderHealthy
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = if (healthy) SnapColors.GreenOk.copy(alpha = 0.16f)
                                    else SnapColors.YellowNotice.copy(alpha = 0.18f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.NotificationsActive,
                                            contentDescription = null,
                                            tint = if (healthy) SnapColors.GreenOk else SnapColors.YellowNotice,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = if (healthy) "06–08 ✓" else "06–08 !",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (healthy) SnapColors.GreenOk else SnapColors.YellowNotice
                                        )
                                    }
                                }
                            }
                        }

                        HomeTab.ARCHIVE -> {
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = ">${settings.retentionDays} Hari",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }

                        HomeTab.SETTINGS -> {
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                Text(
                    text = when (activeTab) {
                        HomeTab.RECORDS ->
                            "${summary.active30DaysCount}/${settings.retentionDays} Hari • ${FormatUtils.formatFileSize(summary.totalBytes)}"
                        HomeTab.ARCHIVE ->
                            "$archiveCount rekod lama • ${FormatUtils.formatFileSize(archiveTotalBytes)}"
                        HomeTab.SETTINGS ->
                            "Arkib private • ${summary.totalCount} fail (${FormatUtils.formatFileSize(summary.totalBytes)})"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SelectionTopBar(
    selectedCount: Int,
    onClear: () -> Unit,
    onShareImages: () -> Unit,
    onSharePdf: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClear) {
                Icon(Icons.Rounded.Close, contentDescription = "Batal Pilih")
            }
            Text(
                text = "$selectedCount dipilih",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onShareImages) {
                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("Gambar", style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = onSharePdf) {
                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("PDF", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = onDeleteSelected) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Padam Terpilih",
                    tint = SnapColors.RedWarning
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayGridTile(
    date: LocalDate,
    record: ScanRecord?,
    file: File?,
    isToday: Boolean,
    isSelected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    val dayNum = remember(date) { date.dayOfMonth.toString() }
    val monthShort = remember(date) {
        date.format(DateTimeFormatter.ofPattern("MMM", Locale("ms", "MY")))
    }

    var thumb by remember(file?.absolutePath, record?.savedAtMillis) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file?.absolutePath, record?.savedAtMillis) {
        thumb = if (file != null && file.exists()) {
            withContext(Dispatchers.IO) { ImageCompressor.decodeThumbnail(file, 260) }
        } else {
            null
        }
    }

    val border = when {
        isSelected -> BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
        isToday && record == null -> BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
        isToday && record != null -> BorderStroke(1.8.dp, SnapColors.GreenOk)
        record != null -> BorderStroke(1.dp, SnapColors.GreenOk.copy(alpha = 0.5f))
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.82f)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress
            ),
        shape = RoundedCornerShape(10.dp),
        color = if (record != null) MaterialTheme.colorScheme.surfaceVariant
        else MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        border = border
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = date.toString(),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.55f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.65f)
                                )
                            )
                        )
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
            ) {
                Text(
                    text = dayNum,
                    fontSize = 13.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (thumb != null) Color.White
                    else if (isToday) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = monthShort,
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    color = if (thumb != null) Color.White.copy(alpha = 0.85f)
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isSelected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(18.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            } else if (record != null) {
                Icon(
                    imageVector = if (record.isPinned) Icons.Rounded.PushPin else Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (record.isPinned) Color(0xFFFBBF24) else SnapColors.GreenOk,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(14.dp)
                )
            }

            if (record != null) {
                Text(
                    text = FormatUtils.formatFileSize(record.fileSizeBytes).replace(" ", ""),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 4.dp, vertical = 3.dp)
                )
            } else {
                Text(
                    text = if (isToday) "Hari Ini" else "Kosong",
                    fontSize = 9.sp,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                    color = if (isToday) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 5.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AdvanceRecordChip(
    record: ScanRecord,
    file: File,
    isSelected: Boolean,
    badgeText: String = "AWAL",
    badgeColor: Color = SnapColors.BlueChoice,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    var thumb by remember(file.absolutePath, record.savedAtMillis) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file.absolutePath, record.savedAtMillis) {
        thumb = withContext(Dispatchers.IO) { ImageCompressor.decodeThumbnail(file, 200) }
    }

    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else badgeColor.copy(alpha = 0.55f)
        )
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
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
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = record.formattedShortDate(),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = badgeColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = FormatUtils.formatFileSize(record.fileSizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun UpdateBannerStrip(
    state: UpdateDownloadState,
    onInstallClick: (String) -> Unit
) {
    when (state) {
        is UpdateDownloadState.Downloading -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Muat turun v${state.versionName}...",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (state.totalBytes > 0L) {
                            "${FormatUtils.formatFileSize(state.downloadedBytes)} / ${FormatUtils.formatFileSize(state.totalBytes)}"
                        } else {
                            FormatUtils.formatFileSize(state.downloadedBytes)
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                if (state.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { state.progressFraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        is UpdateDownloadState.Verifying -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(
                    text = "Mengesahkan saiz & integriti APK v${state.versionName}...",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
        is UpdateDownloadState.ReadyToInstall -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SnapColors.GreenOk.copy(alpha = 0.16f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = SnapColors.GreenOk,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "v${state.versionName} sedia (${FormatUtils.formatFileSize(state.apkSizeBytes)})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onInstallClick(state.apkPath) }) {
                    Text("Pasang", fontWeight = FontWeight.Bold)
                }
            }
        }
        else -> Unit
    }
}
