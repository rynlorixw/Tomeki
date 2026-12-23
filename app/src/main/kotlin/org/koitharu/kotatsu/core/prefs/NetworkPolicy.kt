package org.koitharu.kotatsu.core.prefs

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.annotation.Keep

@Keep
enum class NetworkPolicy(
	private val key: Int,
) {

	NEVER(0),
	ALWAYS(1),
	NON_METERED(2);

	fun isNetworkAllowed(cm: ConnectivityManager) = when (this) {
		NEVER -> false
		ALWAYS -> true
		NON_METERED -> !cm.isActiveNetworkMetered
	}

	companion object {

		fun from(key: String?, default: NetworkPolicy): NetworkPolicy {
			val intKey = key?.toIntOrNull() ?: return default
			return NetworkPolicy.entries.find { it.key == intKey } ?: default
		}
	}
}

// Some VPNs mark their tunnel as metered even over unmetered Wi-Fi.
// This exception is limited to reader pages. Never change the route used for requests.
internal fun NetworkPolicy.isReaderPreloadAllowed(cm: ConnectivityManager): Boolean {
	if (isNetworkAllowed(cm)) return true
	if (this != NetworkPolicy.NON_METERED || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
	val tunnel = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
	if (!tunnel.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
		!tunnel.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
		tunnel.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return false

	// Only accept one unambiguous physical Wi-Fi network when the VPN reports Wi-Fi transport.
	@Suppress("DEPRECATION")
	val wifi = cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }.singleOrNull {
		it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
			it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
	} ?: return false
	return !wifi.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
		wifi.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
		wifi.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}
