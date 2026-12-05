package io.github.wahdanz.loypixel.update

import io.github.wahdanz.loypixel.BuildConfig
import io.github.wahdanz.loypixel.update.ReleaseVerifier.hexToBytes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest

/** RFC 8032 signing, test-only (the app ships verify only), built on the same curve code. */
private object TestSigner {
    private fun expand(secret: ByteArray): Pair<BigInteger, ByteArray> {
        val h = Ed25519.sha512(secret)
        val mask = BigInteger.ONE.shiftLeft(254).subtract(BigInteger.valueOf(8))
        val a = Ed25519.leToInt(h.copyOfRange(0, 32)).and(mask).or(BigInteger.ONE.shiftLeft(254))
        return a to h.copyOfRange(32, 64)
    }

    fun publicKey(secret: ByteArray): ByteArray = Ed25519.compress(Ed25519.mul(expand(secret).first, Ed25519.G))

    fun sign(secret: ByteArray, msg: ByteArray): ByteArray {
        val (a, prefix) = expand(secret)
        val pub = Ed25519.compress(Ed25519.mul(a, Ed25519.G))
        val r = Ed25519.sha512ModQ(prefix, msg)
        val rs = Ed25519.compress(Ed25519.mul(r, Ed25519.G))
        val h = Ed25519.sha512ModQ(rs, pub, msg)
        return rs + Ed25519.intToLe32(r.add(h.multiply(a)).mod(Ed25519.Q))
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).hex()

class UpdaterLogicTest {
    // RFC 8032 section 7.1, TEST 1 (empty message).
    private val rfcSk = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
    private val rfcPk = hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    private val rfcSig = hexToBytes(
        "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
    )

    @Test
    fun rfc8032Test1Verifies() {
        assertTrue(Ed25519.verify(rfcPk, ByteArray(0), rfcSig))
        assertEquals(rfcPk.hex(), TestSigner.publicKey(rfcSk).hex())
        assertEquals(rfcSig.hex(), TestSigner.sign(rfcSk, ByteArray(0)).hex())
    }

    @Test
    fun tamperedSignatureMessageOrKeyFails() {
        val badSig = rfcSig.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertFalse(Ed25519.verify(rfcPk, ByteArray(0), badSig))
        assertFalse(Ed25519.verify(rfcPk, byteArrayOf(0), rfcSig))
        val badKey = rfcPk.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(Ed25519.verify(badKey, ByteArray(0), rfcSig))
        // S >= q is rejected (malleability guard).
        val bigS = rfcSig.copyOf().also { for (i in 32 until 64) it[i] = 0xFF.toByte() }
        assertFalse(Ed25519.verify(rfcPk, ByteArray(0), bigS))
        assertFalse(Ed25519.verify(rfcPk.copyOf(31), ByteArray(0), rfcSig))
        assertFalse(Ed25519.verify(rfcPk, ByteArray(0), rfcSig.copyOf(63)))
    }

    @Test
    fun embeddedKeyIsTheDesktopKeyAndAValidPoint() {
        assertEquals("651c672047f5de0dcc6b48e7fdffc6b4fdd724e5acbadb467752e4efe486647a", BuildConfig.UPDATE_PUBLIC_KEY_HEX)
        assertTrue(Ed25519.isValidPublicKey(hexToBytes(BuildConfig.UPDATE_PUBLIC_KEY_HEX)))
    }

    // Vector produced by loy_pixel/update_signing.py (sign) with a throwaway test key: proves the
    // Kotlin port and the desktop/CI signer agree byte for byte.
    private val pySk = hexToBytes("f214aec71d2a779a92df550def03816b175bc46867ac9085dec6da809fc65462")
    private val pyPkHex = "379a029edb474695b3edcb195b9f9e34edb17a27fc07987d4d0ebaf23d2d3ed5"
    private val apkBytes = "not really an apk".toByteArray()
    private val sums = (sha256(apkBytes) + "  LOY-Pixel-Android.apk\n" + "0".repeat(64) + "  LOY-Pixel-macOS.zip\n").toByteArray()
    private val pySigHex = "254160d2136e05ff7065dface058eaa91b0125b69d224fcce5572c25b5ac46b1" +
        "743b9dda85b03eb533bcdb8cb55e5ce1eb22cc8b35e32e77274ae8f4c197d507"

