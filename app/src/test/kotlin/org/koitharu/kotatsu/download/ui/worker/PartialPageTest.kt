package org.koitharu.kotatsu.download.ui.worker

import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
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

	@Test fun interruptedHttpTransferResumesFromVerifiedOffsetAfterRestart() {
		val payload = ByteArray(total) { (it % 251).toByte() }
		val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
			.retryOnConnectionFailure(false).callTimeout(6, TimeUnit.SECONDS).build()
		ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
			val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/image.jpg").build()
			val serve = FutureTask<Unit> {
				repeat(2) { attempt ->
					server.accept().use { socket ->
						socket.soTimeout = 5000
						val headers = socket.getInputStream().bufferedReader().lineSequence()
							.takeWhile { it.isNotBlank() }.toList()
						val resume = attempt == 1
						assertEquals(resume, headers.any { it.equals("Range: bytes=$offset-", true) })
						assertEquals(resume, headers.any { it.equals("If-Range: $validator", true) })
						val start = if (resume) offset else 0
						val response = buildString {
							append(if (resume) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
							append("Content-Type: image/jpeg\r\nAccept-Ranges: bytes\r\nETag: $validator\r\n")
							append("Content-Length: ${total - start}\r\nConnection: close\r\n")
							if (resume) append("Content-Range: $range\r\n")
							append("\r\n")
						}
						socket.getOutputStream().apply {
							write(response.toByteArray())
							write(payload, start, if (resume) total - offset else offset)
							flush()
						}
					}
				}
			}
			thread(isDaemon = true) { serve.run() }
			fun fetch(page: PartialPage) {
				client.newCall(page.prepare(request)).execute().use { response ->
					val append = page.begin(response)
					try {
						FileOutputStream(page.file, append).use { requireNotNull(response.body).byteStream().copyTo(it) }
					} catch (error: IOException) {
						page.interrupted()
						throw error
					}
				}
			}
			val first = checkpoint().partial(0)
			val failure = assertThrows(IOException::class.java) { fetch(first) }
			assertTrue(failure.toString(), PageRecovery.isTransient(failure))
			assertEquals(offset.toLong(), first.file.length())
			val next = checkpoint().partial(0)
			fetch(next)
			serve.get(5, TimeUnit.SECONDS)
			assertArrayEquals(payload, next.file.readBytes())
		}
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
