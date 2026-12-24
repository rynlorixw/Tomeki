package org.koitharu.kotatsu.local.data.output

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.CRC32

/** Verify new pages and copies retained from the original archive before replacing it. */
internal class PageManifest {
	private val expected = HashSet<String>()
	private val checksums = HashMap<String, Long>()
    private val retained = HashMap<String, Long>()

    fun expectCopy(entry: ZipEntry) {
        check(entry.crc >= 0 && retained.put(entry.name, entry.crc) == null) { "Invalid or duplicate archive entry" }
    }

	fun record(branch: Int, chapter: Int, page: Int, crc: Long) {
		val name = pageName(branch, chapter, page)
		check(name in expected)
		checksums[name] = crc
	}

	fun expect(branch: Int, chapter: Int, count: Int) {
		if (count <= 0) throw IOException("No pages returned for chapter $chapter")
		repeat(count) { index ->
			check(expected.add(pageName(branch, chapter, index))) { "Duplicate chapter page" }
		}
	}

	fun verifyAndCommit(temp: File, destination: File) {
		val missing = expected.toMutableSet()
        val copies = retained.toMutableMap()
		val buffer = ByteArray(64 * 1024)
		ZipFile(temp).use { archive ->
			for (entry in archive.entries()) {
				if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
				if (entry.isDirectory) continue
				val name = entry.name.substringBeforeLast('.')
				if (name in expected && (entry.size <= 0 || !missing.remove(name))) {
					throw IOException("Empty or duplicate page in download")
				}
				val crc = CRC32()
				var bytes = 0L
				archive.getInputStream(entry).use { stream ->
					while (true) {
						val count = stream.read(buffer)
						if (count < 0) break
						crc.update(buffer, 0, count)
						bytes += count
					}
				}
                val original = copies.remove(entry.name)
                if (bytes != entry.size || crc.value != entry.crc || crc.value != (checksums[name] ?: entry.crc) ||
                    (original != null && crc.value != original)) {
					throw IOException("Download verification failed for ${entry.name}")
				}
			}
		}
		if (missing.isNotEmpty()) throw IOException("Incomplete download. Missing ${missing.size} of ${expected.size} pages.")
        if (copies.isNotEmpty()) throw IOException("Missing retained archive entries")
        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
        // Android rename(2) replaces a sibling atomically. Never delete the destination first.
        if (!temp.renameTo(destination)) throw IOException("Could not save the verified download")
		expected.clear()
		checksums.clear()
        retained.clear()
	}

	companion object {
		fun pageName(branch: Int, chapter: Int, page: Int) = "%08d_%04d%04d".format(branch, chapter, page)
	}
}
