package com.kutija.nordclean.data

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.kutija.nordclean.domain.*
import kotlinx.coroutines.*
import java.io.IOException

class AndroidFiles(private val context: Context): FileRepository {
    private val resolver = context.contentResolver
    private val projection = arrayOf("_id", "_display_name", "_size", "date_modified", "generation_modified")
    private suspend fun media(collection: Uri, image: Boolean): List<StoredFile> {
        val result = mutableListOf<StoredFile>()
        resolver.query(collection, if(image) projection + arrayOf("relative_path","is_favorite") else projection, "_size > 0 AND is_pending = 0 AND is_trashed = 0", null, "date_modified DESC")?.use { cursor ->
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                result += StoredFile(ContentUris.withAppendedId(collection, cursor.getLong(0)), cursor.getString(1) ?: "Media", cursor.getLong(2), cursor.getLong(3)*1000, cursor.getLong(4), image, screenshot = image && isScreenshot(cursor.getString(1).orEmpty(),cursor.getString(5).orEmpty()), favorite = image && cursor.getInt(6)!=0)
            }
        }
        return result
    }
    override suspend fun scan(documents: List<Uri>, trees: List<Uri>, threshold: Long, days: Int, progress: (Int) -> Unit): Scan = withContext(Dispatchers.IO) {
        val all = mutableListOf<StoredFile>()
        val folders = mutableListOf<String>()
        var failed = 0
        suspend fun attempt(block: suspend () -> Unit) {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed++ }
        }
        for (volume in MediaStore.getExternalVolumeNames(context)) {
            attempt { all += media(MediaStore.Images.Media.getContentUri(volume), true) }
            attempt { all += media(MediaStore.Video.Media.getContentUri(volume), false) }
            attempt { all += media(MediaStore.Audio.Media.getContentUri(volume), false) }
        }
        fun item(doc: DocumentFile): StoredFile = StoredFile(doc.uri, doc.name ?: "Document", doc.length(), doc.lastModified(), image = doc.type?.startsWith("image/") == true, document = true)
        for (uri in documents) attempt { DocumentFile.fromSingleUri(context, uri)?.let { if (it.isFile) all += item(it) } }
        for (uri in trees) attempt {
            val root = DocumentFile.fromTreeUri(context, uri) ?: return@attempt
            val queue = ArrayDeque<Pair<DocumentFile,Int>>()
            queue.add(root to 0)
            val visited = hashSetOf<Uri>()
            while (queue.isNotEmpty()) {
                ensureActive()
                val (node, depth) = queue.removeFirst()
                if (!visited.add(node.uri) || depth > 64) continue
                if (!node.isDirectory) { if (node.isFile) all += item(node); continue }
                if (depth > 0 && (node.name?.startsWith(".") == true || node.name == "Android")) continue
                // Query the provider directly: null/failed queries must not be interpreted as empty.
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(node.uri, DocumentsContract.getDocumentId(node.uri))
                val childIds = mutableListOf<String>()
                val c = resolver.query(childrenUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                    ?: throw IOException("Directory unavailable")
                c.use { while (it.moveToNext()) { ensureActive(); childIds += it.getString(0) } }
                if (childIds.isEmpty() && depth > 0) folders += node.name ?: node.uri.toString()
                // DocumentFile's tree objects preserve the tree grant for descendants.
                if (childIds.isNotEmpty()) node.listFiles().forEach { queue.add(it to depth + 1) }
            }
        }
        val files = all.distinctBy { it.uri }
        val groups = mutableListOf<DuplicateGroup>()
        // Do not mix document aliases with MediaStore items: both could point to the same file.
        val mediaFiles = files.filterNot { it.document }
        val exact = mutableMapOf<String, MutableList<StoredFile>>()
        var processed = 0
        for (f in mediaFiles.groupBy { it.size }.values.filter { it.size > 1 }.flatten()) {
            ensureActive()
            attempt {
                val key = "${f.size}:${Hashing.sha256(resolver, f.uri)}"
                exact.getOrPut(key) { mutableListOf() }.add(f)
            }
            progress(++processed)
        }
        groups += exact.values.filter { it.size > 1 }.map { DuplicateGroup(true, it.sortedWith(compareBy<StoredFile> { it.modified }.thenBy { it.uri.toString() })) }
        val redundant = groups.flatMap { it.files.drop(1) }.map { it.uri }.toSet()
        val hashes = mutableListOf<Pair<StoredFile,Long>>()
        for (f in mediaFiles.filter { it.image && it.uri !in redundant }) {
            ensureActive()
            attempt { hashes += f to Hashing.dHash(resolver,f.uri) }
            progress(++processed)
        }
        val similar = withContext(Dispatchers.Default) {
            val buckets = hashMapOf<Int,MutableList<Int>>()
            hashes.forEachIndexed { i, p -> for (band in 0..7) buckets.getOrPut(Hashing.bandKey(p.second,band)) { mutableListOf() }.add(i) }
            val used = hashSetOf<Int>()
            val result = mutableListOf<DuplicateGroup>()
            for (i in hashes.indices) {
                ensureActive()
                if (i in used) continue
                val candidates = (0..7).flatMap { buckets[Hashing.bandKey(hashes[i].second,it)].orEmpty() }.distinct()
                val matches = mutableListOf(i)
                for (j in candidates) {
                    ensureActive()
                    if (j != i && j !in used && Hashing.distance(hashes[i].second,hashes[j].second) <= 6) matches += j
                }
                if (matches.size > 1) { used.addAll(matches); result += DuplicateGroup(false,matches.map { hashes[it].first }) }
            }
            result
        }
        groups += similar
        val cutoff = System.currentTimeMillis() - days.toLong()*86_400_000L
        Scan(groups, files.filter { it.size >= threshold }.sortedByDescending { it.size },
            files.filter { it.modified in 1 until cutoff && (it.document || it.name.endsWith(".apk",true)) }.sortedBy { it.modified },
            folders.sorted(), files.size, failed, files.filter { it.screenshot && !it.favorite }.sortedByDescending { it.modified })
    }
    private fun unchanged(file: StoredFile): Boolean = resolver.query(file.uri, projection, null, null, null)?.use {
        it.moveToFirst() && it.getLong(2) == file.size && it.getLong(3)*1000 == file.modified && it.getLong(4) == file.generation
    } ?: false
    suspend fun deleteRequest(file: StoredFile, groups: List<DuplicateGroup>): PendingIntent = withContext(Dispatchers.IO) {
        require(!file.document && file.uri.authority == MediaStore.AUTHORITY && unchanged(file))
        for (group in groups.filter { it.exact && file in it.files }) {
            val original = Hashing.sha256(resolver,file.uri)
            require(group.files.any { it.uri != file.uri && unchanged(it) && Hashing.sha256(resolver,it.uri) == original })
        }
        MediaStore.createDeleteRequest(resolver, listOf(file.uri))
    }
    suspend fun screenshotDeleteRequest(files: List<StoredFile>,groups: List<DuplicateGroup>,protectedUris: Set<String>): PendingIntent = withContext(Dispatchers.IO) {
        require(files.isNotEmpty() && files.size<=500)
        for(file in files) {
            require(file.screenshot && !file.favorite && !file.document && file.uri.authority==MediaStore.AUTHORITY && file.uri.toString() !in protectedUris && unchanged(file))
            require(groups.none { it.exact && file in it.files })
            val favorite=resolver.query(file.uri,arrayOf("is_favorite"),null,null,null)?.use { it.moveToFirst() && it.getInt(0)==0 } ?: false
            require(favorite)
        }
        MediaStore.createDeleteRequest(resolver,files.map { it.uri })
    }
    suspend fun deleteDocument(file: StoredFile): Boolean = withContext(Dispatchers.IO) {
        require(file.document)
        val doc = DocumentFile.fromSingleUri(context,file.uri) ?: return@withContext false
        doc.isFile && doc.canWrite() && doc.length() == file.size && doc.lastModified() == file.modified && doc.delete()
    }
}
