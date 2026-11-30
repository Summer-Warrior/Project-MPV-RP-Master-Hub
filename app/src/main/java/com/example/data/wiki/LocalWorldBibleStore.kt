package com.example.data.wiki

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.network.NexusNetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

data class WikiImportOutcome(
    val snapshot: ReadOnlyWorldBibleSnapshot,
    val cachedMediaCount: Int,
    val summaryMessage: String
)

/**
 * Local-files-first storage, SAF DocumentsContract folder importer, explicit on-demand
 * HTTPS fetcher, and BitmapFactory downsampler for the Read-Only Player Wiki Viewer.
 *
 * Cache files:
 * - JSON snapshot: context.filesDir/master_hub_wiki_cache.json
 * - Media plates:  context.filesDir/master_hub_wiki_media/
 *
 * STRICT RULE: Never triggers automatic background network requests on startup or resume.
 */
class LocalWorldBibleStore(
    private val context: Context,
    private val networkClient: NexusNetworkClient
) {
    private val cacheFile: File
        get() = File(context.filesDir, CACHE_FILENAME)

    private val mediaDir: File
        get() = File(context.filesDir, MEDIA_DIR_NAME).apply { if (!exists()) mkdirs() }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Local-files-first boot loader:
     * 1. Reads context.filesDir/master_hub_wiki_cache.json if present & valid.
     * 2. Otherwise reads bundled assets/registry/wikis.json locally (zero network).
     */
    suspend fun loadLocalSnapshot(): Result<ReadOnlyWorldBibleSnapshot> = withContext(Dispatchers.IO) {
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            try {
                val rawCache = cacheFile.readText(Charsets.UTF_8)
                when (val parsed = WorldBibleWikiParser.deserializeSnapshotFromJson(rawCache)) {
                    is WorldBibleParseResult.Success -> return@withContext Result.success(parsed.snapshot)
                    is WorldBibleParseResult.Failure -> {
                        Log.w(TAG, "Cached world bible invalid, falling back to bundled local canon: ${parsed.reason}")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to read local wiki cache: ${e.message}", e)
            }
        }
        loadBundledFallbackSnapshot()
    }

    suspend fun loadBundledFallbackSnapshot(): Result<ReadOnlyWorldBibleSnapshot> = withContext(Dispatchers.IO) {
        try {
            val raw = context.assets.open("registry/wikis.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            when (val parsed = WorldBibleWikiParser.parseWorldBibleJson(
                rawJson = raw,
                sourceLabel = "Bundled Local Canon",
                syncedAtMillis = 0L
            )) {
                is WorldBibleParseResult.Success -> Result.success(parsed.snapshot)
                is WorldBibleParseResult.Failure -> Result.failure(IllegalStateException(parsed.reason))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read bundled local wikis.json: ${e.message}", e)
            Result.failure(IllegalStateException("Unable to load bundled canon: ${e.message ?: "I/O error"}"))
        }
    }

    fun countCachedMediaFiles(): Int {
        val dir = File(context.filesDir, MEDIA_DIR_NAME)
        if (!dir.exists() || !dir.isDirectory) return 0
        return dir.listFiles()?.count { it.isFile && it.length() > 0L } ?: 0
    }

    /**
     * Imports a single `world_bible.json` or `.md` file selected by the user via SAF OpenDocument.
     */
    suspend fun importSingleDocumentUri(uri: Uri): Result<WikiImportOutcome> = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: "world_bible.json"
        val rawText = readUtf8WithLimit(uri, MAX_TEXT_BYTES)
            .getOrElse { return@withContext Result.failure(it) }

        val now = System.currentTimeMillis()
        val parsed = WorldBibleWikiParser.parseAuto(
            rawText = rawText,
            fileName = displayName,
            sourceLabel = "Local File · $displayName",
            syncedAtMillis = now
        )
        when (parsed) {
            is WorldBibleParseResult.Failure -> Result.failure(IllegalArgumentException(parsed.reason))
            is WorldBibleParseResult.Success -> {
                val saveRes = writeSnapshotCache(parsed.snapshot)
                if (saveRes.isFailure) return@withContext Result.failure(saveRes.exceptionOrNull()!!)
                val mediaCount = countCachedMediaFiles()
                Result.success(
                    WikiImportOutcome(
                        snapshot = parsed.snapshot,
                        cachedMediaCount = mediaCount,
                        summaryMessage = "Imported ${parsed.snapshot.entries.size} canon entries from $displayName."
                    )
                )
            }
        }
    }

    /**
     * Imports an entire #4 LoreWeaver export directory via built-in Android SAF DocumentsContract:
     * - Locates `world_bible.json` (preferred) or `.md` fallback inside the picked tree.
     * - Copies local textbook media plates (.png/.jpg/.jpeg/.webp) into filesDir/master_hub_wiki_media/.
     */
    suspend fun importSafFolderTree(treeUri: Uri): Result<WikiImportOutcome> = withContext(Dispatchers.IO) {
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val discovered = mutableListOf<SafDiscoveredDoc>()
            traverseSafTree(
                treeUri = treeUri,
                parentDocId = rootDocId,
                relativePrefix = "",
                depth = 0,
                sink = discovered
            )

            if (discovered.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Selected folder is empty or unreadable.")
                )
            }

            // Pick canonical world_bible.json first, then any .json, then world_bible.md / any .md
            val targetDoc = discovered.firstOrNull { it.name.equals("world_bible.json", ignoreCase = true) }
                ?: discovered.firstOrNull { it.name.endsWith(".json", ignoreCase = true) && !it.name.startsWith(".") }
                ?: discovered.firstOrNull { it.name.equals("world_bible.md", ignoreCase = true) }
                ?: discovered.firstOrNull { it.name.endsWith(".md", ignoreCase = true) }
                ?: return@withContext Result.failure(
                    IllegalStateException("No world_bible.json or Markdown (.md) file found in the selected folder.")
                )

            val rawText = readUtf8WithLimit(targetDoc.uri, MAX_TEXT_BYTES)
                .getOrElse { return@withContext Result.failure(it) }

            val now = System.currentTimeMillis()
            val folderLabel = rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "SAF Folder" }
            val parsed = WorldBibleWikiParser.parseAuto(
                rawText = rawText,
                fileName = targetDoc.name,
                sourceLabel = "Local Folder · $folderLabel",
                syncedAtMillis = now
            )

            val snapshot = when (parsed) {
                is WorldBibleParseResult.Success -> parsed.snapshot
                is WorldBibleParseResult.Failure -> return@withContext Result.failure(IllegalArgumentException(parsed.reason))
            }

            // Cache local image plates safely into context.filesDir/master_hub_wiki_media/
            val imageDocs = discovered.filter { isSupportedImageFilename(it.name) }
            clearMediaDirectory()
            var copiedImages = 0
            imageDocs.forEach { imgDoc ->
                if (copiedImages >= MAX_CACHED_MEDIA_PLATES) return@forEach
                val safeName = sanitizeMediaFilename(imgDoc.name)
                if (safeName.isNotBlank()) {
                    val destFile = resolveSafeMediaDestFile(safeName)
                    if (destFile != null && copyUriToFileWithLimit(imgDoc.uri, destFile, MAX_IMAGE_BYTES)) {
                        copiedImages++
                    }
                }
            }

            val saveRes = writeSnapshotCache(snapshot)
            if (saveRes.isFailure) return@withContext Result.failure(saveRes.exceptionOrNull()!!)

            Result.success(
                WikiImportOutcome(
                    snapshot = snapshot,
                    cachedMediaCount = copiedImages,
                    summaryMessage = "Synced ${snapshot.entries.size} entries and $copiedImages local media plate(s) from $folderLabel."
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "SAF folder import failed: ${e.message}", e)
            Result.failure(IllegalStateException("Folder import failed: ${e.message ?: "Unable to read directory"}"))
        }
    }

    /**
     * Explicit, user-triggered manual HTTPS sync ONLY.
     * Downloads `world_bible.json` (or `.md` fallback) from a verified public HTTPS URL,
     * caches it locally, and optionally downloads referenced textbook media plates.
     */
    suspend fun syncFromRemoteHttpsUrl(
        rawUrl: String,
        downloadReferencedMedia: Boolean = true
    ): Result<WikiImportOutcome> = withContext(Dispatchers.IO) {
        val validatedUrl = networkClient.validateSafeExternalHttpsUrl(rawUrl)
            .getOrElse { return@withContext Result.failure(it) }

        val rawPayload = fetchTextFromHttps(validatedUrl, MAX_TEXT_BYTES)
            .getOrElse { return@withContext Result.failure(it) }

        val fileName = validatedUrl.substringAfterLast('/').substringBefore('?').ifBlank { "world_bible.json" }
        val hostLabel = validatedUrl.toHttpUrlOrNull()?.host ?: "Remote HTTPS"
        val now = System.currentTimeMillis()

        val parsed = WorldBibleWikiParser.parseAuto(
            rawText = rawPayload,
            fileName = fileName,
            sourceLabel = "Manual HTTPS · $hostLabel",
            syncedAtMillis = now
        )

        val snapshot = when (parsed) {
            is WorldBibleParseResult.Success -> parsed.snapshot
            is WorldBibleParseResult.Failure -> return@withContext Result.failure(IllegalArgumentException(parsed.reason))
        }

        var downloadedPlates = countCachedMediaFiles()
        if (downloadReferencedMedia) {
            val allPlates = snapshot.entries.flatMap { it.media }
            if (allPlates.isNotEmpty()) {
                val baseHttpUrl = validatedUrl.toHttpUrlOrNull()
                var newlySaved = 0
                allPlates.take(MAX_CACHED_MEDIA_PLATES).forEach { plate ->
                    val candidateUrl = when {
                        plate.sourceUrl.startsWith("https://", ignoreCase = true) -> plate.sourceUrl
                        plate.relativePath.isNotBlank() && baseHttpUrl != null -> {
                            baseHttpUrl.resolve(plate.relativePath)?.toString().orEmpty()
                        }
                        plate.filename.isNotBlank() && baseHttpUrl != null -> {
                            baseHttpUrl.resolve(plate.filename)?.toString().orEmpty()
                        }
                        else -> ""
                    }
                    if (candidateUrl.isBlank()) return@forEach
                    val safeMediaUrl = networkClient.validateSafeExternalHttpsUrl(candidateUrl).getOrNull()
                        ?: return@forEach
                    val safeFileName = sanitizeMediaFilename(
                        plate.filename.ifBlank { plate.relativePath.substringAfterLast('/') }
                    )
                    val destFile = resolveSafeMediaDestFile(safeFileName) ?: return@forEach
                    if (downloadBinaryToFileWithLimit(safeMediaUrl, destFile, MAX_IMAGE_BYTES)) {
                        newlySaved++
                    }
                }
                downloadedPlates = countCachedMediaFiles()
                Log.d(TAG, "Downloaded $newlySaved remote media plate(s); total cached=$downloadedPlates")
            }
        }

        val saveRes = writeSnapshotCache(snapshot)
        if (saveRes.isFailure) return@withContext Result.failure(saveRes.exceptionOrNull()!!)

        Result.success(
            WikiImportOutcome(
                snapshot = snapshot,
                cachedMediaCount = downloadedPlates,
                summaryMessage = "Manual sync complete: ${snapshot.entries.size} entries cached ($downloadedPlates media plate(s))."
            )
        )
    }

    suspend fun clearLocalWikiCache(): Result<ReadOnlyWorldBibleSnapshot> = withContext(Dispatchers.IO) {
        try {
            if (cacheFile.exists() && !cacheFile.delete()) {
                Log.w(TAG, "Could not delete ${cacheFile.name}")
            }
            clearMediaDirectory()
        } catch (e: Exception) {
            Log.w(TAG, "Error clearing local wiki cache: ${e.message}", e)
        }
        loadBundledFallbackSnapshot()
    }

    /**
     * Resolves a WikiMediaPlate to its cached local image file inside filesDir/master_hub_wiki_media/.
     */
    fun resolveLocalMediaFile(plate: WikiMediaPlate): File? {
        val candidates = listOfNotNull(
            plate.filename.takeIf { it.isNotBlank() },
            plate.relativePath.substringAfterLast('/').takeIf { it.isNotBlank() }
        ).map { sanitizeMediaFilename(it) }.filter { it.isNotBlank() }.distinct()

        for (name in candidates) {
            val file = resolveSafeMediaDestFile(name) ?: continue
            if (file.exists() && file.isFile && file.length() > 0L) {
                return file
            }
        }
        return null
    }

    /**
     * OOM-safe two-pass BitmapFactory downsampling for local cached textbook media plates.
     */
    suspend fun decodeDownsampledBitmap(
        plate: WikiMediaPlate,
        maxDimensionPx: Int = 1024
    ): Bitmap? = withContext(Dispatchers.IO) {
        val file = resolveLocalMediaFile(plate) ?: return@withContext null
        decodeDownsampledBitmapFile(file, maxDimensionPx)
    }

    fun decodeDownsampledBitmapFile(file: File, maxDimensionPx: Int = 1024): Bitmap? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        return try {
            val boundsOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
            val srcWidth = boundsOpts.outWidth
            val srcHeight = boundsOpts.outHeight
            if (srcWidth <= 0 || srcHeight <= 0) return null

            var sampleSize = 1
            val target = maxDimensionPx.coerceIn(128, 2048)
            while ((srcWidth / sampleSize) > target || (srcHeight / sampleSize) > target) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM decoding local media plate ${file.name}", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding local media plate ${file.name}: ${e.message}", e)
            null
        }
    }

    // =========================================================================
    // INTERNAL SAF / FILE / NETWORK HELPERS
    // =========================================================================

    private data class SafDiscoveredDoc(
        val name: String,
        val relativePath: String,
        val mimeType: String,
        val uri: Uri
    )

    private fun traverseSafTree(
        treeUri: Uri,
        parentDocId: String,
        relativePrefix: String,
        depth: Int,
        sink: MutableList<SafDiscoveredDoc>
    ) {
        if (depth > MAX_SAF_DEPTH || sink.size >= MAX_SAF_FILES) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        var cursor: Cursor? = null
        try {
            cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
            if (cursor == null) return
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

            while (cursor.moveToNext() && sink.size < MAX_SAF_FILES) {
                val docId = if (idCol >= 0) cursor.getString(idCol).orEmpty() else continue
                val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else continue
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                if (docId.isBlank() || name.isBlank()) continue

                val rel = if (relativePrefix.isBlank()) name else "$relativePrefix/$name"
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    traverseSafTree(treeUri, docId, rel, depth + 1, sink)
                } else {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    sink.add(SafDiscoveredDoc(name = name, relativePath = rel, mimeType = mime, uri = docUri))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "SAF directory traversal interrupted at $relativePrefix: ${e.message}", e)
        } finally {
            cursor?.close()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query document display name: ${e.message}", e)
            null
        }
    }

    private fun readUtf8WithLimit(uri: Uri, maxBytes: Int): Result<String> {
        return try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(IllegalStateException("Could not open selected document."))
            stream.use { input ->
                val bytes = readBytesCapped(input, maxBytes)
                    ?: return Result.failure(IllegalStateException("File exceeds ${maxBytes / (1024 * 1024)}MB safety limit."))
                Result.success(bytes.toString(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Failed reading document: ${e.message ?: "I/O error"}"))
        }
    }

    private fun copyUriToFileWithLimit(uri: Uri, destFile: File, maxBytes: Int): Boolean {
        return try {
            val stream = context.contentResolver.openInputStream(uri) ?: return false
            stream.use { input ->
                val bytes = readBytesCapped(input, maxBytes) ?: return false
                FileOutputStream(destFile).use { out -> out.write(bytes) }
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Skipped media plate ${destFile.name}: ${e.message}", e)
            false
        }
    }

    private fun fetchTextFromHttps(validatedUrl: String, maxBytes: Int): Result<String> {
        return try {
            val request = Request.Builder()
                .url(validatedUrl)
                .header("Accept", "application/json, text/markdown, text/plain")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return Result.failure(
                        IllegalStateException("HTTP ${response.code}: Unable to download world_bible from URL.")
                    )
                }
                val stream = response.body?.byteStream()
                    ?: return Result.failure(IllegalStateException("Remote server returned an empty response."))
                val bytes = stream.use { readBytesCapped(it, maxBytes) }
                    ?: return Result.failure(IllegalStateException("Remote canon file exceeds ${maxBytes / (1024 * 1024)}MB safety limit."))
                Result.success(bytes.toString(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Manual HTTPS sync failed: ${e.message ?: "Network error"}"))
        }
    }

    private fun downloadBinaryToFileWithLimit(validatedUrl: String, destFile: File, maxBytes: Int): Boolean {
        return try {
            val request = Request.Builder().url(validatedUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val stream = response.body?.byteStream() ?: return false
                val bytes = stream.use { readBytesCapped(it, maxBytes) } ?: return false
                FileOutputStream(destFile).use { out -> out.write(bytes) }
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed downloading remote media plate ${destFile.name}: ${e.message}", e)
            false
        }
    }

    private fun readBytesCapped(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun writeSnapshotCache(snapshot: ReadOnlyWorldBibleSnapshot): Result<Unit> {
        return try {
            val serialized = WorldBibleWikiParser.serializeSnapshotToJson(snapshot)
            val tmp = File(context.filesDir, "$CACHE_FILENAME.tmp")
            tmp.writeText(serialized, Charsets.UTF_8)
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeText(serialized, Charsets.UTF_8)
                tmp.delete()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing $CACHE_FILENAME: ${e.message}", e)
            Result.failure(IllegalStateException("Unable to save local wiki cache: ${e.message ?: "Disk error"}"))
        }
    }

    private fun clearMediaDirectory() {
        val dir = mediaDir
        dir.listFiles()?.forEach { child ->
            if (child.isFile && !child.delete()) {
                Log.w(TAG, "Failed deleting cached media plate ${child.name}")
            }
        }
    }

    private fun resolveSafeMediaDestFile(sanitizedName: String): File? {
        if (sanitizedName.isBlank()) return null
        val dir = mediaDir
        val target = File(dir, sanitizedName)
        return try {
            val canonicalDir = dir.canonicalPath
            val canonicalTarget = target.canonicalPath
            if (canonicalTarget.startsWith(canonicalDir + File.separator)) target else null
        } catch (e: Exception) {
            Log.w(TAG, "Blocked invalid media cache path $sanitizedName: ${e.message}", e)
            null
        }
    }

    companion object {
        private const val TAG = "LocalWorldBibleStore"
        const val CACHE_FILENAME = "master_hub_wiki_cache.json"
        const val MEDIA_DIR_NAME = "master_hub_wiki_media"
        private const val MAX_TEXT_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024 // 5 MB per plate
        private const val MAX_CACHED_MEDIA_PLATES = 120
        private const val MAX_SAF_DEPTH = 3
        private const val MAX_SAF_FILES = 300

        private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

        fun isSupportedImageFilename(name: String): Boolean {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXTENSIONS
        }

        fun sanitizeMediaFilename(raw: String): String {
            val leaf = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = leaf.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (cleaned.isBlank() || cleaned == "." || cleaned == ".." || cleaned.startsWith("..")) {
                return ""
            }
            return cleaned.take(128)
        }
    }
}
