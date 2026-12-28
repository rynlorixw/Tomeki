package org.koitharu.kotatsu.download.ui.worker

import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.encodeUtf8
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/** One attempt, under MangaLock. Only a verified prefix of the exact same resource may be appended. */
internal class PartialPage(dir: File, prefix: String) {
	val file = File(dir, prefix + "part")
	private val receipt = File(dir, prefix + "range")
	private var expected = -1L
	private var tag = ""
	private var urlKey = ""
	private var offset = 0L

	fun prepare(request: Request): Request {
		urlKey = request.url.toString().encodeUtf8().sha256().hex()
		if (receipt.length() in 1L..1024L && file.length() in 1L..MAX_BYTES) {
			val valid = try {
				DataInputStream(receipt.inputStream().buffered()).use { input ->
					val key = input.readUTF()
					tag = input.readUTF()
					expected = input.readLong()
					offset = input.readLong()
					key == urlKey && STRONG.matches(tag) && expected in MIN_BYTES..MAX_BYTES &&
						offset == file.length() && offset < expected && input.readLong() == checksum()
				}
			} catch (_: IOException) {
				false
			}
			if (valid) return request.newBuilder()
				.header("Range", "bytes=$offset-")
				.header("If-Range", tag)
				.header("Accept-Encoding", "identity")
				.build()
		}
		discard()
		return request.newBuilder().header("Accept-Encoding", "identity").build()
	}

	/** Returns true only when this is a validated continuation. A 200 always starts from zero. */
	fun begin(response: Response): Boolean {
		val length = response.body?.contentLength() ?: -1L
		val etag = response.header("ETag").orEmpty()
		val eligible = response.request.url.toString().encodeUtf8().sha256().hex() == urlKey &&
			response.header("Content-Encoding", "identity").equals("identity", ignoreCase = true) &&
			response.body?.contentType()?.type == "image" && STRONG.matches(etag)
		if (response.code == 206) {
			if (eligible && offset > 0L && file.length() == offset && tag == etag &&
				response.header("Content-Range") == "bytes $offset-${expected - 1}/$expected" &&
				length == expected - offset
			) {
				receipt.delete()
				return true
			}
			discard()
			throw IOException("Image range changed. Restarting page.")
		}
		discard()
		if (response.code != 200 || response.header("Content-Range") != null) {
			throw IOException("Unexpected image response")
		}
		if (eligible && length in MIN_BYTES..MAX_BYTES && response.header("Accept-Ranges").equals("bytes", true)) {
			tag = etag
			expected = length
		}
		return false
	}

	fun interrupted() {
		val length = file.length()
		if (length in 1L until expected) {
			try {
				DataOutputStream(receipt.outputStream().buffered()).use {
					it.writeUTF(urlKey)
					it.writeUTF(tag)
					it.writeLong(expected)
					it.writeLong(length)
					it.writeLong(checksum())
				}
				return
			} catch (_: IOException) {
				// A failed receipt must never mask the original transfer error.
			}
		}
		discard()
	}

	fun discard() {
		receipt.delete()
		file.delete()
		expected = -1L
		offset = 0L
	}

	private fun checksum(): Long {
		val crc = CRC32()
		file.inputStream().use { input ->
			val buffer = ByteArray(32 * 1024)
			while (true) {
				val count = input.read(buffer)
				if (count < 0) break
				crc.update(buffer, 0, count)
			}
		}
		return crc.value
	}

	companion object {
		const val MIN_BYTES = 256L * 1024
		const val MAX_BYTES = 32L * 1024 * 1024
		private val STRONG = Regex("\"[!#-~]{1,256}\"")
	}
}
