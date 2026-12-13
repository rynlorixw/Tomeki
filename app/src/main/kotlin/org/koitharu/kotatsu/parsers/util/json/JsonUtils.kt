package org.koitharu.kotatsu.parsers.util.json

import org.json.JSONArray
import org.json.JSONObject

fun JSONObject.getStringOrNull(name: String): String? {
	if (!has(name) || isNull(name)) return null
	return optString(name).takeIf { it.isNotEmpty() && it != "null" }
}

fun JSONObject.getBooleanOrDefault(name: String, defaultValue: Boolean): Boolean {
	return if (has(name) && !isNull(name)) optBoolean(name, defaultValue) else defaultValue
}

fun JSONObject.getIntOrDefault(name: String, defaultValue: Int): Int {
	return if (has(name) && !isNull(name)) optInt(name, defaultValue) else defaultValue
}

fun JSONObject.getLongOrDefault(name: String, defaultValue: Long): Long {
	return if (has(name) && !isNull(name)) optLong(name, defaultValue) else defaultValue
}

fun JSONObject.getFloatOrDefault(name: String, defaultValue: Float): Float {
	if (!has(name) || isNull(name)) return defaultValue
	val d = optDouble(name, Double.NaN)
	return if (d.isNaN()) defaultValue else d.toFloat()
}

inline fun <reified E : Enum<E>> JSONObject.getEnumValueOrNull(name: String, enumClass: Class<E>): E? {
	val str = getStringOrNull(name) ?: return null
	return enumClass.enumConstants?.find { it.name.equals(str, ignoreCase = true) }
}

inline fun <T> JSONArray.mapJSON(block: (JSONObject) -> T): List<T> {
	val len = length()
	val result = ArrayList<T>(len)
	for (i in 0 until len) {
		result.add(block(getJSONObject(i)))
	}
	return result
}

inline fun <T> JSONArray.mapJSONNotNull(block: (JSONObject) -> T?): List<T> {
	val len = length()
	val result = ArrayList<T>(len)
	for (i in 0 until len) {
		val obj = optJSONObject(i) ?: continue
		val item = block(obj)
		if (item != null) result.add(item)
	}
	return result
}

inline fun <T> JSONArray.mapJSONToSet(block: (JSONObject) -> T): Set<T> {
	val len = length()
	val result = LinkedHashSet<T>(len)
	for (i in 0 until len) {
		result.add(block(getJSONObject(i)))
	}
	return result
}

fun JSONArray.toStringSet(): Set<String> {
	val len = length()
	val result = LinkedHashSet<String>(len)
	for (i in 0 until len) {
		val v = optString(i)
		if (!v.isNullOrEmpty()) result.add(v)
	}
	return result
}