    @Test
    fun matchesThePythonSigner() {
        assertEquals("1759b044e6f51968e04427a0385e3da4bf45314a093997ee9e612349e63bdc4f", sha256(apkBytes))
        assertEquals(pyPkHex, TestSigner.publicKey(pySk).hex())
        assertEquals(pySigHex, TestSigner.sign(pySk, sums).hex())
        assertTrue(Ed25519.verify(hexToBytes(pyPkHex), sums, hexToBytes(pySigHex)))
    }

    private fun expectRejected(contains: String, block: () -> Unit) {
        try {
            block(); fail("expected UpdateRejected($contains)")
        } catch (e: UpdateRejected) {
            assertTrue("'${e.message}' should mention '$contains'", e.message!!.contains(contains))
        }
    }

    @Test
    fun verifyReleaseGoodPath() {
        // The .sig file is hex text with a trailing newline, as CI writes it.
        val sigFile = "$pySigHex\n".toByteArray()
        ReleaseVerifier.verifyRelease(sums, sigFile, APK_ASSET, sha256(apkBytes), pyPkHex)
        ReleaseVerifier.verifyRelease(sums, hexToBytes(pySigHex), APK_ASSET, sha256(apkBytes).uppercase(), pyPkHex) // raw 64-byte sig
    }

    @Test
    fun verifyReleaseRejectsEveryBadPath() {
        val sigFile = pySigHex.toByteArray()
        val good = sha256(apkBytes)
        expectRejected("does not match") { ReleaseVerifier.verifyRelease(sums, sigFile, APK_ASSET, sha256("other".toByteArray()), pyPkHex) }
        expectRejected("no entry") { ReleaseVerifier.verifyRelease(sums, sigFile, "LOY-Pixel-Windows.exe", good, pyPkHex) }
        val tampered = String(sums).replace("LOY-Pixel-macOS.zip", "LOY-Pixel-macOS.zap").toByteArray()
        expectRejected("INVALID") { ReleaseVerifier.verifyRelease(tampered, sigFile, APK_ASSET, good, pyPkHex) }
        expectRejected("INVALID") { ReleaseVerifier.verifyRelease(sums, sigFile, APK_ASSET, good, BuildConfig.UPDATE_PUBLIC_KEY_HEX) } // wrong key
        expectRejected("missing") { ReleaseVerifier.verifyRelease(sums, null, APK_ASSET, good, pyPkHex) }
        expectRejected("missing") { ReleaseVerifier.verifyRelease(sums, ByteArray(0), APK_ASSET, good, pyPkHex) }
        expectRejected("not a valid signature") { ReleaseVerifier.verifyRelease(sums, "zz-not-hex".toByteArray(), APK_ASSET, good, pyPkHex) }
        expectRejected("no update key") { ReleaseVerifier.verifyRelease(sums, sigFile, APK_ASSET, good, "") }
        // A hash line for a different file name must not satisfy the APK.
        val renamed = (good + "  LOY-Pixel-Android.apk.old\n").toByteArray()
        val renamedSig = TestSigner.sign(pySk, renamed).hex().toByteArray()
        expectRejected("no entry") { ReleaseVerifier.verifyRelease(renamed, renamedSig, APK_ASSET, good, pyPkHex) }
    }

    @Test
    fun sha256sumsParsing() {
        val m = ReleaseVerifier.parseSha256sums("${"A".repeat(64)} *LOY-Pixel-Android.apk\r\n\nshort  x\n${"b".repeat(64)}  two words here\n")
        assertEquals(mapOf("LOY-Pixel-Android.apk" to "a".repeat(64)), m)
    }

