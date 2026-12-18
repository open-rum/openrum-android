package dev.openrum.core.dsn

import java.net.URI
import java.net.URLDecoder

data class ParsedDsn(
    val endpoint: String,
    val writeKey: String,
    val configEndpoint: String,
    val origin: String,
)

/**
 * Parses an OpenRUM public DSN (`https://<writeKey>@<host>/ingest/v1/envelope`)
 * and strips the write key from the request URL.
 */
object DsnParser {
    private const val CONFIG_PATH = "/api/v1/sdk/config"

    fun parse(dsn: String): ParsedDsn {
        val trimmed = dsn.trim()
        val uri = try {
            URI(trimmed)
        } catch (err: Exception) {
            throw IllegalArgumentException("OpenRUM DSN must be a valid absolute URL", err)
        }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "https" || scheme == "http") {
            "OpenRUM DSN must use http or https"
        }
        require(!uri.host.isNullOrBlank()) {
            "OpenRUM DSN must contain a host"
        }
        require(uri.rawQuery.isNullOrEmpty() && uri.rawFragment.isNullOrEmpty()) {
            "OpenRUM DSN must not contain a query or fragment"
        }
        val rawUserInfo = uri.rawUserInfo
        require(!rawUserInfo.isNullOrBlank() && !rawUserInfo.contains(':')) {
            "OpenRUM DSN must contain one public write key"
        }
        val writeKey = URLDecoder.decode(rawUserInfo, "UTF-8").trim()
        require(writeKey.isNotEmpty()) {
            "OpenRUM DSN must contain one public write key"
        }

        val portPart = if (uri.port != -1 &&
            !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))
        ) ":${uri.port}" else ""
        val hostPart = if (uri.host.contains(':')) "[${uri.host}]" else uri.host
        val origin = "$scheme://$hostPart$portPart"
        val path = uri.rawPath.orEmpty().ifEmpty { "/ingest/v1/envelope" }

        return ParsedDsn(
            endpoint = "$origin$path",
            writeKey = writeKey,
            configEndpoint = "$origin$CONFIG_PATH",
            origin = origin,
        )
    }
}
