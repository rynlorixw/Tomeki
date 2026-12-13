package org.koitharu.kotatsu.sync.domain

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.koitharu.kotatsu.backup.MihonBackupExporter
import org.koitharu.kotatsu.backup.MihonBackupManager
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.sync.data.SyncSettings
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SyncYomi self-hosted sync client supporting SyncYomi protocol v2 (`/api/sync/v2/capabilities` +
 * `/api/sync/v2/merge`) with automatic fallback to v1 (`/api/sync/content`) for older servers.
 */
@Singleton
class SyncYomiRepository @Inject constructor(
	@BaseHttpClient private val httpClient: OkHttpClient,
	private val syncSettings: SyncSettings,
	private val backupExporter: MihonBackupExporter,
	private val backupManager: MihonBackupManager,
) {

	private val mutex = Mutex()
	private val _isSyncing = MutableStateFlow(false)
	val isSyncing = _isSyncing.asStateFlow()

	suspend fun sync(forceFull: Boolean = false): SyncResult = mutex.withLock {
		if (!syncSettings.isSyncYomiConfigured) {
			return SyncResult.Error("SyncYomi is not configured", retryable = false)
		}
		_isSyncing.value = true
		try {
			withContext(Dispatchers.IO) {
				runSyncInternal(forceFull)
			}
		} finally {
			_isSyncing.value = false
		}
	}

	private suspend fun runSyncInternal(forceFull: Boolean): SyncResult {
		val rawUrl = syncSettings.syncYomiServerUrl.trim().trimEnd('/')
		val baseUrl = if (rawUrl.isNotEmpty() &&
			!rawUrl.startsWith("http://", ignoreCase = true) &&
			!rawUrl.startsWith("https://", ignoreCase = true)
		) {
			"http://$rawUrl"
		} else {
			rawUrl
		}
		val apiKey = syncSettings.syncYomiApiKey.trim()
		if (baseUrl.isEmpty() || apiKey.isEmpty()) {
			return SyncResult.Error("SyncYomi URL and API key are required", retryable = false)
		}

		return runCatchingCancellable {
			val supportsV2 = checkV2Capabilities(baseUrl, apiKey)
			if (supportsV2) {
				syncV2(baseUrl, apiKey, forceFull || syncSettings.syncYomiCursor == 0L)
			} else {
				syncV1(baseUrl, apiKey)
			}
			syncSettings.syncYomiLastSync = System.currentTimeMillis()
			syncSettings.syncYomiLastError = null
			SyncResult.Success
		}.getOrElse { e ->
			val msg = e.message ?: e.javaClass.simpleName
			syncSettings.syncYomiLastError = msg
			val retryable = e is IOException
			SyncResult.Error(msg, retryable = retryable)
		}
	}

	private fun checkV2Capabilities(baseUrl: String, apiKey: String): Boolean {
		val req = Request.Builder()
			.url("$baseUrl/api/sync/v2/capabilities")
			.header(HEADER_API_TOKEN, apiKey)
			.get()
			.build()
		httpClient.newCall(req).execute().use { resp ->
			if (resp.code == 401 || resp.code == 403) {
				throw IllegalStateException("Invalid SyncYomi API key (HTTP ${resp.code})")
			}
			return resp.isSuccessful
		}
	}

	private suspend fun syncV2(baseUrl: String, apiKey: String, sendFull: Boolean, allowRetryFull: Boolean = true) {
		val protoBytes = backupExporter.exportProtoBytes()
		val gzBytes = gzip(protoBytes)
		val cursor = if (sendFull) 0L else syncSettings.syncYomiCursor

		val req = Request.Builder()
			.url("$baseUrl/api/sync/v2/merge")
			.header(HEADER_API_TOKEN, apiKey)
			.header(HEADER_DEVICE_ID, syncSettings.deviceId)
			.header(HEADER_DEVICE_NAME, Build.MODEL.orEmpty().ifBlank { "Android" })
			.header(HEADER_SYNC_CURSOR, cursor.toString())
			.apply {
				if (sendFull) header(HEADER_SYNC_FULL, "true")
			}
			.header("Content-Encoding", "gzip")
			.post(gzBytes.toRequestBody(MEDIA_PROTO))
			.build()

		val (newCursor, changed, fullRequested, responseBytes) = httpClient.newCall(req).execute().use { resp ->
			if (resp.code == 401 || resp.code == 403) {
				throw IllegalStateException("Invalid SyncYomi API key (HTTP ${resp.code})")
			}
			if (!resp.isSuccessful) {
				throw IOException("SyncYomi v2 merge failed (HTTP ${resp.code})")
			}
			val nextCursor = resp.header(HEADER_SYNC_CURSOR)?.toLongOrNull() ?: cursor
			val isChanged = resp.header(HEADER_SYNC_CHANGED)?.equals("false", ignoreCase = true) != true
			val wantsFull = resp.header(HEADER_SYNC_FULL_REQUESTED)?.equals("true", ignoreCase = true) == true
			val bodyBytes = resp.body?.bytes() ?: ByteArray(0)
			MergeResponse(nextCursor, isChanged, wantsFull, bodyBytes)
		}

		if (fullRequested && !sendFull && allowRetryFull) {
			syncV2(baseUrl, apiKey, sendFull = true, allowRetryFull = false)
			return
		}

		if (changed && responseBytes.isNotEmpty()) {
			backupManager.restoreProtoBytes(responseBytes)
		}
		syncSettings.syncYomiCursor = newCursor
	}

	private suspend fun syncV1(baseUrl: String, apiKey: String) {
		val getReq = Request.Builder()
			.url("$baseUrl/api/sync/content")
			.header(HEADER_API_TOKEN, apiKey)
			.get()
			.build()
		val remoteBytes = httpClient.newCall(getReq).execute().use { resp ->
			when (resp.code) {
				401, 403 -> throw IllegalStateException("Invalid SyncYomi API key (HTTP ${resp.code})")
				404 -> ByteArray(0)
				in 200..299 -> resp.body?.bytes() ?: ByteArray(0)
				else -> throw IOException("SyncYomi GET failed (HTTP ${resp.code})")
			}
		}
		if (remoteBytes.isNotEmpty()) {
			backupManager.restoreProtoBytes(remoteBytes)
		}
		val gzBytes = gzip(backupExporter.exportProtoBytes())
		val putReq = Request.Builder()
			.url("$baseUrl/api/sync/content")
			.header(HEADER_API_TOKEN, apiKey)
			.header("Content-Encoding", "gzip")
			.put(gzBytes.toRequestBody(MEDIA_PROTO))
			.build()
		httpClient.newCall(putReq).execute().use { resp ->
			if (!resp.isSuccessful) {
				throw IOException("SyncYomi PUT failed (HTTP ${resp.code})")
			}
		}
	}

	private fun gzip(data: ByteArray): ByteArray {
		val out = ByteArrayOutputStream(data.size)
		GZIPOutputStream(out).use { it.write(data) }
		return out.toByteArray()
	}

	private data class MergeResponse(
		val cursor: Long,
		val changed: Boolean,
		val fullRequested: Boolean,
		val bytes: ByteArray,
	)

	private companion object {
		const val HEADER_API_TOKEN = "X-API-Token"
		const val HEADER_DEVICE_ID = "X-Device-ID"
		const val HEADER_DEVICE_NAME = "X-Device-Name"
		const val HEADER_SYNC_CURSOR = "X-Sync-Cursor"
		const val HEADER_SYNC_FULL = "X-Sync-Full"
		const val HEADER_SYNC_CHANGED = "X-Sync-Changed"
		const val HEADER_SYNC_FULL_REQUESTED = "X-Sync-Full-Requested"
		val MEDIA_PROTO = "application/x-protobuf".toMediaType()
	}
}
