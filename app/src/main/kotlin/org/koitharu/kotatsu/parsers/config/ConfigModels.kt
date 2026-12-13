package org.koitharu.kotatsu.parsers.config

sealed class ConfigKey<T>(
	@JvmField val key: String,
) {
	abstract val defaultValue: T

	class Domain(
		@JvmField vararg val presetValues: String,
	) : ConfigKey<String>("domain") {
		override val defaultValue: String
			get() = presetValues.firstOrNull().orEmpty()
	}

	class Language(
		val presetValues: Map<String, String>,
		override val defaultValue: String,
	) : ConfigKey<String>("language")

	class ShowSuspiciousContent(
		override val defaultValue: Boolean,
	) : ConfigKey<Boolean>("show_suspicious")

	class UserAgent(
		override val defaultValue: String,
	) : ConfigKey<String>("user_agent")

	class SplitByTranslations(
		override val defaultValue: Boolean,
	) : ConfigKey<Boolean>("split_by_translations")

	class PreferredImageServer(
		val presetValues: Map<String?, String>,
		override val defaultValue: String?,
	) : ConfigKey<String?>("img_server")

	class DisableUpdateChecking(
		override val defaultValue: Boolean = false,
	) : ConfigKey<Boolean>("disable_update_checking")

	class InterceptCloudflare(
		override val defaultValue: Boolean = false,
	) : ConfigKey<Boolean>("intercept_cloudflare")
}

interface MangaSourceConfig {
	operator fun <T> get(key: ConfigKey<T>): T
}
