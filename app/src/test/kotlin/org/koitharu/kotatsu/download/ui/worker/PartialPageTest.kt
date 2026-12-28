package org.koitharu.kotatsu.download.ui.worker

import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PartialPageTest {
	@get:Rule val tmp = TemporaryFolder()
	private val base = Request.Builder().url("https://example.org/page.jpg").build()
	private val total = 300_000
	private val offset = 70_000
	private val validator = "\"original\""
	private val range = "bytes $offset-${total - 1}/$total"

	private fun response(request: Request, partial: Boolean, tag: String = validator, interval: String = range): Response =
		Response.Builder().request(request).message("test").protocol(Protocol.HTTP_1_1)
			.code(if (partial) 206 else 200)
			.header("ETag", tag)
			.header("Accept-Ranges", "bytes")
			.apply { if (partial) header("Content-Range", interval) }
			.body(ByteArray(if (partial) total - offset else total).toResponseBody("image/jpeg".toMediaType()))
			.build()

	private fun checkpoint() = PageCheckpoint(tmp.root, 1, 2, longArrayOf(101)).also {
		assertEquals(listOf(0), it.restore())
	}

	private fun interrupted(tag: String = validator): PartialPage {
		val original = checkpoint().partial(0)
		val initial = original.prepare(base)
		assertNull(initial.header("Range"))
		response(initial, false, tag).use { assertFalse(original.begin(it)) }
		original.file.writeBytes(ByteArray(offset) { 1 })
		original.interrupted()
		return checkpoint().partial(0)
	}

	@Test fun onlyValidContinuationCanBecomeVerifiedPage() {
		val page = interrupted()
		val request = page.prepare(base)
		assertEquals("bytes=$offset-", request.header("Range"))
		assertEquals(validator, request.header("If-Range"))
		response(request, true).use {
			assertTrue(page.begin(it))
			page.file.appendBytes(requireNotNull(it.body).bytes())
		}
		assertEquals(total.toLong(), page.file.length())
		val store = checkpoint()
		store.store(0, page.file) { true }
		assertTrue(store.restore().isEmpty())
	}

	@Test fun fullResponseDiscardsExistingPrefix() {
		val page = interrupted()
		response(page.prepare(base), false, "\"changed\"").use { assertFalse(page.begin(it)) }
		assertFalse(page.file.exists())
	}

	@Test fun changedValidatorOrWrongOffsetCannotBeAppended() {
		for ((tag, interval) in listOf("\"changed\"" to range, validator to "bytes 2-299999/300000")) {
			val page = interrupted()
			response(page.prepare(base), true, tag, interval).use {
				assertThrows(IOException::class.java) { page.begin(it) }
			}
			assertFalse(page.file.exists())
		}
	}

	@Test fun damagedBytesWeakTagOrChangedUrlStartFresh() {
		val damaged = interrupted()
		damaged.file.writeBytes(ByteArray(offset))
		assertNull(damaged.prepare(base).header("Range"))
		assertNull(interrupted("W/$validator").prepare(base).header("Range"))
		val different = base.newBuilder().url("https://example.org/other.jpg").build()
		assertNull(interrupted().prepare(different).header("Range"))
	}

	@Test fun unsolicitedPartialIsRejected() {
		val page = checkpoint().partial(0)
		response(page.prepare(base), true).use {
			assertThrows(IOException::class.java) { page.begin(it) }
		}
	}
}
