package io.github.wahdanz.loypixel.update

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Ed25519 signature verification: the RFC 8032 reference algorithm (section 6), ported line for line
 * from loy_pixel/update_signing.py. Android only gained Ed25519 in API 33 and minSdk is 26, so this
 * uses java.math.BigInteger instead of a crypto library. Only *verify* ships in the app; release
 * signing happens in CI. Not constant-time, which is fine: it only handles public data.
 */
object Ed25519 {
    private val TWO = BigInteger.valueOf(2)
    internal val P: BigInteger = TWO.pow(255).subtract(BigInteger.valueOf(19))
    internal val Q: BigInteger = TWO.pow(252).add(BigInteger("27742317777372353535851937790883648493"))

    private fun inv(x: BigInteger): BigInteger = x.modPow(P.subtract(TWO), P)

    private val D: BigInteger = BigInteger.valueOf(-121665).multiply(inv(BigInteger.valueOf(121666))).mod(P)
    private val SQRT_M1: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), P)

    /** Extended coordinates (X, Y, Z, T). */
    internal class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    internal fun add(p: Point, q: Point): Point {
        val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P)
        val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P)
        val c = TWO.multiply(p.t).multiply(q.t).multiply(D).mod(P)
        val d = TWO.multiply(p.z).multiply(q.z).mod(P)
        val e = b.subtract(a)
        val f = d.subtract(c)
        val g = d.add(c)
        val h = b.add(a)
        return Point(e.multiply(f), g.multiply(h), f.multiply(g), e.multiply(h))
    }

    internal fun mul(scalar: BigInteger, point: Point): Point {
        var s = scalar
        var p = point
        var q = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        while (s.signum() > 0) {
            if (s.testBit(0)) q = add(q, p)
            p = add(p, p)
            s = s.shiftRight(1)
        }
        return q
    }

    private fun equal(p: Point, q: Point): Boolean =
        p.x.multiply(q.z).subtract(q.x.multiply(p.z)).mod(P).signum() == 0 &&
            p.y.multiply(q.z).subtract(q.y.multiply(p.z)).mod(P).signum() == 0

    private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
        if (y >= P) return null
        // Not reduced mod p before the zero test, exactly like the reference (and the Python port).
        val x2 = y.multiply(y).subtract(BigInteger.ONE).multiply(inv(D.multiply(y).multiply(y).add(BigInteger.ONE)))
        if (x2.signum() == 0) return if (sign != 0) null else BigInteger.ZERO
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), P)
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) x = x.multiply(SQRT_M1).mod(P)
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) return null
        if ((if (x.testBit(0)) 1 else 0) != sign) x = P.subtract(x)
        return x
    }

    internal val G: Point = run {
        val gy = BigInteger.valueOf(4).multiply(inv(BigInteger.valueOf(5))).mod(P)
        val gx = recoverX(gy, 0)!!
        Point(gx, gy, BigInteger.ONE, gx.multiply(gy).mod(P))
    }

    internal fun leToInt(b: ByteArray): BigInteger = BigInteger(1, b.reversedArray())

    internal fun intToLe32(v: BigInteger): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(32)
        for (i in 0 until minOf(32, be.size)) out[i] = be[be.size - 1 - i]
        return out
    }

    internal fun compress(p: Point): ByteArray {
        val zinv = inv(p.z)
        val x = p.x.multiply(zinv).mod(P)
        val y = p.y.multiply(zinv).mod(P)
        return intToLe32(if (x.testBit(0)) y.setBit(255) else y)
    }

    internal fun decompress(s: ByteArray): Point? {
        if (s.size != 32) return null
        var y = leToInt(s)
        val sign = if (y.testBit(255)) 1 else 0
        y = y.clearBit(255)
        val x = recoverX(y, sign) ?: return null
        return Point(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    internal fun sha512(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").run { parts.forEach { update(it) }; digest() }

    internal fun sha512ModQ(vararg parts: ByteArray): BigInteger = leToInt(sha512(*parts)).mod(Q)

    /** True only if [signature] (64 bytes) is a valid Ed25519 signature of [msg] by [publicKey] (32 bytes). */
    fun verify(publicKey: ByteArray, msg: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val a = decompress(publicKey) ?: return false
        val rBytes = signature.copyOfRange(0, 32)
        val r = decompress(rBytes) ?: return false
        val s = leToInt(signature.copyOfRange(32, 64))
        if (s >= Q) return false
        val h = sha512ModQ(rBytes, publicKey, msg)
        return equal(mul(s, G), add(r, mul(h, a)))
    }

    /** True if [publicKey] decodes to a curve point (used to sanity-check the embedded key). */
    fun isValidPublicKey(publicKey: ByteArray): Boolean = decompress(publicKey) != null
}
