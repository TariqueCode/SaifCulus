package com.saif.hisab

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Reads the app's signing certificate DIRECTLY from the APK file on disk
 * (the APK Signing Block, schemes v2/v3) instead of asking PackageManager.
 *
 * Why: signature-killer tools (MT Manager, NP Manager, Lucky Patcher, ...)
 * work by lying to PackageManager — the app asks "what is my signature?"
 * and the tool answers with the ORIGINAL developer signature even though
 * the copy was re-signed with a different key. Those tools cannot change
 * the bytes inside the APK file itself: a re-signed copy physically
 * carries the attacker's certificate in its signing block. Parsing the
 * file directly therefore sees the truth that API spoofing cannot hide.
 *
 * Returns the signer certificate's SHA-256 (lowercase hex), or null when
 * the file cannot be parsed (callers fall back to the PackageManager
 * digest, so a parse quirk can never brick a genuine install).
 */
object ApkSign {

    @Volatile
    private var cached: String? = null

    @Volatile
    private var computed = false

    fun apkCertSha256(context: Context): String? {
        if (computed) return cached
        synchronized(this) {
            if (computed) return cached
            cached = try {
                certSha256(File(context.applicationInfo.sourceDir))
            } catch (e: Exception) {
                null
            }
            computed = true
            return cached
        }
    }

    /** Parses [apk] and returns its first signer certificate's SHA-256. */
    fun certSha256(apk: File): String? {
        RandomAccessFile(apk, "r").use { raf ->
            val len = raf.length()
            if (len < 22) return null

            // ---- End Of Central Directory: scan the tail for 0x06054b50 ----
            val tailSize = minOf(len, 65_557L).toInt()
            val tail = ByteArray(tailSize)
            raf.seek(len - tailSize)
            raf.readFully(tail)
            var eocd = -1
            var i = tailSize - 22
            while (i >= 0) {
                if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() &&
                    tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                ) {
                    eocd = i
                    break
                }
                i--
            }
            if (eocd < 0) return null
            val cdOffset = ByteBuffer.wrap(tail, eocd + 16, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            if (cdOffset <= 24 || cdOffset > len) return null

            // ---- Signing block footer: [size u64]["APK Sig Block 42"] ----
            val footer = ByteArray(24)
            raf.seek(cdOffset - 24)
            raf.readFully(footer)
            val magic = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
            if (!footer.copyOfRange(8, 24).contentEquals(magic)) return null
            val blockSize = ByteBuffer.wrap(footer, 0, 8)
                .order(ByteOrder.LITTLE_ENDIAN).long
            val totalBlock = blockSize + 8
            if (totalBlock < 32 || totalBlock > 16 * 1024 * 1024) return null
            val blockStart = cdOffset - totalBlock
            if (blockStart < 0) return null
            val block = ByteArray(totalBlock.toInt())
            raf.seek(blockStart)
            raf.readFully(block)

            // ---- ID/value pairs between the leading size and the footer ----
            val bb = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 8
            val end = (totalBlock - 24).toInt()
            while (pos + 12 <= end) {
                val entryLen = bb.getLong(pos)
                if (entryLen < 4 || pos + 8 + entryLen > end + 24) break
                val id = bb.getInt(pos + 8)
                if (id == 0x7109871a || id == 0xf05368c0.toInt()) { // v2 / v3 scheme
                    val cert = extractFirstCert(block, pos + 12, (entryLen - 4).toInt())
                    if (cert != null) return sha256Hex(cert)
                }
                pos += (8 + entryLen).toInt()
            }
            return null
        }
    }

    /**
     * v2/v3 block value layout:
     *   [u32 signersLen][signer]
     *   signer: [u32 len][signed data][...signatures/public key...]
     *   signed data: [u32 digestsLen][digests][u32 certsLen][cert][...]
     *   cert: [u32 certLen][DER bytes]
     * (v3 appends extra fields after the certificates, which we don't read.)
     */
    private fun extractFirstCert(block: ByteArray, off: Int, len: Int): ByteArray? {
        if (off < 0 || len < 16 || off + len > block.size) return null
        val bb = ByteBuffer.wrap(block, off, len).order(ByteOrder.LITTLE_ENDIAN)
        fun u32(): Int = if (bb.remaining() >= 4) bb.int else -1
        fun skip(n: Int): Boolean {
            if (n < 0 || bb.remaining() < n) return false
            bb.position(bb.position() + n)
            return true
        }
        if (u32() < 0) return null          // signers sequence length
        if (u32() < 0) return null          // first signer length
        if (u32() < 0) return null          // signed data length
        val digestsLen = u32()
        if (!skip(digestsLen)) return null  // digests
        if (u32() < 0) return null          // certificates sequence length
        val certLen = u32()
        if (certLen <= 0 || bb.remaining() < certLen) return null
        val cert = ByteArray(certLen)
        bb.get(cert)
        return cert
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
