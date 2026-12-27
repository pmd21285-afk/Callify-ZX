package com.example.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

data class DeltaPatchInfo(
    val fromVersionCode: Int,
    val patchUrl: String,
    val patchSha256: String,
    val patchSizeBytes: Long,
    val targetApkSha256: String
)

enum class UpdateType(val wireValue: String, val label: String) {
    NORMAL("normal", "Normal"),
    IMPORTANT("important", "Important"),
    CRITICAL("critical", "Critical");

    companion object {
        fun fromWire(value: String?, isMandatoryFallback: Boolean = false): UpdateType {
            val clean = value?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when (clean) {
                "critical", "mandatory" -> CRITICAL
                "important", "recommended" -> IMPORTANT
                "normal", "optional" -> NORMAL
                else -> if (isMandatoryFallback) CRITICAL else NORMAL
            }
        }
    }
}

enum class UpdateErrorKind {
    NONE,
    NOT_PUBLISHED,
    NETWORK,
    PERMISSION_DENIED,
    INVALID_MANIFEST,
    SECURITY,
    STORAGE,
    UNKNOWN
}

data class ManifestFetchResult(
    val manifest: UpdateManifest?,
    val errorKind: UpdateErrorKind = UpdateErrorKind.NONE,
    val detail: String = "",
    val sourceChecked: String = "firestore:app_updates/latest"
)

data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val title: String,
    val releaseDate: String,
    val releaseNotes: List<String>,
    val fullApkUrl: String,
    val fullApkSha256: String,
    val fullApkSizeBytes: Long,
    val deltaUpdates: List<DeltaPatchInfo> = emptyList(),
    val isMandatory: Boolean = false,
    val published: Boolean = true,
    val authorName: String = "",
    val buildNumber: Int = versionCode,
    val minSupportedVersionCode: Int = 0,
    val bugFixes: List<String> = emptyList(),
    val updateType: UpdateType = if (isMandatory) UpdateType.CRITICAL else UpdateType.NORMAL
) {
    fun requiresMandatoryUpdate(installedVersionCode: Int): Boolean {
        return isMandatory ||
            updateType == UpdateType.CRITICAL ||
            (minSupportedVersionCode > 0 && installedVersionCode < minSupportedVersionCode)
    }
}

sealed interface UpdateState {
    object Idle : UpdateState
    object Checking : UpdateState
    data class UpToDate(val currentVersionName: String, val currentVersionCode: Int) : UpdateState
    data class Available(
        val manifest: UpdateManifest,
        val deltaPatch: DeltaPatchInfo?,
        val canUseDelta: Boolean,
        val storageWarning: String? = null
    ) : UpdateState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val isDelta: Boolean,
        val statusMessage: String,
        val speedBytesPerSec: Long = 0L,
        val manifest: UpdateManifest? = null
    ) : UpdateState
    data class Paused(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val isDelta: Boolean,
        val manifest: UpdateManifest,
        val statusMessage: String
    ) : UpdateState
    data class Patching(
        val progress: Float,
        val statusMessage: String
    ) : UpdateState
    data class Verifying(
        val step: String
    ) : UpdateState
    data class ReadyToInstall(
        val apkFile: File,
        val isDeltaReconstructed: Boolean,
        val versionLabel: String,
        val apkSizeFormatted: String,
        val isMandatory: Boolean = false
    ) : UpdateState
    data class Error(
        val message: String,
        val canRetryFull: Boolean = false,
        val failedManifest: UpdateManifest? = null,
        val errorKind: UpdateErrorKind = UpdateErrorKind.UNKNOWN,
        val diagnosticSource: String = ""
    ) : UpdateState
}

/**
 * Callify Hybrid Smart Update Manager.
 * Handles zero-budget version checking (Firestore Spark read-only manifest + optional HTTPS JSON),
 * verified binary delta patching, mandatory SHA-256 & signature verification, automatic Full APK
 * fallback, and safe PackageInstaller handoff.
 */
