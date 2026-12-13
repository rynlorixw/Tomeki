package org.koitharu.kotatsu.parsers.util

import androidx.collection.ArraySet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaTag
import kotlin.contracts.contract
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.ceil

inline fun <R> runCatchingCancellable(block: () -> R): Result<R> {
	return try {
		Result.success(block())
	} catch (e: CancellationException) {
		throw e
	} catch (e: Throwable) {
		Result.failure(e)
	}
}

inline fun <T, R> T.runCatchingCancellable(block: T.() -> R): Result<R> {
	return try {
		Result.success(block())
	} catch (e: CancellationException) {
		throw e
	} catch (e: Throwable) {
		Result.failure(e)
	}
}

inline fun <R, T : R> Result<T>.recoverCatchingCancellable(transform: (exception: Throwable) -> R): Result<R> {
	val ex = exceptionOrNull() ?: return this
	if (ex is CancellationException) throw ex
	return runCatchingCancellable { transform(ex) }
}

inline fun <T : Any> Result<T?>.recoverNotNull(transform: (Throwable?) -> T?): Result<T> {
	val value = getOrNull()
	if (value != null) return Result.success(value)
	val ex = exceptionOrNull()
	if (ex is CancellationException) throw ex
	return runCatchingCancellable {
		transform(ex) ?: throw (ex ?: NullPointerException("Result value is null"))
	}
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
	cont.invokeOnCancellation { runCatching { cancel() } }
	enqueue(object : Callback {
		override fun onFailure(call: Call, e: IOException) {
			if (cont.isActive) cont.resumeWithException(e)
		}

		override fun onResponse(call: Call, response: Response) {
			if (cont.isActive) {
				cont.resume(response) {
					runCatching { response.close() }
				}
			} else {
				runCatching { response.close() }
			}
		}
	})
}

fun Response.requireBody(): ResponseBody = body

val Response.mimeType: String?
	get() = body.contentType()?.let { "${it.type}/${it.subtype}" }

fun Response.parseRaw(): String = use { it.requireBody().string() }

fun Response.parseJson(): JSONObject = JSONObject(parseRaw())

fun Response.parseJsonArray(): JSONArray = JSONArray(parseRaw())

fun Response.parseHtml(): Document = use { resp ->
	val baseUri = resp.request.url.toString()
	Jsoup.parse(resp.requireBody().byteStream(), resp.body.contentType()?.charset()?.name(), baseUri)
}

inline fun Response.map(mapper: (ResponseBody) -> ResponseBody): Response {
	val newBody = mapper(requireBody())
	return newBuilder().body(newBody).build()
}

fun Headers.Builder.mergeWith(other: Headers, replaceExisting: Boolean): Headers.Builder {
	for (i in 0 until other.size) {
		val name = other.name(i)
		val value = other.value(i)
		if (replaceExisting || this[name] == null) {
			set(name, value)
		}
	}
	return this
}

fun String.toAbsoluteUrl(domain: String): String {
	if (isEmpty()) return this
	if (startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)) {
		return this
	}
	if (startsWith("//")) {
		return "https:$this"
	}
	val cleanDomain = domain.removePrefix("https://").removePrefix("http://").trimEnd('/')
	return if (startsWith("/")) {
		"https://$cleanDomain$this"
	} else {
		"https://$cleanDomain/$this"
	}
}

fun String.urlEncoded(): String = URLEncoder.encode(this, Charsets.UTF_8.name())

val HttpUrl.isHttpOrHttps: Boolean
	get() = scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)

fun String.isHttpOrHttps(): Boolean =
	startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)

fun String.isNumeric(): Boolean = isNotEmpty() && all { it.isDigit() }

fun String.digits(): String = filter { it.isDigit() }

fun String.ellipsize(maxLength: Int): String {
	if (length <= maxLength) return this
	if (maxLength <= 1) return take(maxLength)
	return take(maxLength - 1).trimEnd() + "…"
}

