package org.koitharu.kotatsu.core.parser.rust

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.parser.bundle.ActiveParsers
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class KurohaRepoStatus(
	val isActivated: Boolean = false,
	val repoUrl: String = KurohaSourcesManager.DEFAULT_REPO_URL,
	val sourceCount: Int = 0,
	val lastUpdatedMs: Long = 0L,
	val isLoading: Boolean = false,
	val lastError: String? = null,
)

@Singleton
class KurohaSourcesManager @Inject constructor(
	@ApplicationContext private val context: Context,
	@BaseHttpClient private val httpClient: dagger.Lazy<OkHttpClient>,
) {

	private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
	private val indexFile = File(context.filesDir, INDEX_FILE_NAME)
	private val mutex = Mutex()

	private val _status = MutableStateFlow(
		KurohaRepoStatus(
			isActivated = false,
			repoUrl = savedRepoUrl(),
			sourceCount = 0,
			lastUpdatedMs = prefs.getLong(KEY_UPDATED_MS, 0L),
		),
	)
	val status: StateFlow<KurohaRepoStatus> = _status.asStateFlow()

	val isActivated: Boolean
		get() = _status.value.isActivated

	fun savedRepoUrl(): String =
		prefs.getString(KEY_REPO_URL, DEFAULT_REPO_URL)?.takeIf { it.isNotBlank() } ?: DEFAULT_REPO_URL

	/**
	 * Re-verifies and loads any persisted Ed25519-signed index on app startup.
	 * If no cached index exists (or verification fails), ActiveParsers remains empty (0 built-in sources).
	 */
	fun start() {
		_status.value = _status.value.copy(isLoading = true)
		val startup = ActiveParsers.beginStartup()
		Thread({
			startup.loader = Thread.currentThread()
			try {
				if (indexFile.isFile && KurohaRustBridge.isLoaded) {
					val raw = indexFile.readText(Charsets.UTF_8)
					val summaries = KurohaRustBridge.loadSignedIndex(
						signedJson = raw,
						publicKeyB64 = PINNED_PUBLIC_KEY_B64,
						timeoutSecs = DEFAULT_TIMEOUT_SECS,
					)
					val updatedMs = prefs.getLong(KEY_UPDATED_MS, indexFile.lastModified())
					val bundle = RustParsersBundle(
						summaries = summaries,
						version = updatedMs / 1000L,
						revision = "kuroha-sources",
					)
					ActiveParsers.activate(bundle)
					_status.value = KurohaRepoStatus(
						isActivated = bundle.sources.isNotEmpty(),
						repoUrl = savedRepoUrl(),
						sourceCount = bundle.sources.size,
						lastUpdatedMs = updatedMs,
						isLoading = false,
						lastError = null,
					)
				}
			} catch (e: Throwable) {
				// Reject tampered or corrupt cached index
				runCatching { indexFile.delete() }
				KurohaRustBridge.clearIndex()
				ActiveParsers.deactivate(ActiveParsers.bundle)
				_status.value = KurohaRepoStatus(
					isActivated = false,
					repoUrl = savedRepoUrl(),
					sourceCount = 0,
					lastUpdatedMs = 0L,
					isLoading = false,
					lastError = e.message,
				)
			} finally {
				_status.value = _status.value.copy(isLoading = false)
				startup.finish()
			}
		}, "kuroha-sources-init").start()
	}

	suspend fun activateFromUrl(url: String = savedRepoUrl()): Result<Int> = mutex.withLock {
		val cleanUrl = url.trim().ifEmpty { DEFAULT_REPO_URL }
		_status.value = _status.value.copy(isLoading = true, lastError = null)
		val result = runCatchingCancellable {
			withContext(Dispatchers.IO) {
				val req = Request.Builder().url(cleanUrl).get().build()
				val body = httpClient.get().newCall(req).await().use { resp ->
					if (!resp.isSuccessful) {
						throw IOException("HTTP ${resp.code} fetching source repository")
					}
					resp.body.string()
				}
				// Verify Ed25519 signature via Rust BEFORE persisting
				val summaries = KurohaRustBridge.loadSignedIndex(
					signedJson = body,
					publicKeyB64 = PINNED_PUBLIC_KEY_B64,
					timeoutSecs = DEFAULT_TIMEOUT_SECS,
				)
				val now = System.currentTimeMillis()
				val tmp = File(context.filesDir, "$INDEX_FILE_NAME.tmp")
				tmp.writeText(body, Charsets.UTF_8)
				if (!tmp.renameTo(indexFile)) {
					indexFile.writeText(body, Charsets.UTF_8)
					tmp.delete()
				}
				prefs.edit()
					.putString(KEY_REPO_URL, cleanUrl)
					.putLong(KEY_UPDATED_MS, now)
					.apply()
				val bundle = RustParsersBundle(
					summaries = summaries,
					version = now / 1000L,
					revision = "kuroha-sources",
				)
				ActiveParsers.activate(bundle)
				_status.value = KurohaRepoStatus(
					isActivated = bundle.sources.isNotEmpty(),
					repoUrl = cleanUrl,
					sourceCount = bundle.sources.size,
					lastUpdatedMs = now,
					isLoading = false,
					lastError = null,
				)
				bundle.sources.size
			}
		}
		result.onFailure { err ->
			_status.value = _status.value.copy(
				isLoading = false,
				lastError = err.message ?: "Verification failed",
			)
		}
		result
	}

	suspend fun refresh(): Result<Int> = activateFromUrl(savedRepoUrl())

	suspend fun clear() = mutex.withLock {
		withContext(Dispatchers.IO) {
			runCatching { indexFile.delete() }
			KurohaRustBridge.clearIndex()
			ActiveParsers.deactivate(ActiveParsers.bundle)
			prefs.edit().remove(KEY_UPDATED_MS).apply()
			_status.value = KurohaRepoStatus(
				isActivated = false,
				repoUrl = savedRepoUrl(),
				sourceCount = 0,
				lastUpdatedMs = 0L,
				isLoading = false,
				lastError = null,
			)
		}
	}

	companion object {
		const val DEFAULT_REPO_URL =
			"https://raw.githubusercontent.com/xrnix/kuroha-sources/main/index.json"
		const val PINNED_PUBLIC_KEY_B64 =
			"EG2W/egtclLiX7eOmdGYz5vf/HNIqqrIKDJIp6KAaqY="
		private const val DEFAULT_TIMEOUT_SECS = 30L
		private const val PREFS_NAME = "kuroha_sources_repo"
		private const val KEY_REPO_URL = "repo_url"
		private const val KEY_UPDATED_MS = "updated_ms"
		private const val INDEX_FILE_NAME = "kuroha_sources_index.json"
	}
}
