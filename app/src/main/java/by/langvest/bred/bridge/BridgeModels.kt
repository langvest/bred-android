package by.langvest.bred.bridge

import org.json.JSONException
import org.json.JSONObject

const val LOGIN_TIMEOUT_MS = 10 * 60_000L

data class LoginFreshness(
    val timestampField: String,
    val minTimestamp: Double,
)

data class LoginConfig(
    val loginUrl: String,
    val authOrigin: String,
    val storageKey: String,
    val freshness: LoginFreshness?,
    val timeoutMs: Long,
)

sealed class BridgeOutcome {
    data class Success(val data: JSONObject?) : BridgeOutcome()
    data class Failure(val name: String, val message: String) : BridgeOutcome()
}

class BridgeFailure(
    val errorName: String,
    override val message: String,
) : Exception(message)

object BridgeRules {
    fun jsonNumber(value: Any?): Double? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        }
        return number?.takeIf { it.isFinite() }
    }

    fun isFreshStorageValue(raw: String?, freshness: LoginFreshness?): Boolean {
        if (raw.isNullOrEmpty()) return false
        if (freshness == null) return true

        return try {
            val parsed = JSONObject(raw)
            val number = jsonNumber(parsed.opt(freshness.timestampField))
            number != null && number >= freshness.minTimestamp
        } catch (_: JSONException) {
            false
        }
    }
}

fun parseLoginConfig(payload: JSONObject?): LoginConfig {
    if (payload == null) {
        throw BridgeFailure("LoginConfigError", "LOGIN: payload is required.")
    }

    val loginUrl = payload.optString("loginUrl", "")
    val authOrigin = payload.optString("authOrigin", "")
    val storageKey = payload.optString("storageKey", "")

    if (loginUrl.isBlank() || authOrigin.isBlank() || storageKey.isBlank()) {
        throw BridgeFailure("LoginConfigError", "LOGIN: loginUrl, authOrigin and storageKey are required.")
    }
    if (!BridgeOrigins.isAllowedAuthUrl(loginUrl)) {
        throw BridgeFailure("LoginConfigError", "LOGIN: login URL origin is not allowed: $loginUrl")
    }
    if (!BridgeOrigins.isAllowedAuthOrigin(authOrigin)) {
        throw BridgeFailure("LoginConfigError", "LOGIN: auth origin is not allowed: $authOrigin")
    }

    var freshness: LoginFreshness? = null
    val rawFreshness = payload.opt("freshness")
    if (rawFreshness != null && rawFreshness != JSONObject.NULL) {
        val freshnessObj = payload.optJSONObject("freshness")
            ?: throw BridgeFailure("LoginConfigError", "LOGIN: freshness must be an object.")
        val timestampField = freshnessObj.optString("timestampField", "")
        val minTimestamp = BridgeRules.jsonNumber(freshnessObj.opt("minTimestamp"))
        if (timestampField.isBlank() || minTimestamp == null) {
            throw BridgeFailure("LoginConfigError", "LOGIN: invalid freshness rule.")
        }
        freshness = LoginFreshness(timestampField, minTimestamp)
    }

    val requestedTimeout = BridgeRules.jsonNumber(payload.opt("timeout"))
    val timeoutMs = if (requestedTimeout != null && requestedTimeout > 0) {
        requestedTimeout.toLong()
    } else {
        LOGIN_TIMEOUT_MS
    }

    return LoginConfig(
        loginUrl = loginUrl,
        authOrigin = authOrigin,
        storageKey = storageKey,
        freshness = freshness,
        timeoutMs = timeoutMs,
    )
}
