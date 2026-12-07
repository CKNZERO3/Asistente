package com.miasistente.app.accesibilidad

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.miasistente.app.comandos.normalizar

/**
 * Servicio de accesibilidad de Iris:
 * 1. Lectura de pantalla bajo demanda ([textoVisible]).
 * 2. Cierre de aplicaciones en 2 pasos: retorno inmediato a inicio ([irAlInicio]) y
 *    automatización de "Forzar detención" en Ajustes del sistema ([solicitarForzarDetencion]).
 * 3. Inyección directa de texto en hilos abiertos o formularios web ([inyectarTextoEnPantalla]).
 */
class IrisAccessibilityService : AccessibilityService() {

    companion object {
        private const val VENTANA_FORZAR_CIERRE_MS = 6_000L

        @Volatile private var instancia: IrisAccessibilityService? = null
        @Volatile private var pendienteForzarCierreHastaMs: Long = 0L
        @Volatile private var etapaForzarCierre: Int = 0 // 0 = inactivo, 1 = buscar botón, 2 = confirmar diálogo

        fun estaActivo(): Boolean = instancia != null

        fun textoVisible(): String? = instancia?.recolectarTexto()

        /** Paso 1 de cierre de apps: vuelve inmediatamente a la pantalla de inicio. */
        fun irAlInicio(): Boolean =
            instancia?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        /**
         * Paso 2 de cierre de apps: arma la detección automática en la ficha de Ajustes
         * para pulsar "Forzar detención" y confirmar el cuadro de diálogo.
         */
        fun solicitarForzarDetencion(@Suppress("UNUSED_PARAMETER") nombreApp: String? = null) {
            pendienteForzarCierreHastaMs = SystemClock.elapsedRealtime() + VENTANA_FORZAR_CIERRE_MS
            etapaForzarCierre = 1
        }

        /**
         * Capa 2 de redacción externa: localiza el campo editable visible en pantalla
         * (isEditable == true), inserta el texto mediante ACTION_SET_TEXT y opcionalmente
         * pulsa el botón de envío.
         */
        fun inyectarTextoEnPantalla(texto: String, enviar: Boolean = false): Boolean =
            instancia?.ejecutarInyeccionTexto(texto, enviar) ?: false

        /**
         * Alterna un interruptor en paneles rápidos de Ajustes (ej. Wi-Fi o Bluetooth)
         * cuando el usuario pide encender/apagar explícitamente.
         */
        fun alternarInterruptorEnPantalla(etiquetaObjetivo: String, encender: Boolean): Boolean =
            instancia?.ejecutarToggleEnPantalla(etiquetaObjetivo, encender) ?: false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instancia = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instancia = null
        limpiarEstadoForzarCierre()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instancia = null
        limpiarEstadoForzarCierre()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (etapaForzarCierre == 0) return
        if (SystemClock.elapsedRealtime() > pendienteForzarCierreHastaMs) {
            limpiarEstadoForzarCierre()
            return
        }

        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg != "com.android.settings" && pkg != "com.miui.securitycenter") return

