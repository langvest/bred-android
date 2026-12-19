package by.langvest.bred.bridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeRulesTest {
    @Test
    fun originsAreNormalizedAndAllowlisted() {
        assertEquals("https://staff.e-schools.by", BridgeOrigins.normalizeOrigin("https://STAFF.e-schools.by/api/v1"))
        assertEquals("https://staff.e-schools.by", BridgeOrigins.normalizeOrigin("https://staff.e-schools.by:443/x"))
        assertEquals("http://localhost:3000", BridgeOrigins.normalizeOrigin("http://localhost:3000/"))
        assertNull(BridgeOrigins.normalizeOrigin("https://user@staff.e-schools.by/"))
        assertNull(BridgeOrigins.normalizeOrigin("javascript:alert(1)"))
        assertTrue(BridgeOrigins.isAllowedFetchUrl("https://staff.e-schools.by/api/v1/me"))
        assertTrue(BridgeOrigins.isAllowedFetchUrl("https://objectsstore.e-schools.by/file"))
        assertFalse(BridgeOrigins.isAllowedFetchUrl("http://staff.e-schools.by/api/v1/me"))
        assertFalse(BridgeOrigins.isAllowedFetchUrl("https://staff.e-schools.by.evil.example/"))
        assertTrue(BridgeOrigins.isAllowedAuthUrl("https://staff.e-schools.by/api/v1/admin/auth/login/employee"))
        assertTrue(BridgeOrigins.isAllowedAuthNavigation("https://oauth.rios.unibel.by/login"))
        assertFalse(BridgeOrigins.isAllowedAuthNavigation("https://evil.example/"))
    }

    @Test
    fun freshnessRuleMatchesContract() {
        val freshness = LoginFreshness("issuedAt", 1_000.0)
        assertTrue(BridgeRules.isFreshStorageValue("""{"issuedAt":1500,"authToken":"a"}""", freshness))
        assertTrue(BridgeRules.isFreshStorageValue("""{"issuedAt":"1500"}""", freshness))
        assertFalse(BridgeRules.isFreshStorageValue("""{"issuedAt":500}""", freshness))
        assertFalse(BridgeRules.isFreshStorageValue("""{"issuedAt":"nope"}""", freshness))
        assertFalse(BridgeRules.isFreshStorageValue("not json", freshness))
        assertFalse(BridgeRules.isFreshStorageValue("", null))
        assertTrue(BridgeRules.isFreshStorageValue("""{"authToken":"a"}""", null))
    }

    @Test
    fun loginConfigValidation() {
        val valid = JSONObject()
            .put("loginUrl", "https://staff.e-schools.by/api/v1/admin/auth/login/employee")
            .put("authOrigin", "https://staff.e-schools.by")
            .put("storageKey", "e-school-auth-staff")
            .put("freshness", JSONObject().put("timestampField", "issuedAt").put("minTimestamp", 1234))
            .put("timeout", 600000)
        val config = parseLoginConfig(valid)
        assertEquals("e-school-auth-staff", config.storageKey)
        assertNotNull(config.freshness)
        assertEquals(1234.0, config.freshness!!.minTimestamp, 0.0)
        assertEquals(600000L, config.timeoutMs)

        val invalidOrigin = JSONObject(valid.toString()).put(
            "loginUrl",
            "https://evil.example/login"
        )
        val failure = runCatching { parseLoginConfig(invalidOrigin) }.exceptionOrNull()
        assertTrue(failure is BridgeFailure)
        assertEquals("LoginConfigError", (failure as BridgeFailure).errorName)
    }
}
