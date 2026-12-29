package com.miasistente.app.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Arrays
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cifrado portátil independiente de AndroidKeyStore:
 * Header (40 B, autenticado vía AAD) + AES-256-GCM(GZIP(plaintext)).
 * Pure JVM: ejecutable directamente en pruebas unitarias JUnit 5.
 */
object IrisBackupCrypto {

    private val MAGIC = byteArrayOf(0x49, 0x52, 0x49, 0x53, 0x42, 0x41, 0x4B) // "IRISBAK"
    private const val FORMAT_VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    private const val HEADER_BYTES = 7 + 1 + 4 + SALT_BYTES + IV_BYTES // 40 bytes

    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 2_000_000
    const val MIN_PASSWORD_LENGTH = 8
    const val MAX_DECOMPRESSED_BYTES = 20 * 1024 * 1024 // Protección contra zip-bomb

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

    private val rng = SecureRandom()

    fun encrypt(
        plaintext: ByteArray,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        require(password.size >= MIN_PASSWORD_LENGTH) {
            "La contraseña debe tener al menos $MIN_PASSWORD_LENGTH caracteres."
        }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
            "Número de iteraciones fuera de rango."
        }

        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val iv = ByteArray(IV_BYTES).also(rng::nextBytes)
        val header = buildHeader(FORMAT_VERSION, iterations, salt, iv)
        val compressed = gzip(plaintext)

        val keyBytes = deriveKey(password, salt, iterations)
        val ciphertext = try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            cipher.updateAAD(header)
            cipher.doFinal(compressed)
        } finally {
            Arrays.fill(keyBytes, 0)
            Arrays.fill(compressed, 0)
        }

        return ByteArray(header.size + ciphertext.size).also { out ->
            System.arraycopy(header, 0, out, 0, header.size)
            System.arraycopy(ciphertext, 0, out, header.size, ciphertext.size)
        }
    }

    /**
     * Descifra y descomprime un paquete .irisbak.
     * Lanza [IllegalArgumentException] si el formato es inválido o
     * [AEADBadTagException] si la contraseña no coincide o el archivo fue alterado.
     */
    fun decrypt(container: ByteArray, password: CharArray): ByteArray {
        require(password.isNotEmpty()) { "Introduce la contraseña del respaldo." }
        require(container.size > HEADER_BYTES + GCM_TAG_BYTES) {
            "El archivo no es un respaldo válido de Iris o está incompleto."
        }

        val header = container.copyOfRange(0, HEADER_BYTES)
        val input = DataInputStream(ByteArrayInputStream(header))

        val magic = ByteArray(MAGIC.size).also(input::readFully)
        require(Arrays.equals(magic, MAGIC)) {
            "El archivo seleccionado no tiene formato .irisbak."
        }

        val version = input.readByte()
        require(version == FORMAT_VERSION) {
            "Versión de respaldo no compatible (v$version)."
        }

        val iterations = input.readInt()
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
            "Parámetros de cifrado inválidos en el respaldo."
        }

        val salt = ByteArray(SALT_BYTES).also(input::readFully)
        val iv = ByteArray(IV_BYTES).also(input::readFully)

        val keyBytes = deriveKey(password, salt, iterations)
        val compressed = try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            cipher.updateAAD(header)
            cipher.doFinal(container, HEADER_BYTES, container.size - HEADER_BYTES)
        } catch (e: AEADBadTagException) {
            throw AEADBadTagException("Contraseña incorrecta o archivo dañado.")
        } finally {
            Arrays.fill(keyBytes, 0)
        }

        return try {
            gunzipBounded(compressed, MAX_DECOMPRESSED_BYTES)
        } finally {
            Arrays.fill(compressed, 0)
        }
    }

    private fun buildHeader(version: Byte, iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream(HEADER_BYTES)
        DataOutputStream(baos).use { out ->
            out.write(MAGIC)
            out.writeByte(version.toInt())
            out.writeInt(iterations)
            out.write(salt)
            out.write(iv)
        }
        return baos.toByteArray()
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun gzip(data: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(data) }
        return baos.toByteArray()
    }

    private fun gunzipBounded(compressed: ByteArray, maxBytes: Int): ByteArray {
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gzip ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = gzip.read(buf)
                if (n < 0) break
                total += n
                require(total <= maxBytes) { "El contenido del respaldo excede el límite seguro." }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
