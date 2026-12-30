package com.plop.app.data.api

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Shared onboarding wording and strict untrusted-QR / address parsing.
 * Scanned WireGuard configs (`[Interface]`) are discarded immediately and never logged.
 */
object OnboardingCopy {
    const val ONE_SENTENCE_DESCRIPTION =
        "A self-hosted two-way airlock and dispatch tray between you and your AI agents."
    const val WELCOME_SUBTITLE =
        "Plop keeps your records on a server you own, so set that up first."
    const val FIND_SERVER_HINT =
        "In StartOS, open Plop, choose Interfaces and click QR next to the address."
    const val SIGN_IN_HINT =
        "Use the username and password you saved when you set up Plop."
    const val CANT_SIGN_IN_MESSAGE =
        "On your server, stop Plop, run Reset an Account, start it again and open the link it gives you."
    const val CHANGE_PASSWORD_WARNING =
        "This signs out your other devices and stops your agent keys and links to other apps. You will need to make those again."

    const val GET_STARTED_URL = "https://scrappletown.com/get-started/"
    const val ROOT_CA_GUIDE_URL = "https://scrappletown.com/start9/#root-ca"

    const val ERR_NOT_AN_ADDRESS =
        "That code isn’t a server address. In StartOS, open Plop, choose Interfaces and click QR."
    const val ERR_WIREGUARD_CODE =
        "That is the WireGuard code. Scan it in the WireGuard app."
    const val ERR_ADDRESS_NOT_FOUND =
        "This phone can’t find that address. A .local address works only on your home network. Away from home, use your StartTunnel address."
    const val ERR_NO_ANSWER =
        "Your server didn’t answer. Check that Plop is running. Away from home, check that WireGuard is on."
    const val ERR_UNTRUSTED_CERT =
        "This phone doesn’t trust your server’s certificate yet."
    const val ERR_CERT_WRONG_NAME =
        "Your server’s certificate isn’t for this address. Use one of the addresses StartOS lists for Plop."
    const val ERR_ANOTHER_APP =
        "Something answered at that address, but it isn’t Plop."
}

sealed interface ScanResult {
    data class Valid(val origin: String) : ScanResult
    data object WireGuardCode : ScanResult
    data object NotAnAddress : ScanResult
}

object ServerAddressParser {
    /**
     * Strictly parses a scanned QR code payload as a single `https://` origin.
     * Drops path, query, and fragment; rejects credentials, whitespace, non-https schemes,
     * and WireGuard configurations starting with `[Interface]`.
     */
    fun parseScannedQr(raw: String): ScanResult {
        if (raw.trimStart().startsWith("[Interface]")) {
            return ScanResult.WireGuardCode
        }
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 32 }) {
            return ScanResult.NotAnAddress
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return ScanResult.NotAnAddress
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return ScanResult.NotAnAddress
        if (!parsed.isHttps || parsed.host.isBlank()) {
            return ScanResult.NotAnAddress
        }
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return ScanResult.NotAnAddress
        }
        return ScanResult.Valid(originOf(parsed))
    }

    /**
     * Parses a user-typed server address into an origin URL.
     * Prepends `https://` when omitted and strips path/query/fragment/userinfo.
     */
    fun parseTypedAddress(typed: String, allowHttp: Boolean): HttpUrl? {
        if (typed.trimStart().startsWith("[Interface]")) return null
        val trimmed = typed.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 32 }) return null
        val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
        val parsed = candidate.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps && !allowHttp) return null
        if (parsed.host.isBlank()) return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        return HttpUrl.Builder()
            .scheme(parsed.scheme)
            .host(parsed.host)
            .port(parsed.port)
            .build()
    }

    fun originOf(url: HttpUrl): String {
        val clean = HttpUrl.Builder()
            .scheme(url.scheme)
            .host(url.host)
            .port(url.port)
            .build()
        return clean.toString().trimEnd('/')
    }
}
