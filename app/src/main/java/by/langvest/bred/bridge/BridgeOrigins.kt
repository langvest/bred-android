package by.langvest.bred.bridge

import java.net.URI

object BridgeOrigins {
    val FETCH_ORIGINS: Set<String> = setOf(
        "https://staff.e-schools.by",
        "https://objectsstore.e-schools.by",
        "https://oauth.rios.unibel.by",
    )

    val AUTH_ORIGINS: Set<String> = setOf(
        "https://staff.e-schools.by",
    )

    val AUTH_NAVIGATION_ORIGINS: Set<String> = setOf(
        "https://staff.e-schools.by",
        "https://oauth.rios.unibel.by",
    )

    fun normalizeOrigin(raw: String): String? {
        val uri = try {
            URI(raw.trim())
        } catch (_: Exception) {
            return null
        }

        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.rawUserInfo != null) return null

        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val port = uri.port
        if (port != -1 && (port < 1 || port > 65535)) return null

        val defaultPort = if (scheme == "https") 443 else 80
        val portSuffix = if (port == -1 || port == defaultPort) "" else ":$port"
        return "$scheme://$host$portSuffix"
    }

    fun httpsOrigin(raw: String): String? {
        val origin = normalizeOrigin(raw) ?: return null
        return origin.takeIf { it.startsWith("https://") }
    }

    fun isAllowedFetchUrl(raw: String): Boolean {
        val origin = httpsOrigin(raw) ?: return false
        return origin in FETCH_ORIGINS
    }

    fun isAllowedAuthUrl(raw: String): Boolean {
        val origin = httpsOrigin(raw) ?: return false
        return origin in AUTH_ORIGINS
    }

    fun isAllowedAuthOrigin(raw: String): Boolean = isAllowedAuthUrl(raw)

    fun isAllowedAuthNavigation(raw: String): Boolean {
        val origin = httpsOrigin(raw) ?: return false
        return origin in AUTH_NAVIGATION_ORIGINS
    }
}
