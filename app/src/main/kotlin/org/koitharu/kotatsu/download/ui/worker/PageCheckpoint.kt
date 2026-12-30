package org.koitharu.kotatsu.download.ui.worker

import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream

/**
 * A worker UUID changes when retrying or reprioritizing. Keep the payload by title,
 * chapter, position and source page ID instead. Callers hold the title's MangaLock.
 * The checksum is part of the filename so a page and its receipt commit together.
 */
internal class PageCheckpoint(
    root: File, mangaId: Long, chapterId: Long, private val pageIds: LongArray,
) {
    private val dir = File(root, "download-pages/$mangaId/$chapterId")
    private val saved = arrayOfNulls<File>(pageIds.size)

    private fun prefix(index: Int) = "${index}_${pageIds[index]}_"

    fun partial(index: Int) = PartialPage(dir, prefix(index))

    fun restore(): List<Int> {
        saved.fill(null)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot save partial download")
        for (file in dir.listFiles().orEmpty()) {
            val index = file.name.substringBefore('_').toIntOrNull()
            val crc = file.name.substringAfterLast('_').toLongOrNull()
            // Never count a partial page. Check its receipt before a range request.
            if (index != null && index in pageIds.indices && file.name.startsWith(prefix(index)) &&
                file.name.removePrefix(prefix(index)) in PARTIAL_SUFFIXES &&
                System.currentTimeMillis() - file.lastModified() in 0L..PARTIAL_LIFETIME_MS
            ) continue
            if (index != null && index in pageIds.indices && file.name.startsWith(prefix(index)) &&
                crc != null && file.length() > 0L && checksum(file) == crc
            ) {
                saved[index] = file
            } else {
                // Includes truncated writes, stale IDs and corrupt checkpoints.
                file.delete()
            }
        }
        return saved.indices.filter { saved[it] == null }
    }

    fun store(index: Int, source: File, valid: (File) -> Boolean) {
        val partial = File(dir, "pending_$index")
        try {
            val crc = CRC32()
            CheckedOutputStream(partial.outputStream(), crc).use { output ->
                source.inputStream().use { it.copyTo(output, 64 * 1024) }
            }
            // Extensionless input prevents a server's Content-Type from masking an HTML error.
            if (partial.length() == 0L || !valid(partial)) throw IOException("Invalid image for page ${index + 1}")
            val target = File(dir, prefix(index) + crc.value)
            if (!partial.renameTo(target)) throw IOException("Cannot commit page ${index + 1}")
            saved[index] = target
        } finally {
            partial.delete()
        }
    }

    fun page(index: Int) = saved[index] ?: throw IOException("Missing page ${index + 1}")
    fun crc(index: Int) = page(index).name.substringAfterLast('_').toLong()

    // Only after the CBZ and its index have been committed.
    fun discard() {
        dir.listFiles()?.forEach { it.delete() }
        dir.delete()
        dir.parentFile?.delete()
    }

    private fun checksum(file: File): Long {
        val crc = CRC32()
        val buffer = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                crc.update(buffer, 0, count)
            }
        }
        return crc.value
    }

    companion object {
        // Called only while new downloads are excluded and no worker is using checkpoints.
        // Age applies to a whole orphan chapter, including pages already verified by CRC.
        fun pruneOrphans(root: File, retained: Set<Long>, now: Long = System.currentTimeMillis()) {
            val pages = File(root.canonicalFile, "download-pages")
            if (pages.canonicalFile != pages) return
            for (title in pages.listFiles().orEmpty()) {
                val id = title.name.toLongOrNull() ?: continue
                if (id in retained || !title.isDirectory || title.canonicalFile != title.absoluteFile) continue
                for (chapter in title.listFiles().orEmpty()) {
                    if (chapter.name.toLongOrNull() == null || !chapter.isDirectory ||
                        chapter.canonicalFile != chapter.absoluteFile) continue
                    val files = chapter.listFiles() ?: continue
                    if (now - chapter.lastModified() <= PARTIAL_LIFETIME_MS ||
                        files.any { !it.isFile || now - it.lastModified() <= PARTIAL_LIFETIME_MS }) continue
                    files.forEach { it.delete() }
                    chapter.delete()
                }
                title.delete() // Only succeeds if no chapters remain.
            }
        }

        private val PARTIAL_SUFFIXES = setOf("part", "range")
        private const val PARTIAL_LIFETIME_MS = 48L * 60 * 60 * 1000
    }
}