    @Test
    fun semverOrderingMatchesDesktop() {
        val ordered = listOf(
            "0.9.9", "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2",
            "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0", "1.0.1", "1.1.0-beta.1", "1.1.0-beta.2", "1.1.0", "2.0.0",
        )
        for (i in ordered.indices) for (j in ordered.indices) {
            assertEquals("${ordered[i]} vs ${ordered[j]}", i.compareTo(j).coerceIn(-1, 1), Semver.parse(ordered[i]).compareTo(Semver.parse(ordered[j])).coerceIn(-1, 1))
        }
        assertTrue(Semver.isNewer("v1.1.0-beta.2", "1.1.0-beta.1"))
        assertFalse(Semver.isNewer("1.1.0-beta.1", "1.1.0-beta.1"))
        assertFalse(Semver.isNewer("v1.1.0+build.7", "1.1.0"))
        assertEquals(0, Semver.parse("1.2").compareTo(Semver.parse("1.2.0")))
        assertTrue(Semver.isNewer("1.0.0", "garbage"))
        assertTrue(Semver.isPrerelease("1.1.0-beta.2"))
        assertFalse(Semver.isPrerelease("1.1.0+exp-1"))
    }

    private fun release(tag: String, pre: Boolean = false, draft: Boolean = false, assets: List<String> = listOf(APK_ASSET, SUMS_ASSET, SIG_ASSET)) =
        JSONObject().put("tag_name", tag).put("prerelease", pre).put("draft", draft).put("name", "LOY Pixel $tag")
            .put("html_url", "https://github.com/$GITHUB_REPO/releases/tag/$tag")
            .put("assets", JSONArray(assets.map { JSONObject().put("name", it).put("size", 1234).put("browser_download_url", "https://github.com/$GITHUB_REPO/releases/download/$tag/$it") }))

    @Test
    fun releasePicking() {
        val list = JSONArray(listOf(release("v1.0.0"), release("v1.2.0-beta.1", pre = true), release("v1.3.0", draft = true), release("v1.1.0")))
        // Stable users never see prereleases or drafts.
        assertEquals("v1.1.0", ReleasePicker.pick(list, "1.0.0")!!.getString("tag_name"))
        // Prerelease users get the newest of both.
        assertEquals("v1.2.0-beta.1", ReleasePicker.pick(list, "1.1.0-beta.2")!!.getString("tag_name"))
        assertNull(ReleasePicker.pick(JSONArray(), "1.0.0"))

        val info = ReleasePicker.parse(list.toString(), "1.1.0-beta.2")
        assertEquals("1.2.0-beta.1", info.latest)
        assertTrue(info.updateAvailable)
        assertTrue(info.canInstall)
        assertNotNull(info.apk)
        assertEquals(1234L, info.apk!!.size)

        val same = ReleasePicker.parse(JSONArray(listOf(release("v1.1.0-beta.1", pre = true))).toString(), "1.1.0-beta.2")
        assertFalse(same.updateAvailable)
        val unsigned = ReleasePicker.parse(JSONArray(listOf(release("v9.0.0", assets = listOf(APK_ASSET, SUMS_ASSET)))).toString(), "1.0.0")
        assertTrue(unsigned.updateAvailable)
        assertFalse("no .sig, no install", unsigned.canInstall)
        val none = ReleasePicker.parse("[]", "1.0.0")
        assertFalse(none.updateAvailable)
        assertEquals(RELEASES_PAGE_URL, none.pageUrl)
    }

    @Test
    fun hostAllowList() {
        for (ok in listOf(
            RELEASES_API_URL,
            "https://github.com/WahdanZ/loy-pixel/releases/download/v1/LOY-Pixel-Android.apk",
            "https://objects.githubusercontent.com/github-production-release-asset/1?x=y",
            "https://release-assets.githubusercontent.com/a", "https://github-releases.githubusercontent.com/a",
            "https://GitHub.com:443/a",
        )) assertTrue(ok, isAllowedUpdateUrl(ok))
        for (bad in listOf(
            "http://github.com/a", "https://evil.com/a", "https://github.com.evil.com/a", "https://evilgithub.com/a",
            "https://github.com@evil.com/a", "https://user@github.com/a", "https://github.com:8443/a",
            "ftp://github.com/a", "file:///sdcard/x.apk", "https://raw.githubusercontent.com/a", "not a url", "",
        )) assertFalse(bad, isAllowedUpdateUrl(bad))
    }
}
