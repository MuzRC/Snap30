package com.muz.snap30.engine

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.tasks.await

/**
 * Pembungkus Google ML Kit Document Scanner (100% offline selepas model tersedia):
 * - Had 1 muka surat tunggal (sesuai konsep 1 gambar 1 hari)
 * - Auto-kesan 4 bucu kertas, kasi lurus perspektif, buang bayang & kesan kotoran
 * - Menyokong import 1 gambar terus dari galeri sebagai sandaran
 */
object ScanLauncherHelper {

    fun createScannerClient(allowGalleryInsideScanner: Boolean = true): GmsDocumentScanner {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(allowGalleryInsideScanner)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        return GmsDocumentScanning.getClient(options)
    }

    fun isPlayServicesAvailable(context: Context): Boolean {
        val status = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        return status == ConnectionResult.SUCCESS
    }

    /**
     * Dapatkan IntentSender untuk melancarkan pengimbas dokumen ML Kit.
     */
    suspend fun prepareScanIntentSender(
        activity: Activity,
        allowGalleryInsideScanner: Boolean = true
    ): Result<IntentSender> {
        if (!isPlayServicesAvailable(activity)) {
            return Result.failure(
                IllegalStateException(
                    "Google Play Services tidak tersedia pada peranti ini. Gunakan butang Import Gambar."
                )
            )
        }
        return runCatching {
            val client = createScannerClient(allowGalleryInsideScanner)
            client.getStartScanIntent(activity).await()
        }.recoverCatching { err ->
            val msg = err.localizedMessage.orEmpty()
            val friendly = when {
                msg.contains("UNSUPPORTED", ignoreCase = true) ->
                    "Peranti ini tidak menyokong ML Kit Document Scanner (RAM minimum 1.7 GB). Gunakan butang Import."
                else ->
                    "Gagal membuka pengimbas dokumen: ${msg.ifBlank { "Sila cuba lagi." }}"
            }
            throw IllegalStateException(friendly, err)
        }
    }

    /**
     * Ekstrak Uri imej tunggal JPEG daripada keputusan ActivityResult ML Kit.
     */
    fun extractScannedImageUri(resultCode: Int, data: Intent?): Uri? {
        if (resultCode != Activity.RESULT_OK || data == null) return null
        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(data) ?: return null
        return scanResult.pages?.firstOrNull()?.imageUri
    }
}
