package io.github.wahdanz.loypixel.update

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.URI

/** Raised when an update must not be installed; [message] is shown to the user. */
class UpdateRejected(message: String) : Exception(message)

const val GITHUB_REPO = "WahdanZ/loy-pixel"
const val RELEASES_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases?per_page=10"
const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_REPO/releases"
const val APK_ASSET = "LOY-Pixel-Android.apk"
const val SUMS_ASSET = "SHA256SUMS.txt"
const val SIG_ASSET = "SHA256SUMS.txt.sig"

/** Only these hosts may serve update files: the API, then GitHub's release CDN after a redirect. */
val ALLOWED_UPDATE_HOSTS = setOf(
    "api.github.com", "github.com", "objects.githubusercontent.com",
    "release-assets.githubusercontent.com", "github-releases.githubusercontent.com",
)

/** HTTPS on the default port to an allowed host, with no user-info tricks. */
fun isAllowedUpdateUrl(url: String): Boolean {
    val u = runCatching { URI(url) }.getOrNull() ?: return false
    if (!u.scheme.equals("https", ignoreCase = true)) return false
    if (u.rawUserInfo != null) return false
    if (u.port != -1 && u.port != 443) return false
    val host = u.host?.lowercase() ?: return false
    return host in ALLOWED_UPDATE_HOSTS
}

/**
 * Semantic versions compared exactly like `_parse_semver` / `is_newer` in loy_pixel/updater.py:
 * (major, minor, patch, isFinal, prerelease parts) so 1.0.0-beta.1 < 1.0.0-beta.2 < 1.0.0.
 * Numeric prerelease parts sort before text parts, and a shorter prefix sorts first.
 */
object Semver {
    class Version(val core: List<BigInteger>, val isFinal: Int, val pre: List<Pair<Int, Any>>) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            for (i in 0 until 3) core[i].compareTo(other.core[i]).let { if (it != 0) return it }
            isFinal.compareTo(other.isFinal).let { if (it != 0) return it }
            for (i in 0 until minOf(pre.size, other.pre.size)) {
                val (ka, va) = pre[i]
                val (kb, vb) = other.pre[i]
                if (ka != kb) return ka.compareTo(kb)
                val c = if (ka == 0) (va as BigInteger).compareTo(vb as BigInteger) else (va as String).compareTo(vb as String)
                if (c != 0) return c
            }
            return pre.size.compareTo(other.pre.size)
        }
    }

    private fun isAsciiDigits(s: String) = s.isNotEmpty() && s.all { it in '0'..'9' }

    fun parse(v: String?): Version {
        val raw = (v ?: "").trim().trimStart('v').split("+")[0]
        val dash = raw.indexOf('-')
        val core = if (dash >= 0) raw.substring(0, dash) else raw
        val pre = if (dash >= 0) raw.substring(dash + 1) else ""
        val nums = core.split(".").map { part -> part.trim().takeIf(::isAsciiDigits)?.let(::BigInteger) ?: BigInteger.ZERO }
        val padded = (nums + List(3) { BigInteger.ZERO }).take(3)
        val preKey = if (pre.isEmpty()) emptyList() else pre.split(".").map { x ->
            if (isAsciiDigits(x)) 0 to BigInteger(x) else 1 to x
        }
        return Version(padded, if (pre.isNotEmpty()) 0 else 1, preKey)
    }

    fun isPrerelease(v: String?): Boolean = "-" in (v ?: "").split("+")[0]

    fun isNewer(latest: String?, current: String?): Boolean = parse(latest) > parse(current)
}

class ReleaseAsset(val name: String, val url: String, val size: Long)

class ReleaseInfo(
    val current: String,
    val latest: String,
    val name: String,
    val notes: String,
    val pageUrl: String,
    val apk: ReleaseAsset?,
    val sums: ReleaseAsset?,
    val sig: ReleaseAsset?,
) {
    val updateAvailable: Boolean get() = latest.isNotEmpty() && Semver.isNewer(latest, current)
    val canInstall: Boolean get() = apk != null && sums != null && sig != null
}

object ReleasePicker {
    /** Newest non-draft release; prereleases only when [currentVersion] is itself a prerelease. */
    fun pick(releases: JSONArray, currentVersion: String): JSONObject? {
        val allowPre = Semver.isPrerelease(currentVersion)
        val candidates = (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }
            .filter { !it.optBoolean("draft") && (allowPre || !it.optBoolean("prerelease")) }
        return candidates.maxWithOrNull(compareBy { Semver.parse(it.optString("tag_name")) })
    }

    fun describe(best: JSONObject?, currentVersion: String): ReleaseInfo {
        val latest = best?.optString("tag_name").orEmpty().trimStart('v')
        val assets = HashMap<String, ReleaseAsset>()
        best?.optJSONArray("assets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val name = a.optString("name")
                assets[name] = ReleaseAsset(name, a.optString("browser_download_url"), a.optLong("size", -1))
            }
        }
        return ReleaseInfo(
            current = currentVersion,
            latest = latest,
            name = best?.optString("name").orEmpty().ifBlank { latest },
            notes = best?.optString("body").orEmpty().take(4000),
            pageUrl = best?.optString("html_url").orEmpty().ifBlank { RELEASES_PAGE_URL },
            apk = assets[APK_ASSET], sums = assets[SUMS_ASSET], sig = assets[SIG_ASSET],
        )
    }

    fun parse(json: String, currentVersion: String): ReleaseInfo = describe(pick(JSONArray(json), currentVersion), currentVersion)
}

object ReleaseVerifier {
    /** Parse `sha256sum` output: '<64 hex>  <filename>' per line. */
    fun parseSha256sums(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.lines()) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size == 2 && parts[0].length == 64) out[parts[1].trimStart('*')] = parts[0].lowercase()
        }
        return out
    }

    fun hexToBytes(hex: String): ByteArray {
        val h = hex.trim()
        require(h.length % 2 == 0 && h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "not hex" }
        return ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /**
     * Throws [UpdateRejected] unless the signature over the exact SHA256SUMS.txt bytes verifies against
     * [publicKeyHex] AND [assetSha256] equals the file's line in it. Same rules as `verify_release`.
     */
    fun verifyRelease(sumsText: ByteArray, sig: ByteArray?, assetName: String, assetSha256: String, publicKeyHex: String) {
        if (publicKeyHex.isBlank()) throw UpdateRejected("This build has no update key; refusing to install updates")
        if (sig == null || sig.isEmpty()) throw UpdateRejected("Release is missing $SIG_ASSET; refusing unsigned update")
        val sigBytes = if (sig.size != 64) {
            runCatching { hexToBytes(String(sig, Charsets.US_ASCII)) }.getOrElse { throw UpdateRejected("$SIG_ASSET is not a valid signature") }
        } else sig
        val key = runCatching { hexToBytes(publicKeyHex) }.getOrElse { throw UpdateRejected("Update key is malformed") }
        if (!Ed25519.verify(key, sumsText, sigBytes)) throw UpdateRejected("$SUMS_ASSET signature is INVALID; refusing update")
        val expected = parseSha256sums(String(sumsText, Charsets.UTF_8))[assetName]
            ?: throw UpdateRejected("$SUMS_ASSET has no entry for $assetName")
        if (expected != assetSha256.lowercase()) {
            throw UpdateRejected("Downloaded update does not match $SUMS_ASSET (corrupted or tampered); refusing update")
        }
    }
}
