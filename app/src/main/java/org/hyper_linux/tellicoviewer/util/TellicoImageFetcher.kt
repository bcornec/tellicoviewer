package org.hyper_linux.tellicoviewer.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import dagger.hilt.android.qualifiers.ApplicationContext
import okio.Buffer
import okio.buffer
import okio.source
import org.hyper_linux.tellicoviewer.data.db.ImageDao
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetcher Coil gérant les sources d'images Tellico.
 *
 * IMPORTANT: Coil automatically converts Strings to android.net.Uri
 * when the model looks like a URI. Use Fetcher.Factory<Uri>
 * (not Factory<String>) to intercept our custom URIs.
 *
 * Supported schemes:
 *   tellico://collectionId/imageId
 *       → image embedded in Room
 *   tellicoext://collectionId/imageId?base=<folder>
 *       → image in an external "_files" folder. <folder> is either:
 *         - a content:// tree URI chosen with the system folder picker
 *           (persistable read permission, no storage permission needed), or
 *         - a legacy absolute path (only works if the file is readable).
 *       Falls back to the Room copy when the external file is unavailable.
 */
class TellicoImageFetcher private constructor(
    private val uri: Uri,
    private val options: Options,
    private val imageDao: ImageDao
) : Fetcher {

    override suspend fun fetch(): FetchResult? = when (uri.scheme) {
        SCHEME_ROOM     -> fetchFromRoom()
        SCHEME_EXTERNAL -> fetchExternal() ?: fetchFromRoom()
        else            -> null
    }

    // -----------------------------------------------------------------------
    // Images embedded in Room.
    // tellico://collectionId/imageId (also used as fallback for tellicoext://)
    // -----------------------------------------------------------------------
    private suspend fun fetchFromRoom(): FetchResult? {
        val collectionId = uri.host?.toLongOrNull() ?: return null
        val imageId      = uri.path?.removePrefix("/") ?: return null
        if (imageId.isBlank()) return null

        val imageEntity = imageDao.getImage(collectionId, imageId) ?: run {
            Log.w(TAG, "Image non trouvée en base : $imageId")
            return null
        }
        val buffer = Buffer().write(imageEntity.data)
        return SourceResult(
            source     = ImageSource(buffer, options.context),
            mimeType   = imageEntity.mimeType,
            dataSource = DataSource.DISK
        )
    }

    // -----------------------------------------------------------------------
    // Images in an external "_files" folder.
    // -----------------------------------------------------------------------
    private fun fetchExternal(): FetchResult? {
        val base    = uri.getQueryParameter("base") ?: return null
        val imageId = uri.path?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return null

        val stream: InputStream? = try {
            if (base.startsWith("content://")) {
                openFromTree(Uri.parse(base), imageId)
            } else {
                // Legacy absolute path (before 1.1.30). Without any storage
                // permission this only works for files the app may read directly.
                File(base, imageId).takeIf { it.canRead() }?.inputStream()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Lecture impossible de $imageId dans $base : ${e.message}")
            null
        }
        stream ?: return null

        return SourceResult(
            source     = ImageSource(stream.source().buffer(), options.context),
            mimeType   = mimeTypeForFile(imageId),
            dataSource = DataSource.DISK
        )
    }

    /**
     * Opens [name] inside the folder [tree] granted through OpenDocumentTree.
     *
     * 1. Fast path: most providers (local storage, SD card) use path-like
     *    document IDs, so "<treeDocId>/<name>" is the child's ID.
     * 2. Otherwise, list the folder once and cache name → document ID.
     */
    private fun openFromTree(tree: Uri, name: String): InputStream? {
        val resolver  = options.context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(tree)

        val direct = DocumentsContract.buildDocumentUriUsingTree(tree, "$treeDocId/$name")
        try {
            resolver.openInputStream(direct)?.let { return it }
        } catch (_: Exception) {
            // Not a path-based provider, or file missing: try the listing below.
        }

        val index = childIndex.getOrPut(tree.toString()) { listChildren(tree, treeDocId) }
        val docId = index[name] ?: return null
        return resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, docId))
    }

    private fun listChildren(tree: Uri, treeDocId: String): Map<String, String> {
        val result = HashMap<String, String>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
        options.context.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id   = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                result[name] = id
            }
        }
        Log.d(TAG, "Indexé ${result.size} fichiers dans $tree")
        return result
    }

    private fun mimeTypeForFile(name: String): String = when {
        name.endsWith(".jpg",  true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".png",  true)  -> "image/png"
        name.endsWith(".webp", true)  -> "image/webp"
        name.endsWith(".gif",  true)  -> "image/gif"
        else -> "image/*"
    }

    // Factory<Uri> — Coil converts String URIs to Uri before looking up a fetcher.
    class Factory @Inject constructor(
        private val imageDao: ImageDao
    ) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val scheme = data.scheme ?: return null
            if (scheme != SCHEME_ROOM && scheme != SCHEME_EXTERNAL) return null
            return TellicoImageFetcher(data, options, imageDao)
        }
    }

    companion object {
        private const val TAG = "TellicoFetcher"
        const val SCHEME_ROOM     = "tellico"
        const val SCHEME_EXTERNAL = "tellicoext"

        /** Folder listing cache for providers without path-based IDs. */
        private val childIndex = ConcurrentHashMap<String, Map<String, String>>()

        /** Builds the Coil model for an image, external folder first, Room as fallback. */
        fun model(collectionId: Long, imageId: String, imageBasePath: String?): Uri {
            val builder = Uri.Builder()
                .scheme(if (imageBasePath.isNullOrBlank()) SCHEME_ROOM else SCHEME_EXTERNAL)
                .authority(collectionId.toString())
                .appendPath(imageId)
            if (!imageBasePath.isNullOrBlank()) builder.appendQueryParameter("base", imageBasePath)
            return builder.build()
        }
    }
}

@Singleton
class TellicoImageLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fetcherFactory: TellicoImageFetcher.Factory
) {
    val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(context)
            .components { add(fetcherFactory) }
            .crossfade(true)
            .build()
    }
}
