package com.plop.app

import com.plop.app.data.api.OnboardingCopy
import com.plop.app.data.api.PlopHttp
import com.plop.app.data.api.ScanResult
import com.plop.app.data.api.ServerAddressParser
import com.plop.app.data.api.Unreachable
import com.plop.app.data.model.AccountState
import com.plop.app.data.model.PreferencesResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class OnboardingTest {

    @Test
    fun parseScannedQr_acceptsHttpsAndStripsPathQueryFragment() {
        assertEquals(
            ScanResult.Valid("https://plop.local"),
            ServerAddressParser.parseScannedQr("https://plop.local/some/path?x=1#frag"),
        )
        assertEquals(
            ScanResult.Valid("https://example-gw.starttunnel.local:8443"),
            ServerAddressParser.parseScannedQr("  https://example-gw.starttunnel.local:8443/ui  "),
        )
        assertEquals(
            ScanResult.Valid("https://plop.local"),
            ServerAddressParser.parseScannedQr("https://plop.local:443/"),
        )
    }

    @Test
    fun parseScannedQr_rejectsWireGuardImmediately() {
        val wg = "[Interface]\nPrivateKey = placeholder-not-real\nAddress = 10.0.0.2/32\n"
        assertEquals(ScanResult.WireGuardCode, ServerAddressParser.parseScannedQr(wg))
        assertEquals(ScanResult.WireGuardCode, ServerAddressParser.parseScannedQr("\n  [Interface]\n"))
    }

    @Test
    fun parseScannedQr_rejectsNonHttpsCredentialsAndInvalidPayloads() {
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr("http://plop.local"))
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr("plop.local"))
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr("https://user:pass@plop.local"))
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr("https://a.local https://b.local"))
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr("https://plop.local\nhttps://other.local"))
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr("not a url"))
        assertEquals(ScanResult.NotAnAddress, ServerAddressParser.parseScannedQr(""))
    }

    @Test
    fun parseTypedAddress_handlesAllowHttpAndRejectsWireGuard() {
        assertNull(ServerAddressParser.parseTypedAddress("[Interface]\nPrivateKey=abc", allowHttp = true))
        assertNull(ServerAddressParser.parseTypedAddress("http://10.0.2.2:8080", allowHttp = false))
        assertEquals(
            "http://10.0.2.2:8080",
            ServerAddressParser.originOf(ServerAddressParser.parseTypedAddress("http://10.0.2.2:8080/foo", allowHttp = true)!!),
        )
        assertEquals(
            "https://plop.local",
            ServerAddressParser.originOf(ServerAddressParser.parseTypedAddress("plop.local/bar", allowHttp = false)!!),
        )
    }

    @Test
    fun unreachableMessages_matchSharedOnboardingCopy_andWalkCauseChain() {
        assertEquals(
            OnboardingCopy.ERR_UNTRUSTED_CERT,
            Unreachable(Unreachable.Reason.UNTRUSTED_CERTIFICATE).explain(),
        )
        assertEquals(
            OnboardingCopy.ERR_CERT_WRONG_NAME,
            Unreachable(Unreachable.Reason.WRONG_NAME).explain(),
        )
        assertEquals(
            OnboardingCopy.ERR_ADDRESS_NOT_FOUND,
            Unreachable(Unreachable.Reason.NOT_FOUND).explain(),
        )
        assertEquals(
            OnboardingCopy.ERR_NO_ANSWER,
            Unreachable(Unreachable.Reason.OFFLINE).explain(),
        )

        val deepCert = IOException("outer", RuntimeException("mid", CertPathValidatorException("untrusted")))
        assertEquals(Unreachable.Reason.UNTRUSTED_CERTIFICATE, PlopHttp.reasonFor(deepCert))
        assertEquals(
            Unreachable.Reason.UNTRUSTED_CERTIFICATE,
            PlopHttp.reasonFor(SSLHandshakeException("handshake failed")),
        )
        assertEquals(
            Unreachable.Reason.WRONG_NAME,
            PlopHttp.reasonFor(IOException("wrap", SSLPeerUnverifiedException("bad host"))),
        )
        assertEquals(
            Unreachable.Reason.NOT_FOUND,
            PlopHttp.reasonFor(IOException("wrap", UnknownHostException("plop.local"))),
        )
        assertEquals(Unreachable.Reason.OFFLINE, PlopHttp.reasonFor(IOException("timeout")))
    }

    @Test
    fun mergeAppUrlsPreference_preservesUnrelatedKeys() {
        val existing: JsonObject = buildJsonObject {
            put(
                "onboarding",
                buildJsonObject {
                    put("started", true)
                    put("dismissed", false)
                    put("phone_connected", true)
                },
            )
            put("other_flag", JsonPrimitive("keep-me"))
            put("app_urls", buildJsonObject { put("fiatlife", "https://old.local") })
        }

        val merged = PreferencesResponse.mergeAppUrlsPreference(
            existing,
            mapOf("FiatLife" to " https://fiatlife.local ", "cypherlog" to "https://cypherlog.local", "empty" to "  "),
        )
        assertEquals("keep-me", merged["other_flag"]?.jsonPrimitive?.content)
        assertEquals(
            true,
            merged["onboarding"]?.jsonObject?.get("phone_connected")?.jsonPrimitive?.content?.toBoolean(),
        )
        val resp = PreferencesResponse(preferences = merged, version = 2)
        assertEquals(
            mapOf("fiatlife" to "https://fiatlife.local", "cypherlog" to "https://cypherlog.local"),
            resp.appUrls(),
        )
    }

    @Test
    fun accountState_deserializesLegacySnapshotWithoutOnboardingFields() {
        val legacyJson = """{"address":"https://plop.local","token":"tok-1","userId":"u1","username":"alex"}"""
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<AccountState>(legacyJson)
        assertTrue(decoded.signedIn)
        assertEquals("", decoded.setupStep)
        assertEquals("", decoded.pendingAddress)
        assertEquals("", decoded.previousUserId)
    }
}