        val raiz = rootInActiveWindow ?: return
        if (etapaForzarCierre == 1) {
            val pulsado = buscarYPulsarBoton(
                raiz,
                listOf("forzar detencion", "forzar cierre", "force stop", "detener")
            )
            if (pulsado) {
                etapaForzarCierre = 2
            }
        } else if (etapaForzarCierre == 2) {
            val confirmado = buscarYPulsarBotonDialogo(
                raiz,
                listOf("forzar detencion", "force stop", "aceptar", "ok")
            )
            if (confirmado) {
                limpiarEstadoForzarCierre()
            }
        }
    }

    override fun onInterrupt() {
        limpiarEstadoForzarCierre()
    }

    private fun limpiarEstadoForzarCierre() {
        etapaForzarCierre = 0
        pendienteForzarCierreHastaMs = 0L
    }

    private fun recolectarTexto(): String? {
        val raiz = rootInActiveWindow ?: return null
        val sb = StringBuilder()

        fun recorrer(nodo: AccessibilityNodeInfo?, profundidad: Int) {
            if (nodo == null || profundidad > 40 || sb.length > 12_000) return
            if (nodo.isVisibleToUser) {
                val texto = nodo.text?.toString() ?: nodo.contentDescription?.toString()
                if (!texto.isNullOrBlank()) sb.append(texto.trim()).append('\n')
            }
            for (i in 0 until nodo.childCount) {
                recorrer(nodo.getChild(i), profundidad + 1)
            }
        }

        recorrer(raiz, 0)
        return sb.toString().trim().ifBlank { null }
    }

    private fun ejecutarInyeccionTexto(texto: String, enviar: Boolean): Boolean {
        val raiz = rootInActiveWindow ?: return false
        val editables = mutableListOf<AccessibilityNodeInfo>()

        fun recolectarEditables(nodo: AccessibilityNodeInfo?, profundidad: Int) {
            if (nodo == null || profundidad > 45) return
            if (nodo.isVisibleToUser && nodo.isEnabled) {
                val esCampoTexto = nodo.isEditable ||
                    nodo.className?.toString()?.contains("EditText", ignoreCase = true) == true
                if (esCampoTexto) {
                    editables.add(nodo)
                }
            }
            for (i in 0 until nodo.childCount) {
                recolectarEditables(nodo.getChild(i), profundidad + 1)
            }
        }

        recolectarEditables(raiz, 0)
        if (editables.isEmpty()) return false

        // Priorizar campo con foco; si ninguno tiene foco, elegir el último visible (barra inferior de chat)
        val objetivo = editables.firstOrNull { it.isFocused } ?: editables.last()
        objetivo.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texto)
        }
        var insertado = objetivo.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        // Respaldo mediante portapapeles + ACTION_PASTE para WebViews o campos personalizados
        if (!insertado) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("iris_texto", texto))
                insertado = objetivo.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }
        }

        if (insertado && enviar) {
            buscarYPulsarBoton(
                raiz,
                listOf("enviar", "send", "publicar", "post", "responder")
            )
        }

        return insertado
    }

    private fun ejecutarToggleEnPantalla(etiquetaObjetivo: String, encender: Boolean): Boolean {
        val raiz = rootInActiveWindow ?: return false
        val objetivoNorm = normalizar(etiquetaObjetivo)
        val switches = mutableListOf<AccessibilityNodeInfo>()

        fun buscarSwitches(nodo: AccessibilityNodeInfo?, profundidad: Int) {
            if (nodo == null || profundidad > 35) return
            if (nodo.isVisibleToUser && nodo.isCheckable) {
                switches.add(nodo)
            }
            for (i in 0 until nodo.childCount) {
                buscarSwitches(nodo.getChild(i), profundidad + 1)
            }
        }

        buscarSwitches(raiz, 0)
        val candidato = switches.firstOrNull { sw ->
            val textoProp = normalizar("${sw.text ?: ""} ${sw.contentDescription ?: ""}")
            val textoPadre = normalizar("${sw.parent?.text ?: ""} ${sw.parent?.contentDescription ?: ""}")
            objetivoNorm in textoProp || objetivoNorm in textoPadre
        } ?: switches.firstOrNull() ?: return false

        if (candidato.isChecked == encender) return true
        return pulsarNodoOContenedor(candidato)
    }

    private fun buscarYPulsarBoton(raiz: AccessibilityNodeInfo, etiquetasNorm: List<String>): Boolean {
        var encontrado: AccessibilityNodeInfo? = null

        fun recorrer(nodo: AccessibilityNodeInfo?, profundidad: Int) {
            if (nodo == null || profundidad > 40 || encontrado != null) return
            if (nodo.isVisibleToUser && nodo.isEnabled) {
                val texto = normalizar(nodo.text?.toString().orEmpty())
                val desc = normalizar(nodo.contentDescription?.toString().orEmpty())
                if (etiquetasNorm.any { it == texto || it == desc || (it.length >= 5 && (it in texto || it in desc)) }) {
                    encontrado = nodo
                    return
                }
            }
            for (i in 0 until nodo.childCount) {
                recorrer(nodo.getChild(i), profundidad + 1)
            }
        }

        recorrer(raiz, 0)
        val nodo = encontrado ?: return false
        return pulsarNodoOContenedor(nodo)
    }

    private fun buscarYPulsarBotonDialogo(raiz: AccessibilityNodeInfo, etiquetasNorm: List<String>): Boolean {
        var encontrado: AccessibilityNodeInfo? = null

        fun recorrer(nodo: AccessibilityNodeInfo?, profundidad: Int) {
            if (nodo == null || profundidad > 30 || encontrado != null) return
            if (nodo.isVisibleToUser && nodo.isEnabled && nodo.isClickable) {
                val texto = normalizar(nodo.text?.toString().orEmpty())
                val desc = normalizar(nodo.contentDescription?.toString().orEmpty())
                if (etiquetasNorm.any { it == texto || it == desc }) {
                    encontrado = nodo
                    return
                }
            }
            for (i in 0 until nodo.childCount) {
                recorrer(nodo.getChild(i), profundidad + 1)
            }
        }

        recorrer(raiz, 0)
        return encontrado?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    private fun pulsarNodoOContenedor(nodo: AccessibilityNodeInfo): Boolean {
        var actual: AccessibilityNodeInfo? = nodo
        repeat(5) {
            val n = actual ?: return false
            if (n.isClickable && n.isEnabled) {
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            actual = n.parent
        }
        return false
    }
}
