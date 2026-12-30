package io.github.mateotomas2.numinos.launcher

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** [reason] is what to tell the person. */
class BackupFailure(val reason: Int) : IOException()

/**
 * The start of a copy, which is not secret, but no part of it can change without the rest failing: a mark, the version of
 * the format, how many times the password is hashed, the date, and two random values. After it comes a proof of the
 * password, and then the content in chunks, each one encrypted with AES-256-GCM under a number of its own that also says
 * if it is the last. So none can be changed, moved or missing.
 */
class Seal private constructor(private val bytes: ByteArray) {
    private val rounds = ByteBuffer.wrap(bytes).getInt(8)
    val date = ByteBuffer.wrap(bytes).getLong(12)

    /** For what follows it. */
    fun write(out: OutputStream, password: CharArray): SealedOutput {
        val key = keyOf(password)
        out.write(bytes)
        out.write(cipher(Cipher.ENCRYPT_MODE, key, 0, PROOF).doFinal())
        return SealedOutput(out) { number, isLast -> cipher(Cipher.ENCRYPT_MODE, key, number, if (isLast) LAST else MORE) }
    }

    @Throws(IOException::class)
    fun open(input: InputStream, password: CharArray): InputStream {
        val proof = input.next(TAG)
        val key = keyOf(password)
        try {
            cipher(Cipher.DECRYPT_MODE, key, 0, PROOF).doFinal(proof)
        } catch (_: GeneralSecurityException) {
            throw BackupFailure(R.string.backup_wrong_password)
        }
        return SealedInput(input) { number, isLast -> cipher(Cipher.DECRYPT_MODE, key, number, if (isLast) LAST else MORE) }
    }

    /** Some keyboards write an accent apart from its letter, so it is always joined. */
    private fun keyOf(password: CharArray): SecretKey {
        val letters = Normalizer.normalize(String(password), Normalizer.Form.NFC).toCharArray()
        val spec = PBEKeySpec(letters, bytes.copyOfRange(20, 36), rounds, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES").also { spec.clearPassword() }
    }

    private fun cipher(mode: Int, key: SecretKey, number: Int, kind: Byte) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        val nonce = ByteBuffer.allocate(12).put(bytes, 36, 7).putInt(number).put(kind).array()
        init(mode, key, GCMParameterSpec(TAG * 8, nonce))
        updateAAD(bytes)
    }

    companion object {
        private val MARK = "NuminOS".toByteArray()
        private const val VERSION: Byte = 1
        private const val ROUNDS = 600_000
        private const val SIZE = 43
        private const val MORE: Byte = 0
        private const val LAST: Byte = 1
        private const val PROOF: Byte = 2
        const val TAG = 16
        const val CHUNK = 64 * 1024

        fun new(date: Long): Seal {
            val random = ByteArray(23).also(SecureRandom()::nextBytes)
            return Seal(ByteBuffer.allocate(SIZE).put(MARK).put(VERSION).putInt(ROUNDS).putLong(date).put(random).array())
        }

        @Throws(IOException::class)
        fun read(input: InputStream): Seal {
            val bytes = input.next(SIZE)
            if (!bytes.copyOf(MARK.size).contentEquals(MARK)) throw BackupFailure(R.string.backup_not_one)
            if (bytes[MARK.size] > VERSION) throw BackupFailure(R.string.backup_newer)
            // A made up number could keep the phone busy for days.
            return Seal(bytes).also { if (it.rounds !in ROUNDS..10_000_000) throw BackupFailure(R.string.backup_damaged) }
        }

        private fun InputStream.next(size: Int) = try {
            ByteArray(size).also { DataInputStream(this).readFully(it) }
        } catch (_: EOFException) {
            throw BackupFailure(R.string.backup_not_one)
        }
    }
}

/** Without [finish] it is not a whole copy, and closing it doesn't count, as that also happens after a failure. */
class SealedOutput(private val out: OutputStream, private val cipher: (Int, Boolean) -> Cipher) : OutputStream() {
    private val chunk = ByteArray(Seal.CHUNK)
    private var size = 0
    private var number = 0

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

    override fun write(bytes: ByteArray, from: Int, count: Int) {
        var at = from
        while (at < from + count) {
            if (size == chunk.size) seal(isLast = false) // Only now is it known that there is more.
            val next = minOf(from + count - at, chunk.size - size)
            bytes.copyInto(chunk, size, at, at + next)
            size += next
            at += next
        }
    }

    fun finish() = seal(isLast = true)

    private fun seal(isLast: Boolean) {
        out.write(cipher(number++, isLast).doFinal(chunk, 0, size))
        size = 0
    }
}

/** It gives nothing of a chunk before checking all of it. The end only comes after the last one. */
class SealedInput(input: InputStream, private val cipher: (Int, Boolean) -> Cipher) : InputStream() {
    private val input = PushbackInputStream(input)
    private val sealed = ByteArray(Seal.CHUNK + Seal.TAG)
    private var chunk = ByteArray(0)
    private var at = 0
    private var number = 0
    private var isLast = false

    override fun read() = ByteArray(1).let { if (read(it) < 0) -1 else it[0].toInt() and 0xff }

    override fun read(bytes: ByteArray, from: Int, count: Int): Int {
        if (count == 0) return 0
        while (at == chunk.size) {
            if (isLast) return -1
            open()
        }
        val next = minOf(count, chunk.size - at)
        chunk.copyInto(bytes, from, at, at + next)
        at += next
        return next
    }

    private fun open() {
        var size = 0
        while (size < sealed.size) {
            val more = input.read(sealed, size, sealed.size - size)
            if (more < 0) break
            size += more
        }
        val after = input.read()
        isLast = after < 0
        if (!isLast) input.unread(after)
        at = 0
        chunk = try {
            cipher(number++, isLast).doFinal(sealed, 0, size)
        } catch (_: GeneralSecurityException) {
            throw BackupFailure(R.string.backup_damaged)
        }
    }
}
