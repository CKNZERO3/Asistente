package com.miasistente.app.actualizaciones

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ActualizadorIrisTest {

    @Test
    fun comparaVersionesSemVerCorrectamente() {
        assertThat(ActualizadorIris.esVersionMayor("2.4.0", "2.3.2")).isTrue()
        assertThat(ActualizadorIris.esVersionMayor("v2.3.3", "2.3.2")).isTrue()
        assertThat(ActualizadorIris.esVersionMayor("3.0.0", "2.9.9")).isTrue()
        assertThat(ActualizadorIris.esVersionMayor("2.3.2", "2.3.2")).isFalse()
        assertThat(ActualizadorIris.esVersionMayor("2.3.1", "2.3.2")).isFalse()
        assertThat(ActualizadorIris.esVersionMayor("v2.3.2-beta.1", "2.3.2")).isFalse()
    }

    @Test
    fun parseaReleaseDeGitHubYFiltraSoloElApk() {
        val json = """
            {
              "tag_name": "v2.4.0",
              "body": "- Mejoras en actualizaciones OTA\n- Corrección de FileProvider",
              "assets": [
                {
                  "name": "Iris.apk.sha256",
                  "size": 74,
                  "browser_download_url": "https://github.com/CKNZERO3/Asistente/releases/download/v2.4.0/Iris.apk.sha256"
                },
                {
                  "name": "Iris.apk",
                  "size": 15728640,
                  "browser_download_url": "https://github.com/CKNZERO3/Asistente/releases/download/v2.4.0/Iris.apk"
                }
              ]
            }
        """.trimIndent()

        val info = ActualizadorIris.parsearReleaseJson(json, "2.3.2")

        assertThat(info).isNotNull()
        assertThat(info!!.version).isEqualTo("2.4.0")
        assertThat(info.urlApk)
            .isEqualTo("https://github.com/CKNZERO3/Asistente/releases/download/v2.4.0/Iris.apk")
        assertThat(info.tamanoBytes).isEqualTo(15_728_640L)
        assertThat(info.notas).contains("Corrección de FileProvider")
    }

    @Test
    fun devuelveNullSiLaVersionRemotaNoEsMayor() {
        val json = """
            {
              "tag_name": "v2.3.2",
              "body": "Versión actual",
              "assets": [
                {
                  "name": "Iris.apk",
                  "size": 15728640,
                  "browser_download_url": "https://github.com/CKNZERO3/Asistente/releases/download/v2.3.2/Iris.apk"
                }
              ]
            }
        """.trimIndent()

        assertThat(ActualizadorIris.parsearReleaseJson(json, "2.3.2")).isNull()
    }
}
