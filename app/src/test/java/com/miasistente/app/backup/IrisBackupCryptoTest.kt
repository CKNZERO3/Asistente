package com.miasistente.app.backup

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import javax.crypto.AEADBadTagException

class IrisBackupCryptoTest {

    @Test
    fun idaYVueltaConClaveConAcentos() {
        val original = """{"cuadernos":["Recetas"],"nota":"Café con leche"}""".toByteArray(Charsets.UTF_8)
        val clave = "clave-segura-ñá-2026".toCharArray()

        val cifrado = IrisBackupCrypto.encrypt(original, clave, iterations = 100_000)
        val descifrado = IrisBackupCrypto.decrypt(cifrado, clave)

        assertThat(descifrado).isEqualTo(original)
    }

    @Test
    fun claveIncorrectaFallaAutenticacion() {
        val cifrado = IrisBackupCrypto.encrypt("datos".toByteArray(), "correcta123".toCharArray(), 100_000)

        assertThrows<AEADBadTagException> {
            IrisBackupCrypto.decrypt(cifrado, "incorrecta123".toCharArray())
        }
    }

    @Test
    fun alterarLaCabeceraFallaPorAad() {
        val cifrado = IrisBackupCrypto.encrypt("datos".toByteArray(), "correcta123".toCharArray(), 100_000)
        val alterado = cifrado.copyOf()
        alterado[11] = (alterado[11].toInt() xor 0x01).toByte() // altera el último byte de iterations

        assertThrows<AEADBadTagException> {
            IrisBackupCrypto.decrypt(alterado, "correcta123".toCharArray())
        }
    }

    @Test
    fun rechazaContrasenasCortas() {
        assertThrows<IllegalArgumentException> {
            IrisBackupCrypto.encrypt("datos".toByteArray(), "1234".toCharArray(), 100_000)
        }
    }
}