fun String.toTitleCase(locale: Locale = Locale.getDefault()): String {
	if (isEmpty()) return this
	return replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

fun <T : CharSequence> T.nullIfEmpty(): T? = ifEmpty { null }

inline fun <T : CharSequence?> T?.ifNullOrEmpty(defaultValue: () -> T): T =
	if (this.isNullOrEmpty()) defaultValue() else this

fun String.removeSuffix(suffix: Char): String = if (endsWith(suffix)) dropLast(1) else this

fun String.removeSurrounding(delimiter: Char): String =
	removeSurrounding(delimiter.toString(), delimiter.toString())

fun String.removeSurrounding(prefix: Char, suffix: Char): String =
	removeSurrounding(prefix.toString(), suffix.toString())

fun String.splitTwoParts(delimiter: Char): Pair<String, String>? {
	val idx = indexOf(delimiter)
	if (idx < 0) return null
	return substring(0, idx) to substring(idx + 1)
}

fun String.longHashCode(): Long {
	var h = 1125899906842597L
	for (ch in this) {
		h = 31L * h + ch.code.toLong()
	}
	return h
}

fun String.md5(): String {
	val digest = MessageDigest.getInstance("MD5").digest(toByteArray(Charsets.UTF_8))
	return digest.joinToString("") { "%02x".format(it) }
}

fun String.levenshteinDistance(other: String): Int {
	if (this == other) return 0
	if (isEmpty()) return other.length
	if (other.isEmpty()) return length
	var prev = IntArray(other.length + 1) { it }
	var curr = IntArray(other.length + 1)
	for (i in 1..length) {
		curr[0] = i
		for (j in 1..other.length) {
			val cost = if (this[i - 1] == other[j - 1]) 0 else 1
			curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
		}
		val tmp = prev
		prev = curr
		curr = tmp
	}
	return prev[other.length]
}

fun String.almostEquals(other: String, threshold: Float): Boolean {
	if (this.equals(other, ignoreCase = true)) return true
	val maxLen = maxOf(length, other.length)
	if (maxLen == 0) return true
	val dist = lowercase(Locale.ROOT).levenshteinDistance(other.lowercase(Locale.ROOT))
	val similarity = 1f - (dist.toFloat() / maxLen.toFloat())
	return similarity >= threshold
}

fun Number.format(decimals: Int = 0, decSep: Char = '.', groupSep: Char? = null): String {
	val symbols = DecimalFormatSymbols(Locale.US).apply {
		decimalSeparator = decSep
		if (groupSep != null) groupingSeparator = groupSep
	}
	val pattern = buildString {
		if (groupSep != null) append("#,##0") else append("0")
		if (decimals > 0) {
			append('.')
			repeat(decimals) { append('#') }
		}
	}
	return DecimalFormat(pattern, symbols).format(this)
}

fun Float.toIntUp(): Int = ceil(this.toDouble()).toInt()
fun Double.toIntUp(): Int = ceil(this).toInt()

inline fun Int.ifZero(defaultValue: () -> Int): Int = if (this == 0) defaultValue() else this
inline fun Long.ifZero(defaultValue: () -> Long): Long = if (this == 0L) defaultValue() else this

fun Collection<*>?.sizeOrZero(): Int = this?.size ?: 0

fun Collection<*>?.isNullOrEmpty(): Boolean {
	contract {
		returns(false) implies (this@isNullOrEmpty != null)
	}
	return this == null || this.isEmpty()
}

fun MangaListFilter?.isNullOrEmpty(): Boolean {
	contract {
		returns(false) implies (this@isNullOrEmpty != null)
	}
	return this == null || this.isEmpty()
}

inline fun <T, R> Iterable<T>.mapToSet(transform: (T) -> R): Set<R> =
	mapTo(LinkedHashSet(), transform)

inline fun <T, R : Any> Iterable<T>.mapNotNullToSet(transform: (T) -> R?): Set<R> =
	mapNotNullTo(LinkedHashSet(), transform)

inline fun <T, reified R> Collection<T>.mapToArray(transform: (T) -> R): Array<R> =
	Array(size) { idx -> transform(elementAt(idx)) }

fun <T> Collection<T>.toArraySet(): ArraySet<T> = ArraySet(this)

fun <T> Array<T>.toArraySet(): ArraySet<T> = ArraySet(this)

inline fun <T> Set(size: Int, init: (Int) -> T): Set<T> = LinkedHashSet<T>(size).apply {
	for (i in 0 until size) add(init(i))
}

fun <T> MutableList<T>.replaceWith(newElements: Iterable<T>) {
	clear()
	addAll(newElements)
}

fun <T> MutableCollection<T>.replaceWith(newElements: Iterable<T>) {
	clear()
	addAll(newElements)
}

fun <T> MutableList<T>.move(fromIndex: Int, toIndex: Int) {
	if (fromIndex == toIndex) return
	val item = removeAt(fromIndex)
	add(toIndex, item)
}

fun <E : Enum<E>> Collection<E>.names(): Array<String> = Array(size) { idx -> elementAt(idx).name }

fun <E : Enum<E>> Array<E>.names(): Array<String> = Array(size) { this[it].name }

fun <E : Enum<E>> Iterable<E>.find(name: String): E? = firstOrNull { it.name.equals(name, ignoreCase = true) }

fun <E : Enum<E>> Array<E>.find(name: String): E? = firstOrNull { it.name.equals(name, ignoreCase = true) }

fun Iterable<MangaTag>.findById(key: String): MangaTag? = firstOrNull { it.key == key }

@JvmName("findChapterById")
fun Iterable<MangaChapter>.findById(id: Long): MangaChapter? = firstOrNull { it.id == id }

@JvmName("findMangaById")
fun Iterable<Manga>.findById(id: Long): Manga? = firstOrNull { it.id == id }

fun Collection<Job>.cancelAll(cause: CancellationException? = null) {
	for (job in this) {
		job.cancel(cause)
	}
}