class CallifyUpdateManager(
    private val context: Context,
    private val manifestProvider: (suspend (customUrl: String?) -> UpdateManifest?)? = null,
    private val downloader: ((url: String, outFile: File, onProgress: (Long, Long) -> Unit) -> Boolean)? = null,
    private val signatureVerifier: (Context, File) -> Boolean =
        CallifyUpdateCrypto::verifyApkSignatureMatches,
    private val candidateVerifier: (Context, File, Int?) -> Boolean =
        CallifyUpdateCrypto::verifyCandidateApkMatchesInstalled,
    private val installedApkFileProvider: () -> File = { File(context.applicationInfo.sourceDir) },
    private val storageFreeSpaceProvider: () -> Long = {
        File(context.cacheDir, "updates").apply { mkdirs() }.freeSpace
    },
    currentVersionCodeOverride: Int? = null,
    currentVersionNameOverride: String? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    private val _activeManifest = MutableStateFlow<UpdateManifest?>(null)
    val activeManifest: StateFlow<UpdateManifest?> = _activeManifest.asStateFlow()

    @Volatile private var pauseRequested = false
    @Volatile private var cancelRequested = false
    private var activeDownloadJob: Job? = null

    private val firestore: FirebaseFirestore? by lazy {
        runCatching {
            val dbId = runCatching { context.getString(R.string.firestore_database_id).trim() }.getOrDefault("")
            if (dbId.isNotBlank()) FirebaseFirestore.getInstance(dbId) else FirebaseFirestore.getInstance()
        }.getOrNull()
    }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    // Current app version details
    val currentVersionCode: Int = currentVersionCodeOverride ?: try {
        val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (pInfo.longVersionCode and 0xFFFFFFFFL).toInt()
        } else {
            @Suppress("DEPRECATION")
            pInfo.versionCode
        }
    } catch (_: Exception) {
        BuildConfig.VERSION_CODE
    }

    val currentVersionName: String = currentVersionNameOverride ?: try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: BuildConfig.VERSION_NAME
    } catch (_: Exception) {
        BuildConfig.VERSION_NAME
    }

    private val updatesDir: File by lazy {
        File(context.cacheDir, "updates").apply { mkdirs() }
    }

    /**
     * Checks remote manifest for available updates.
     * Queries Firestore `app_updates/latest` first, then optional HTTPS JSON manifest URL.
     * Never falls back to fabricated/placeholder update entries.
     */
    fun checkForUpdates(customManifestUrl: String? = null) {
        scope.launch {
            checkForUpdatesSuspend(customManifestUrl)
        }
    }

    /**
     * Zero-Budget Spark real-time listener watching `app_updates/latest`.
     * Uses 1 initial read per app session and delivers live updates while open.
     * Caller must call `registration.remove()` when leaving scope.
     */
    fun startManifestListener(
        onUpdateAvailable: (UpdateManifest) -> Unit
    ): ListenerRegistration? {
        val db = firestore ?: return null
        return runCatching {
            db.collection("app_updates").document("latest")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        logD("Manifest listener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    val data = snapshot?.data ?: return@addSnapshotListener
                    val manifest = parseManifestMap(data) ?: return@addSnapshotListener
                    if (!manifest.published) {
                        _activeManifest.value = null
                        return@addSnapshotListener
                    }
                    if (manifest.versionCode > currentVersionCode) {
                        _activeManifest.value = manifest
                        onUpdateAvailable(manifest)
                    } else {
                        _activeManifest.value = null
                    }
                }
        }.getOrNull()
    }

    suspend fun checkForUpdatesSuspend(customManifestUrl: String? = null) {
        _updateState.value = UpdateState.Checking
        try {
            val fetchResult = if (manifestProvider != null) {
                val provided = manifestProvider.invoke(customManifestUrl)
                if (provided != null) {
                    ManifestFetchResult(provided, UpdateErrorKind.NONE, sourceChecked = "provider")
                } else {
                    ManifestFetchResult(
                        manifest = null,
                        errorKind = UpdateErrorKind.NOT_PUBLISHED,
                        detail = "No published update manifest is available yet. Super Admin can publish an update from Admin Panel → Smart Update Dashboard.",
                        sourceChecked = "provider"
                    )
                }
            } else {
                fetchManifestWithDiagnostics(customManifestUrl)
            }

            runCatching { UpdateNotificationPrefs.setLastCheckedAtMs(context, System.currentTimeMillis()) }

            val manifest = fetchResult.manifest
            if (manifest == null) {
                _activeManifest.value = null
                _updateState.value = UpdateState.Error(
                    message = fetchResult.detail.ifBlank {
                        "No published update manifest is available yet. Super Admin can publish an update from Admin Panel → Smart Update Dashboard."
                    },
                    errorKind = if (fetchResult.errorKind == UpdateErrorKind.NONE) {
                        UpdateErrorKind.NOT_PUBLISHED
                    } else {
                        fetchResult.errorKind
                    },
                    diagnosticSource = fetchResult.sourceChecked
                )
                return
            }

            if (!manifest.published) {
                _activeManifest.value = null
                _updateState.value = UpdateState.UpToDate(currentVersionName, currentVersionCode)
                return
            }

            if (!isPublishableManifest(manifest)) {
                _activeManifest.value = null
                _updateState.value = UpdateState.Error(
                    message = explainInvalidManifest(manifest),
                    errorKind = UpdateErrorKind.INVALID_MANIFEST,
                    diagnosticSource = fetchResult.sourceChecked
                )
                return
            }

            if (manifest.versionCode <= currentVersionCode) {
                _activeManifest.value = null
                _updateState.value = UpdateState.UpToDate(currentVersionName, currentVersionCode)
                return
            }

            val effectiveMandatory = manifest.requiresMandatoryUpdate(currentVersionCode)
            val normalizedManifest = manifest.copy(isMandatory = effectiveMandatory)

            _activeManifest.value = normalizedManifest

            val delta = normalizedManifest.deltaUpdates.firstOrNull {
                isUsableDelta(it, currentVersionCode, normalizedManifest)
            }
            val baseApk = installedApkFileProvider()
            val baseApkAccessible = baseApk.exists() && baseApk.canRead()
            val availableBytes = storageFreeSpaceProvider()

            val deltaRequiredBytes = if (delta != null) {
                delta.patchSizeBytes + normalizedManifest.fullApkSizeBytes
            } else {
                Long.MAX_VALUE
            }
            val hasDeltaSpace = delta != null && CallifyUpdateCrypto.hasSufficientSpace(
                directory = updatesDir,
                requiredBytes = deltaRequiredBytes,
                safetyBufferBytes = SAFETY_BUFFER_BYTES,
                availableBytesOverride = availableBytes
            )
            val hasFullSpace = CallifyUpdateCrypto.hasSufficientSpace(
                directory = updatesDir,
                requiredBytes = normalizedManifest.fullApkSizeBytes,
                safetyBufferBytes = SAFETY_BUFFER_BYTES,
                availableBytesOverride = availableBytes
            )

            val canUseDelta = delta != null && baseApkAccessible && hasDeltaSpace

            val storageWarning = when {
                !hasFullSpace -> {
                    val needed = normalizedManifest.fullApkSizeBytes + SAFETY_BUFFER_BYTES
                    "Low storage: at least ${formatBytes(needed)} free space required to download this update."
                }
                delta != null && baseApkAccessible && !hasDeltaSpace -> {
                    val needed = delta.patchSizeBytes + normalizedManifest.fullApkSizeBytes + SAFETY_BUFFER_BYTES
                    "Low storage for delta reconstruction (needs ${formatBytes(needed)}). Full APK download will be used instead."
                }
                else -> null
            }

            _updateState.value = UpdateState.Available(
                manifest = normalizedManifest,
                deltaPatch = if (canUseDelta) delta else null,
                canUseDelta = canUseDelta,
                storageWarning = storageWarning
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logE("Check update failed", e)
            _updateState.value = UpdateState.Error(
                message = "Failed to check for updates: ${e.localizedMessage ?: "Network error"}",
                errorKind = classifyException(e)
            )
        }
    }

    /**
     * Starts the update process using verified Delta patching if feasible,
     * with automatic Full APK fallback on non-security delta errors.
     * Signature mismatches always abort immediately without fallback.
     */
    fun startUpdate(manifest: UpdateManifest, preferDelta: Boolean = true) {
        if (activeDownloadJob?.isActive == true) return
        pauseRequested = false
        cancelRequested = false
        activeDownloadJob = scope.launch {
            startUpdateSuspend(manifest, preferDelta)
        }
    }

    /**
     * Pauses an active download while preserving the partial `.tmp` file so
     * [resumeDownload] can continue with HTTP Range requests when supported.
     */
    fun pauseDownload() {
        val current = _updateState.value as? UpdateState.Downloading ?: return
        pauseRequested = true
        val m = current.manifest ?: _activeManifest.value ?: return
        _updateState.value = UpdateState.Paused(
            progress = current.progress,
            downloadedBytes = current.downloadedBytes,
            totalBytes = current.totalBytes,
            isDelta = current.isDelta,
            manifest = m,
            statusMessage = "Paused at ${(current.progress * 100).toInt()}% (${formatBytes(current.downloadedBytes)} / ${formatBytes(current.totalBytes)})"
        )
    }

    fun resumeDownload(manifest: UpdateManifest, preferDelta: Boolean = false) {
        startUpdate(manifest, preferDelta = preferDelta)
    }

    /**
     * Cancels an active or paused download and cleans up any partial `.tmp` file.
     */
    fun cancelDownload() {
        cancelRequested = true
        pauseRequested = false
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        runCatching {
            updatesDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".tmp") || file.name.endsWith(".patch")) {
                    file.delete()
                }
            }
        }
        val m = _activeManifest.value
        if (m != null && m.published && m.versionCode > currentVersionCode) {
            val delta = m.deltaUpdates.firstOrNull { isUsableDelta(it, currentVersionCode, m) }
            val baseApk = installedApkFileProvider()
            val canUseDelta = delta != null && baseApk.exists() && baseApk.canRead()
            _updateState.value = UpdateState.Available(
                manifest = m,
                deltaPatch = if (canUseDelta) delta else null,
                canUseDelta = canUseDelta
            )
        } else {
            _updateState.value = UpdateState.Idle
        }
    }

    suspend fun startUpdateSuspend(manifest: UpdateManifest, preferDelta: Boolean = true) {
        pauseRequested = false
        cancelRequested = false
        if (!manifest.published) {
            _updateState.value = UpdateState.UpToDate(currentVersionName, currentVersionCode)
            return
        }
        if (!isPublishableManifest(manifest)) {
            _updateState.value = UpdateState.Error(
                "Update blocked: release metadata is incomplete or uses an invalid/placeholder URL or checksum.",
                canRetryFull = false
            )
            return
        }

        if (manifest.versionCode <= currentVersionCode) {
            _updateState.value = UpdateState.UpToDate(currentVersionName, currentVersionCode)
            return
        }
        _activeManifest.value = manifest

        val availableBytes = storageFreeSpaceProvider()
        val delta = manifest.deltaUpdates.firstOrNull {
            isUsableDelta(it, currentVersionCode, manifest)
        }
        val baseApk = installedApkFileProvider()

        if (preferDelta && delta != null && baseApk.exists() && baseApk.canRead()) {
            val hasDeltaSpace = CallifyUpdateCrypto.hasSufficientSpace(
                directory = updatesDir,
                requiredBytes = delta.patchSizeBytes + manifest.fullApkSizeBytes,
                safetyBufferBytes = SAFETY_BUFFER_BYTES,
                availableBytesOverride = availableBytes
            )

            if (hasDeltaSpace) {
                val handled = attemptDeltaUpdate(manifest, delta, baseApk)
                if (handled) return

                logW("Delta update failed. Engaging Full APK fallback...")
                _updateState.value = UpdateState.Downloading(
                    progress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = manifest.fullApkSizeBytes,
                    isDelta = false,
                    statusMessage = "Delta update failed. Falling back to Full APK (${formatBytes(manifest.fullApkSizeBytes)})..."
                )
            } else {
                logW("Insufficient storage for delta reconstruction; checking Full APK fallback.")
            }
        }

        val hasFullSpace = CallifyUpdateCrypto.hasSufficientSpace(
            directory = updatesDir,
            requiredBytes = manifest.fullApkSizeBytes,
            safetyBufferBytes = SAFETY_BUFFER_BYTES,
            availableBytesOverride = availableBytes
        )
        if (!hasFullSpace) {
            val needed = manifest.fullApkSizeBytes + SAFETY_BUFFER_BYTES
            _updateState.value = UpdateState.Error(
                "Insufficient storage space. Free at least ${formatBytes(needed)} and try again.",
                canRetryFull = false
            )
            return
        }

        performFullApkDownload(manifest)
    }

    /**
     * Returns true when the flow ended (either ReadyToInstall or a fatal security error
     * that must NOT fall back). Returns false to trigger Full APK fallback.
     */
    private suspend fun attemptDeltaUpdate(
        manifest: UpdateManifest,
        delta: DeltaPatchInfo,
        baseApk: File
    ): Boolean = withContext(dispatcher) {
        val patchFile = File(updatesDir, "patch_${delta.fromVersionCode}_to_${manifest.versionCode}.patch")
        val reconstructedApk = File(updatesDir, "Callify_v${manifest.versionName}_reconstructed.apk")

        try {
            val expectedTargetSha256 = delta.targetApkSha256.ifBlank { manifest.fullApkSha256 }
            if (!CallifyUpdateCrypto.isValidSha256(delta.patchSha256) ||
                !CallifyUpdateCrypto.isValidSha256(expectedTargetSha256)
            ) {
                logE("Delta checksum metadata missing or invalid; refusing delta path.")
                return@withContext false
            }

            // 1. Download Delta Patch
            _updateState.value = UpdateState.Downloading(
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = delta.patchSizeBytes,
                isDelta = true,
                statusMessage = "Downloading lightweight patch (${formatBytes(delta.patchSizeBytes)})...",
                speedBytesPerSec = 0L,
                manifest = manifest
            )

            val outcome = executeDownload(delta.patchUrl, patchFile, delta.patchSizeBytes) { dl, total, speed ->
                val progress = if (total > 0) (dl.toFloat() / total).coerceIn(0f, 1f) else 0f
                val speedText = if (speed > 0L) " • ${formatSpeed(speed)}" else ""
                _updateState.value = UpdateState.Downloading(
                    progress = progress,
                    downloadedBytes = dl,
                    totalBytes = total,
                    isDelta = true,
                    statusMessage = "Downloading patch: ${(progress * 100).toInt()}% (${formatBytes(dl)} / ${formatBytes(total)})$speedText",
                    speedBytesPerSec = speed,
                    manifest = manifest
                )
            }

            if (outcome == DownloadOutcome.PAUSED) {
                val partial = File("${patchFile.absolutePath}.tmp").takeIf { it.exists() }?.length() ?: 0L
                val p = if (delta.patchSizeBytes > 0L) (partial.toFloat() / delta.patchSizeBytes).coerceIn(0f, 1f) else 0f
                _updateState.value = UpdateState.Paused(
                    progress = p,
                    downloadedBytes = partial,
                    totalBytes = delta.patchSizeBytes,
                    isDelta = true,
                    manifest = manifest,
                    statusMessage = "Patch download paused at ${(p * 100).toInt()}%."
                )
                return@withContext true
            }
            if (outcome == DownloadOutcome.CANCELLED) {
                patchFile.delete()
                File("${patchFile.absolutePath}.tmp").delete()
                return@withContext true
            }
            if (outcome != DownloadOutcome.SUCCESS || !patchFile.exists() || patchFile.length() == 0L) {
                logE("Patch download failed or incomplete")
                patchFile.delete()
                return@withContext false
            }

            // 2. Mandatory Patch SHA-256 verification
            _updateState.value = UpdateState.Verifying("Verifying patch checksum...")
            if (!CallifyUpdateCrypto.verifyChecksum(patchFile, delta.patchSha256)) {
                logE("Patch SHA-256 checksum mismatch!")
                patchFile.delete()
                return@withContext false
            }

            // 3. Apply Delta Patch to construct Target APK
            _updateState.value = UpdateState.Patching(0f, "Reconstructing APK from local base...")
            val patchOk = CallifyDeltaPatcher.applyPatch(baseApk, patchFile, reconstructedApk) { p ->
                _updateState.value = UpdateState.Patching(p, "Reconstructing Callify: ${(p * 100).toInt()}%")
            }

            if (!patchOk || !reconstructedApk.exists() || reconstructedApk.length() == 0L) {
                logE("Delta patching reconstruction failed")
                patchFile.delete()
                reconstructedApk.delete()
                return@withContext false
            }

            // 4. Mandatory Reconstructed APK SHA-256 verification
            _updateState.value = UpdateState.Verifying("Verifying reconstructed APK SHA-256...")
            if (!CallifyUpdateCrypto.verifyChecksum(reconstructedApk, expectedTargetSha256)) {
                logE("Reconstructed APK SHA-256 verification failed!")
                patchFile.delete()
                reconstructedApk.delete()
                return@withContext false
            }

            // 5. Mandatory Digital Signature check against installed app
            _updateState.value = UpdateState.Verifying("Validating digital signature...")
            val sigMatches = signatureVerifier(context, reconstructedApk)
            if (!sigMatches) {
                logE("Digital signature mismatch on reconstructed APK! Blocking installation.")
                patchFile.delete()
                reconstructedApk.delete()
                _updateState.value = UpdateState.Error(
                    "Security Alert: Reconstructed APK signature does not match installed app! Installation blocked.",
                    canRetryFull = false
                )
                return@withContext true // Fatal security error: do not fallback
            }

            patchFile.delete()

            _updateState.value = UpdateState.ReadyToInstall(
                apkFile = reconstructedApk,
                isDeltaReconstructed = true,
                versionLabel = "v${manifest.versionName}",
                apkSizeFormatted = formatBytes(reconstructedApk.length()),
                isMandatory = manifest.isMandatory
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logE("Exception during delta update", e)
            patchFile.delete()
            reconstructedApk.delete()
            false
        }
    }

    private suspend fun performFullApkDownload(manifest: UpdateManifest) = withContext(dispatcher) {
        val targetApk = File(updatesDir, "Callify_v${manifest.versionName}_full.apk")
        try {
            if (!isValidHttpsReleaseUrl(manifest.fullApkUrl) ||
                !CallifyUpdateCrypto.isValidSha256(manifest.fullApkSha256)
            ) {
                _updateState.value = UpdateState.Error(
                    "Security Alert: Full APK URL or SHA-256 checksum is missing or invalid. Download blocked.",
                    canRetryFull = false
                )
                return@withContext
            }

            _updateState.value = UpdateState.Downloading(
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = manifest.fullApkSizeBytes,
                isDelta = false,
                statusMessage = "Downloading complete APK (${formatBytes(manifest.fullApkSizeBytes)})...",
                speedBytesPerSec = 0L,
                manifest = manifest
            )

            val outcome = executeDownload(manifest.fullApkUrl, targetApk, manifest.fullApkSizeBytes) { dl, total, speed ->
                val progress = if (total > 0) (dl.toFloat() / total).coerceIn(0f, 1f) else 0f
                val speedText = if (speed > 0L) " • ${formatSpeed(speed)}" else ""
                _updateState.value = UpdateState.Downloading(
                    progress = progress,
                    downloadedBytes = dl,
                    totalBytes = total,
                    isDelta = false,
                    statusMessage = "Downloading Callify: ${(progress * 100).toInt()}% (${formatBytes(dl)} / ${formatBytes(total)})$speedText",
                    speedBytesPerSec = speed,
                    manifest = manifest
                )
            }

            if (outcome == DownloadOutcome.PAUSED) {
                val partial = File("${targetApk.absolutePath}.tmp").takeIf { it.exists() }?.length() ?: 0L
                val p = if (manifest.fullApkSizeBytes > 0L) (partial.toFloat() / manifest.fullApkSizeBytes).coerceIn(0f, 1f) else 0f
                _updateState.value = UpdateState.Paused(
                    progress = p,
                    downloadedBytes = partial,
                    totalBytes = manifest.fullApkSizeBytes,
                    isDelta = false,
                    manifest = manifest,
                    statusMessage = "Paused at ${(p * 100).toInt()}% (${formatBytes(partial)} / ${formatBytes(manifest.fullApkSizeBytes)})"
                )
                return@withContext
            }

            if (outcome == DownloadOutcome.CANCELLED) {
                targetApk.delete()
                File("${targetApk.absolutePath}.tmp").delete()
                return@withContext
            }

            if (outcome != DownloadOutcome.SUCCESS || !targetApk.exists() || targetApk.length() == 0L) {
                targetApk.delete()
                _updateState.value = UpdateState.Error(
                    "Full APK download failed. Please retry.",
                    canRetryFull = true,
                    failedManifest = manifest
                )
                return@withContext
            }

            // Mandatory Full APK SHA-256 verification
            _updateState.value = UpdateState.Verifying("Verifying APK integrity (SHA-256)...")
            if (!CallifyUpdateCrypto.verifyChecksum(targetApk, manifest.fullApkSha256)) {
                targetApk.delete()
                _updateState.value = UpdateState.Error(
                    "Downloaded APK checksum verification failed. The file may be corrupt.",
                    canRetryFull = true,
                    failedManifest = manifest
                )
                return@withContext
            }

            // Mandatory Digital Signature verification
            _updateState.value = UpdateState.Verifying("Verifying APK digital signature...")
            val sigMatches = signatureVerifier(context, targetApk)
            if (!sigMatches) {
                targetApk.delete()
                _updateState.value = UpdateState.Error(
                    "Security Alert: APK digital signature does not match installed application! Update blocked.",
                    canRetryFull = false
                )
                return@withContext
            }

            _updateState.value = UpdateState.ReadyToInstall(
                apkFile = targetApk,
                isDeltaReconstructed = false,
                versionLabel = "v${manifest.versionName}",
                apkSizeFormatted = formatBytes(targetApk.length()),
                isMandatory = manifest.isMandatory
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logE("Full APK download error", e)
            targetApk.delete()
            _updateState.value = UpdateState.Error(
                "Update download failed: ${e.localizedMessage ?: "Unknown error"}",
                canRetryFull = true,
                failedManifest = manifest
            )
        }
    }

    /**
     * Re-verifies package name, versionCode (> installed), and signing certificate before
     * launching the native Android Package Installer via FileProvider.
     */
    fun launchInstaller(activity: Activity, apkFile: File): Boolean {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            _updateState.value = UpdateState.Error("APK file not found. Please re-download.")
            return false
        }

        val candidateOk = candidateVerifier(activity, apkFile, currentVersionCode + 1)
        if (!candidateOk) {
            apkFile.delete()
            _updateState.value = UpdateState.Error(
                "Security Alert: APK verification failed (package, version, or signature mismatch). Installation blocked.",
                canRetryFull = false
            )
            return false
        }

        // Android 8.0 (API 26+) Install Unknown Apps check
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${activity.packageName}")
                }
                activity.startActivity(intent)
                return false
            }
        }

        return try {
            val apkUri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }

            activity.startActivity(installIntent)
            true
        } catch (e: Exception) {
            logE("Failed to launch package installer", e)
            _updateState.value = UpdateState.Error(
                "Could not launch package installer: ${e.localizedMessage}"
            )
            false
        }
    }

    suspend fun fetchManifestWithDiagnostics(customUrl: String? = null): ManifestFetchResult =
        withContext(dispatcher) {
            var firestoreErrorKind = UpdateErrorKind.NONE
            var firestoreDetail = ""
            var firestoreExistsButInvalid = false

            // 1. Try Firestore first (Zero-Budget, 1 read under Spark free quota)
            try {
                val db = firestore
                if (db != null) {
                    val doc = db.collection("app_updates").document("latest").get().await()
                    if (doc.exists() && doc.data != null) {
                        val parsed = parseManifestMap(doc.data!!)
                        if (parsed != null) {
                            return@withContext ManifestFetchResult(
                                manifest = parsed,
                                errorKind = UpdateErrorKind.NONE,
                                sourceChecked = "firestore:app_updates/latest"
                            )
                        }
                        firestoreExistsButInvalid = true
                        firestoreErrorKind = UpdateErrorKind.INVALID_MANIFEST
                        firestoreDetail = "Firestore app_updates/latest exists but failed strict HTTPS/SHA-256/size validation."
                        logW(firestoreDetail)
                    } else {
                        firestoreErrorKind = UpdateErrorKind.NOT_PUBLISHED
                        firestoreDetail = "No published update manifest in Firestore app_updates/latest yet."
                    }
                } else {
                    firestoreErrorKind = UpdateErrorKind.UNKNOWN
                    firestoreDetail = "Firestore client is unavailable on this device."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                firestoreErrorKind = classifyException(e)
                firestoreDetail = when (firestoreErrorKind) {
                    UpdateErrorKind.PERMISSION_DENIED ->
                        "Permission denied reading app_updates/latest. Sign in first or verify Firestore rules."
                    UpdateErrorKind.NETWORK ->
                        "Network unavailable while checking updates. Connect to the internet and tap Retry Check."
                    else ->
                        "Unable to read update manifest: ${e.localizedMessage ?: e.javaClass.simpleName}"
                }
                logD("Firestore manifest check ($firestoreErrorKind): ${e.message}")
            }

            // 2. Optional HTTPS JSON manifest fallback (custom URL, saved preference, or configured default)
            val savedCustomUrl = runCatching { UpdateNotificationPrefs.getCustomManifestUrl(context) }.getOrDefault("")
            val targetUrl = (customUrl ?: savedCustomUrl.ifBlank { DEFAULT_GITHUB_MANIFEST_URL }).trim()
            if (isValidHttpsReleaseUrl(targetUrl)) {
                try {
                    val conn = URL(targetUrl).openConnection() as HttpURLConnection
                    conn.connectTimeout = 8000
                    conn.readTimeout = 8000
                    conn.requestMethod = "GET"
                    conn.instanceFollowRedirects = true
                    val code = conn.responseCode
                    if (code == HttpURLConnection.HTTP_OK) {
                        val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
                        val parsed = parseManifestJson(jsonText)
                        if (parsed != null) {
                            return@withContext ManifestFetchResult(
                                manifest = parsed,
                                errorKind = UpdateErrorKind.NONE,
                                sourceChecked = targetUrl
                            )
                        }
                        return@withContext ManifestFetchResult(
                            manifest = null,
                            errorKind = UpdateErrorKind.INVALID_MANIFEST,
                            detail = "Remote HTTPS manifest JSON is invalid or missing HTTPS URL / SHA-256 / file size.",
                            sourceChecked = targetUrl
                        )
                    } else {
                        logW("Remote manifest HTTP status: $code")
                        return@withContext ManifestFetchResult(
                            manifest = null,
                            errorKind = if (code == 404) UpdateErrorKind.NOT_PUBLISHED else UpdateErrorKind.NETWORK,
                            detail = "HTTPS manifest returned HTTP $code from $targetUrl.",
                            sourceChecked = targetUrl
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logD("Remote manifest fetch failed from $targetUrl: ${e.message}")
                    return@withContext ManifestFetchResult(
                        manifest = null,
                        errorKind = classifyException(e),
                        detail = "Could not reach HTTPS manifest URL ($targetUrl): ${e.localizedMessage ?: "Network error"}",
                        sourceChecked = targetUrl
                    )
                }
            }

            if (firestoreExistsButInvalid) {
                return@withContext ManifestFetchResult(
                    manifest = null,
                    errorKind = UpdateErrorKind.INVALID_MANIFEST,
                    detail = firestoreDetail,
                    sourceChecked = "firestore:app_updates/latest"
                )
            }

            val finalDetail = when (firestoreErrorKind) {
                UpdateErrorKind.NOT_PUBLISHED ->
                    "No update is published yet. Current app is v$currentVersionName (Build $currentVersionCode). Super Admin can publish a verified release from Admin Panel → Smart Update Dashboard."
                else -> firestoreDetail
            }

            return@withContext ManifestFetchResult(
                manifest = null,
                errorKind = if (firestoreErrorKind == UpdateErrorKind.NONE) UpdateErrorKind.NOT_PUBLISHED else firestoreErrorKind,
                detail = finalDetail,
                sourceChecked = "firestore:app_updates/latest"
            )
        }

    /**
     * Parses a Firestore document map (`app_updates/latest`) into a strictly validated [UpdateManifest],
     * including `deltaUpdates`. Invalid/incomplete deltas are safely discarded; an invalid base
     * manifest returns null.
     */
    fun parseManifestMap(data: Map<String, Any?>): UpdateManifest? {
        return try {
            val vCode = (data["versionCode"] as? Number)?.toInt() ?: 0
            val vName = (data["versionName"] as? String)?.trim().orEmpty()
            val title = (data["title"] as? String)?.trim().orEmpty().ifBlank { "Callify Update" }
            val releaseDate = (data["releaseDate"] as? String)?.trim().orEmpty()
            val rawNotes = (data["releaseNotes"] as? List<*>)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                ?: emptyList()
            val fullUrl = (data["fullApkUrl"] as? String)?.trim().orEmpty()
            val fullSha256 = (data["fullApkSha256"] as? String)?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val fullSize = (data["fullApkSizeBytes"] as? Number)?.toLong() ?: 0L
            val isMandatory = (data["isMandatory"] as? Boolean) ?: false
            val published = (data["published"] as? Boolean) ?: true
            val authorName = (data["authorName"] as? String)?.trim().orEmpty()
            val decodedMeta = decodeExtendedReleaseNotes(rawNotes, isMandatory, vCode)

            val rawDeltas = (data["deltaUpdates"] as? List<*>).orEmpty()
            val parsedDeltas = rawDeltas.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                val fromCode = (map["fromVersionCode"] as? Number)?.toInt() ?: return@mapNotNull null
                val patchUrl = (map["patchUrl"] as? String)?.trim().orEmpty()
                val patchSha256 = (map["patchSha256"] as? String)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val patchSize = (map["patchSizeBytes"] as? Number)?.toLong() ?: 0L
                val targetSha = (map["targetApkSha256"] as? String)
                    ?.trim()
                    ?.lowercase(Locale.ROOT)
                    .orEmpty()
                    .ifBlank { fullSha256 }

                DeltaPatchInfo(
                    fromVersionCode = fromCode,
                    patchUrl = patchUrl,
                    patchSha256 = patchSha256,
                    patchSizeBytes = patchSize,
                    targetApkSha256 = targetSha
                )
            }

            val baseManifest = UpdateManifest(
                versionCode = vCode,
                versionName = vName,
                title = title,
                releaseDate = releaseDate,
                releaseNotes = decodedMeta.whatsNew,
                fullApkUrl = fullUrl,
                fullApkSha256 = fullSha256,
                fullApkSizeBytes = fullSize,
                deltaUpdates = emptyList(),
                isMandatory = isMandatory || decodedMeta.updateType == UpdateType.CRITICAL,
                published = published,
                authorName = authorName,
                buildNumber = decodedMeta.buildNumber,
                minSupportedVersionCode = decodedMeta.minSupportedVersionCode,
                bugFixes = decodedMeta.bugFixes,
                updateType = decodedMeta.updateType
            )

            if (!isPublishableManifest(baseManifest)) return null

            val usableDeltas = parsedDeltas.filter { isUsableDelta(it, it.fromVersionCode, baseManifest) }
            baseManifest.copy(deltaUpdates = usableDeltas)
        } catch (e: Exception) {
            logE("Error parsing Firestore manifest map", e)
            null
        }
    }

    /**
     * Parses a remote JSON manifest string into a strictly validated [UpdateManifest].
     * Returns null when required Full APK fields, HTTPS URL, size, or SHA-256 are invalid.
     */
    fun parseManifestJson(jsonStr: String): UpdateManifest? {
        return try {
            val root = JSONObject(jsonStr)
            val vCode = root.optInt("versionCode", 0)
            val vName = root.optString("versionName", "").trim()
            val title = root.optString("title", "Callify Smart Update").trim().ifBlank { "Callify Smart Update" }
            val releaseDate = root.optString("releaseDate", "").trim()
            val fullUrl = root.optString("fullApkUrl", "").trim()
            val fullSha256 = root.optString("fullApkSha256", "").trim().lowercase(Locale.ROOT)
            val fullSize = root.optLong("fullApkSizeBytes", 0L)
            val isMandatory = root.optBoolean("isMandatory", false)
            val published = root.optBoolean("published", true)
            val authorName = root.optString("authorName", "").trim()

            val rawNotes = ArrayList<String>()
            val notesArr = root.optJSONArray("releaseNotes")
            if (notesArr != null) {
                for (i in 0 until notesArr.length()) {
                    val note = notesArr.optString(i).trim()
                    if (note.isNotEmpty()) rawNotes.add(note)
                }
            }
            val decodedMeta = decodeExtendedReleaseNotes(rawNotes, isMandatory, vCode)
            val explicitBuild = root.optInt("buildNumber", decodedMeta.buildNumber).takeIf { it > 0 } ?: vCode
            val explicitMinVc = root.optInt("minSupportedVersionCode", decodedMeta.minSupportedVersionCode).coerceAtLeast(0)
            val explicitType = if (root.has("updateType")) {
                UpdateType.fromWire(root.optString("updateType"), isMandatory)
            } else {
                decodedMeta.updateType
            }
            val explicitBugFixes = ArrayList<String>()
            val fixesArr = root.optJSONArray("bugFixes")
            if (fixesArr != null) {
                for (i in 0 until fixesArr.length()) {
                    val fix = fixesArr.optString(i).trim()
                    if (fix.isNotEmpty()) explicitBugFixes.add(fix)
                }
            }
            val finalBugFixes = if (explicitBugFixes.isNotEmpty()) explicitBugFixes else decodedMeta.bugFixes

            val parsedDeltas = ArrayList<DeltaPatchInfo>()
            val deltasArr = root.optJSONArray("deltaUpdates")
            if (deltasArr != null) {
                for (i in 0 until deltasArr.length()) {
                    val dObj = deltasArr.optJSONObject(i) ?: continue
                    val fromCode = dObj.optInt("fromVersionCode", 0)
                    if (fromCode <= 0) continue
                    val targetSha = dObj.optString("targetApkSha256", "")
                        .trim()
                        .lowercase(Locale.ROOT)
                        .ifBlank { fullSha256 }
                    parsedDeltas.add(
                        DeltaPatchInfo(
                            fromVersionCode = fromCode,
                            patchUrl = dObj.optString("patchUrl", "").trim(),
                            patchSha256 = dObj.optString("patchSha256", "").trim().lowercase(Locale.ROOT),
                            patchSizeBytes = dObj.optLong("patchSizeBytes", 0L),
                            targetApkSha256 = targetSha
                        )
                    )
                }
            }

            val baseManifest = UpdateManifest(
                versionCode = vCode,
                versionName = vName,
                title = title,
                releaseDate = releaseDate,
                releaseNotes = decodedMeta.whatsNew,
                fullApkUrl = fullUrl,
                fullApkSha256 = fullSha256,
                fullApkSizeBytes = fullSize,
                deltaUpdates = emptyList(),
                isMandatory = isMandatory || explicitType == UpdateType.CRITICAL,
                published = published,
                authorName = authorName,
                buildNumber = explicitBuild,
                minSupportedVersionCode = explicitMinVc,
                bugFixes = finalBugFixes,
                updateType = explicitType
            )

            if (!isPublishableManifest(baseManifest)) return null

            val usableDeltas = parsedDeltas.filter { isUsableDelta(it, it.fromVersionCode, baseManifest) }
            baseManifest.copy(deltaUpdates = usableDeltas)
        } catch (e: Exception) {
            logE("Error parsing manifest JSON", e)
            null
        }
    }

    fun resetState() {
        _updateState.value = UpdateState.Idle
    }

    fun formatBytes(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        return when {
            safeBytes >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB", safeBytes.toDouble() / (1024L * 1024L))
            safeBytes >= 1024L ->
                String.format(Locale.US, "%.1f KB", safeBytes.toDouble() / 1024L)
            else -> "$safeBytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", safe.toDouble() / (1024L * 1024L))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB/s", safe.toDouble() / 1024L)
            safe > 0L -> "$safe B/s"
            else -> ""
        }
    }

    private enum class DownloadOutcome { SUCCESS, PAUSED, CANCELLED, FAILED }

    private fun executeDownload(
        urlStr: String,
        outFile: File,
        expectedTotalBytes: Long,
        onProgress: (downloaded: Long, total: Long, speedBytesPerSec: Long) -> Unit
    ): DownloadOutcome {
        val custom = downloader
        if (custom != null) {
            val startedNs = System.nanoTime()
            var lastBytes = 0L
            val ok = custom(urlStr, outFile) { dl, total ->
                val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                val speed = ((dl - 0L) / elapsedSec).toLong().coerceAtLeast(0L)
                lastBytes = dl
                onProgress(dl, if (total > 0L) total else expectedTotalBytes, speed)
            }
            return when {
                cancelRequested -> DownloadOutcome.CANCELLED
                pauseRequested -> DownloadOutcome.PAUSED
                ok && lastBytes >= 0L -> DownloadOutcome.SUCCESS
                else -> DownloadOutcome.FAILED
            }
        }
        return defaultDownloadFileResumable(
            urlStr = urlStr,
            outFile = outFile,
            expectedTotalBytes = expectedTotalBytes,
            isPauseRequested = { pauseRequested },
            isCancelRequested = { cancelRequested },
            onProgress = onProgress
        )
    }

    fun computeSavingsPercent(fullBytes: Long, patchBytes: Long): Int {
        if (fullBytes <= 0L || patchBytes <= 0L || patchBytes >= fullBytes) return 0
        return (((fullBytes - patchBytes).toDouble() / fullBytes.toDouble()) * 100.0).toInt()
    }

    companion object {
        private const val TAG = "CallifyUpdateManager"
        const val SAFETY_BUFFER_BYTES = 30L * 1024L * 1024L

        /**
         * Intentionally blank until a real public HTTPS release manifest URL is supplied.
         * No placeholder GitHub repository URLs are embedded.
         */
        const val DEFAULT_GITHUB_MANIFEST_URL = ""

        private val PLACEHOLDER_MARKERS = listOf(
            "<your-username>",
            "your-username",
            "placeholder",
            "example.com",
            "github.com/callify/releases",
            "raw.githubusercontent.com/callify/releases"
        )

        private fun logI(msg: String) {
            runCatching { Log.i(TAG, msg) }.onFailure { println("[$TAG] $msg") }
        }

        private fun logD(msg: String) {
            runCatching { Log.d(TAG, msg) }.onFailure { println("[$TAG DEBUG] $msg") }
        }

        private fun logW(msg: String) {
            runCatching { Log.w(TAG, msg) }.onFailure { println("[$TAG WARN] $msg") }
        }

        private fun logE(msg: String, tr: Throwable? = null) {
            runCatching { Log.e(TAG, msg, tr) }.onFailure {
                println("[$TAG ERROR] $msg ${tr?.message.orEmpty()}")
            }
        }

        fun isValidHttpsReleaseUrl(url: String?): Boolean {
            val trimmed = url?.trim().orEmpty()
            if (trimmed.isEmpty() || !trimmed.startsWith("https://", ignoreCase = true)) {
                return false
            }
            val lower = trimmed.lowercase(Locale.ROOT)
            if (PLACEHOLDER_MARKERS.any { lower.contains(it) }) {
                return false
            }
            return try {
                val uri = URI(trimmed)
                uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
            } catch (_: Exception) {
                false
            }
        }

        fun isPublishableManifest(manifest: UpdateManifest): Boolean {
            return manifest.versionCode > 0 &&
                manifest.versionName.isNotBlank() &&
                manifest.fullApkSizeBytes > 0L &&
                CallifyUpdateCrypto.isValidSha256(manifest.fullApkSha256) &&
                isValidHttpsReleaseUrl(manifest.fullApkUrl)
        }

        fun explainInvalidManifest(manifest: UpdateManifest): String {
            return when {
                manifest.versionCode <= 0 -> "Update manifest is invalid: missing positive versionCode."
                manifest.versionName.isBlank() -> "Update manifest is invalid: missing versionName."
                !isValidHttpsReleaseUrl(manifest.fullApkUrl) -> "Update manifest blocked: APK URL must be a valid non-placeholder https:// link."
                !CallifyUpdateCrypto.isValidSha256(manifest.fullApkSha256) -> "Update manifest blocked: SHA-256 checksum must be 64 hex characters."
                manifest.fullApkSizeBytes <= 0L -> "Update manifest is invalid: missing positive APK file size."
                else -> "Update manifest is incomplete or invalid."
            }
        }

        fun classifyException(e: Throwable): UpdateErrorKind {
            val msg = e.message.orEmpty().lowercase(Locale.ROOT)
            val cls = e.javaClass.name.lowercase(Locale.ROOT)
            return when {
                msg.contains("permission_denied") || msg.contains("permission denied") ||
                    msg.contains("unauthenticated") || msg.contains("insufficient permissions") ->
                    UpdateErrorKind.PERMISSION_DENIED
                cls.contains("unknownhost") || cls.contains("sockettimeout") || cls.contains("connectexception") ||
                    cls.contains("ioexception") || msg.contains("unavailable") || msg.contains("offline") ||
                    msg.contains("timeout") || msg.contains("deadline_exceeded") || msg.contains("network") ->
                    UpdateErrorKind.NETWORK
                else -> UpdateErrorKind.UNKNOWN
            }
        }

        // Structured encoding inside releaseNotes keeps 100% compatibility with existing firestore.rules
        private const val TAG_BUILD = "[BUILD:"
        private const val TAG_MIN_VC = "[MIN_VC:"
        private const val TAG_TYPE = "[TYPE:"
        private const val TAG_FIX = "[FIX] "
        private const val TAG_NEW = "[NEW] "

        data class DecodedReleaseNotes(
            val whatsNew: List<String>,
            val bugFixes: List<String>,
            val buildNumber: Int,
            val minSupportedVersionCode: Int,
            val updateType: UpdateType
        )

        fun encodeExtendedReleaseNotes(
            whatsNew: List<String>,
            bugFixes: List<String>,
            buildNumber: Int,
            minSupportedVersionCode: Int,
            updateType: UpdateType
        ): List<String> {
            val out = mutableListOf<String>()
            out.add("$TAG_TYPE${updateType.name}]")
            if (buildNumber > 0) out.add("$TAG_BUILD$buildNumber]")
            if (minSupportedVersionCode > 0) out.add("$TAG_MIN_VC$minSupportedVersionCode]")
            whatsNew.map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add("$TAG_NEW$it") }
            bugFixes.map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add("$TAG_FIX$it") }
            return out.take(30)
        }

        fun decodeExtendedReleaseNotes(
            rawNotes: List<String>,
            isMandatory: Boolean,
            versionCodeFallback: Int
        ): DecodedReleaseNotes {
            val whatsNew = mutableListOf<String>()
            val bugFixes = mutableListOf<String>()
            var buildNum = versionCodeFallback
            var minVc = 0
            var type: UpdateType? = null

            rawNotes.forEach { raw ->
                val line = raw.trim()
                when {
                    line.startsWith(TAG_TYPE) && line.endsWith("]") -> {
                        val value = line.removePrefix(TAG_TYPE).removeSuffix("]")
                        type = UpdateType.fromWire(value, isMandatory)
                    }
                    line.startsWith(TAG_BUILD) && line.endsWith("]") -> {
                        val parsed = line.removePrefix(TAG_BUILD).removeSuffix("]").toIntOrNull()
                        if (parsed != null && parsed > 0) buildNum = parsed
                    }
                    line.startsWith(TAG_MIN_VC) && line.endsWith("]") -> {
                        val parsed = line.removePrefix(TAG_MIN_VC).removeSuffix("]").toIntOrNull()
                        if (parsed != null && parsed >= 0) minVc = parsed
                    }
                    line.startsWith(TAG_FIX) -> {
                        line.removePrefix(TAG_FIX).trim().takeIf { it.isNotEmpty() }?.let(bugFixes::add)
                    }
                    line.startsWith(TAG_NEW) -> {
                        line.removePrefix(TAG_NEW).trim().takeIf { it.isNotEmpty() }?.let(whatsNew::add)
                    }
                    line.isNotEmpty() -> whatsNew.add(line)
                }
            }
            return DecodedReleaseNotes(
                whatsNew = whatsNew,
                bugFixes = bugFixes,
                buildNumber = buildNum,
                minSupportedVersionCode = minVc,
                updateType = type ?: if (isMandatory) UpdateType.CRITICAL else UpdateType.NORMAL
            )
        }

        fun buildManifestJsonString(manifest: UpdateManifest): String {
            val root = JSONObject()
            root.put("versionCode", manifest.versionCode)
            root.put("versionName", manifest.versionName)
            root.put("buildNumber", manifest.buildNumber)
            root.put("title", manifest.title)
            root.put("releaseDate", manifest.releaseDate)
            root.put("updateType", manifest.updateType.wireValue)
            root.put("minSupportedVersionCode", manifest.minSupportedVersionCode)
            root.put("isMandatory", manifest.isMandatory)
            root.put("published", manifest.published)
            root.put("authorName", manifest.authorName)
            root.put("fullApkUrl", manifest.fullApkUrl)
            root.put("fullApkSha256", manifest.fullApkSha256.lowercase(Locale.ROOT))
            root.put("fullApkSizeBytes", manifest.fullApkSizeBytes)
            val notesArr = org.json.JSONArray()
            encodeExtendedReleaseNotes(
                whatsNew = manifest.releaseNotes,
                bugFixes = manifest.bugFixes,
                buildNumber = manifest.buildNumber,
                minSupportedVersionCode = manifest.minSupportedVersionCode,
                updateType = manifest.updateType
            ).forEach { notesArr.put(it) }
            root.put("releaseNotes", notesArr)
            val fixesArr = org.json.JSONArray()
            manifest.bugFixes.forEach { fixesArr.put(it) }
            root.put("bugFixes", fixesArr)
            root.put("deltaUpdates", org.json.JSONArray())
            return root.toString(2)
        }

        fun isUsableDelta(
            delta: DeltaPatchInfo,
            fromVersionCode: Int,
            manifest: UpdateManifest
        ): Boolean {
            val expectedTargetSha = delta.targetApkSha256.ifBlank { manifest.fullApkSha256 }
            return delta.fromVersionCode > 0 &&
                delta.fromVersionCode == fromVersionCode &&
                delta.patchSizeBytes > 0L &&
                CallifyUpdateCrypto.isValidSha256(delta.patchSha256) &&
                CallifyUpdateCrypto.isValidSha256(expectedTargetSha) &&
                isValidHttpsReleaseUrl(delta.patchUrl)
        }

        private fun defaultDownloadFileResumable(
            urlStr: String,
            outFile: File,
            expectedTotalBytes: Long,
            isPauseRequested: () -> Boolean,
            isCancelRequested: () -> Boolean,
            onProgress: (downloaded: Long, total: Long, speedBytesPerSec: Long) -> Unit
        ): DownloadOutcome {
            if (!isValidHttpsReleaseUrl(urlStr)) {
                logE("Refusing download from non-HTTPS or placeholder URL: $urlStr")
                return DownloadOutcome.FAILED
            }
            val tempFile = File("${outFile.absolutePath}.tmp")
            return try {
                outFile.parentFile?.mkdirs()
                val existingBytes = if (tempFile.exists() && tempFile.length() > 0L) tempFile.length() else 0L

                val conn = URL(urlStr).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                if (existingBytes > 0L) {
                    conn.setRequestProperty("Range", "bytes=$existingBytes-")
                }
                conn.connect()

                val responseCode = conn.responseCode
                val isPartial = responseCode == HttpURLConnection.HTTP_PARTIAL
                if (responseCode != HttpURLConnection.HTTP_OK && !isPartial) {
                    if (responseCode == 416 && existingBytes > 0L) {
                        tempFile.delete()
                    }
                    logE("Download failed with HTTP response: $responseCode")
                    return DownloadOutcome.FAILED
                }

                // Server ignored Range header (returned 200 OK): cleanly restart from byte 0
                val append = isPartial && existingBytes > 0L
                val startOffset = if (append) existingBytes else 0L
                if (!append && tempFile.exists()) {
                    tempFile.delete()
                }

                val contentLength = conn.contentLengthLong
                val totalLength = when {
                    isPartial && contentLength > 0L -> startOffset + contentLength
                    contentLength > 0L -> contentLength
                    else -> expectedTotalBytes
                }

                var downloaded = startOffset
                var windowStartNs = System.nanoTime()
                var windowBytes = 0L
                var currentSpeed = 0L

                BufferedInputStream(conn.inputStream).use { input ->
                    BufferedOutputStream(FileOutputStream(tempFile, append)).use { output ->
                        val buffer = ByteArray(32768)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            if (isCancelRequested()) {
                                output.flush()
                                tempFile.delete()
                                return DownloadOutcome.CANCELLED
                            }
                            if (isPauseRequested()) {
                                output.flush()
                                return DownloadOutcome.PAUSED
                            }
                            output.write(buffer, 0, read)
                            downloaded += read
                            windowBytes += read

                            val nowNs = System.nanoTime()
                            val elapsedNs = nowNs - windowStartNs
                            if (elapsedNs >= 350_000_000L) {
                                currentSpeed = ((windowBytes * 1_000_000_000L) / elapsedNs).coerceAtLeast(0L)
                                windowStartNs = nowNs
                                windowBytes = 0L
                            }
                            onProgress(downloaded, totalLength, currentSpeed)
                        }
                        output.flush()
                    }
                }

                if (tempFile.exists() && tempFile.length() > 0L) {
                    if (outFile.exists()) outFile.delete()
                    if (tempFile.renameTo(outFile)) DownloadOutcome.SUCCESS else DownloadOutcome.FAILED
                } else {
                    tempFile.delete()
                    DownloadOutcome.FAILED
                }
            } catch (e: Exception) {
                logE("Download error for $urlStr", e)
                if (isCancelRequested()) {
                    tempFile.delete()
                    DownloadOutcome.CANCELLED
                } else if (isPauseRequested()) {
                    DownloadOutcome.PAUSED
                } else {
                    DownloadOutcome.FAILED
                }
            }
        }
    }
}
