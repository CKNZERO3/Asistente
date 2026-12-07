package com.miasistente.app.comandos

import org.json.JSONArray
import org.json.JSONObject

data class ParametroUtilidad(
    val nombre: String,
    val tipo: String,
    val descripcion: String,
    val requerido: Boolean = true,
    val enumValores: List<String> = emptyList()
)

data class UtilidadIris(
    val nombre: String,
    val descripcion: String,
    val parametros: List<ParametroUtilidad>
)

data class LlamadaUtilidad(
    val tool: String,
    val args: Map<String, String>
)

/**
 * Catálogo central de utilidades (Tool-Calling híbrido) de Iris.
 * - Nivel 1 (Local): Prompt JSON compacto optimizado para Gemma 4 E2B-it / Gemma 3 int4
 *   con historial corto de turnos y herramienta de desambiguación activa.
 * - Nivel 2 (Nube): Esquema estándar functionDeclarations para Gemini API.
 */
object RegistroUtilidades {

    const val TOOL_SISTEMA = "sistema_control"
    const val TOOL_ALARMA = "alarma_temporizador"
    const val TOOL_NOTAS = "notas_listas"
    const val TOOL_APPS = "apps_navegacion"
    const val TOOL_MEMORIA = "memoria_usuario"
    const val TOOL_WEB = "consulta_web"
    const val TOOL_REDACTAR_EXTERNO = "redactar_externo"
    const val TOOL_PREGUNTAR_USUARIO = "preguntar_usuario"
    const val TOOL_DELEGAR_NUBE = "delegar_nube"
    const val TOOL_RESPONDER = "responder_directo"

    /** Parámetros de decodificación determinista exclusivos para el enrutador JSON local. */
    const val ROUTER_TEMPERATURE = 0.05f
    const val ROUTER_TOP_K = 5

    val catalogo: List<UtilidadIris> = listOf(
        UtilidadIris(
            nombre = TOOL_SISTEMA,
            descripcion = "Controla ajustes, multimedia o consulta estado del teléfono (linterna, wifi, bluetooth, no_molestar, brillo, volumen, multimedia, bateria, hora).",
            parametros = listOf(
                ParametroUtilidad(
                    "accion",
                    "STRING",
                    "Ajuste o subsistema a controlar",
                    enumValores = listOf(
                        "linterna",
                        "wifi",
                        "bluetooth",
                        "no_molestar",
                        "brillo",
                        "volumen",
                        "multimedia",
                        "bateria",
                        "hora"
                    )
                ),
                ParametroUtilidad(
                    "valor",
                    "STRING",
                    "Operación simétrica: encender, apagar, activar, desactivar, iniciar, detener, pausar, subir, bajar, silenciar, porcentaje (0-100) o consultar",
                    requerido = false
                )
            )
        ),
        UtilidadIris(
            nombre = TOOL_ALARMA,
            descripcion = "Configura o cancela/detiene una alarma o un temporizador.",
            parametros = listOf(
                ParametroUtilidad("tipo", "STRING", "Tipo de aviso", enumValores = listOf("alarma", "temporizador")),
                ParametroUtilidad(
                    "accion",
                    "STRING",
                    "Acción iniciadora o finalizadora",
                    requerido = false,
                    enumValores = listOf("configurar", "cancelar")
                ),
                ParametroUtilidad(
                    "valor",
                    "STRING",
                    "Hora HH:mm para alarma o minutos para temporizador (opcional si accion=cancelar)",
                    requerido = false
                ),
                ParametroUtilidad("etiqueta", "STRING", "Nombre o motivo opcional", requerido = false)
            )
        ),
        UtilidadIris(
            nombre = TOOL_NOTAS,
            descripcion = "Guarda o busca contenido limpio en los cuadernos internos de Iris o en app externa de notas.",
            parametros = listOf(
                ParametroUtilidad("accion", "STRING", "Operación", enumValores = listOf("guardar", "buscar")),
                ParametroUtilidad("contenido", "STRING", "Texto limpio a guardar o término a buscar"),
                ParametroUtilidad("destino", "STRING", "Nombre del cuaderno o 'externa' si pide Keep/Notas", requerido = false)
            )
        ),
        UtilidadIris(
            nombre = TOOL_APPS,
            descripcion = "Abre o cierra aplicaciones instaladas, inicia navegación GPS o realiza llamadas.",
            parametros = listOf(
                ParametroUtilidad(
                    "accion",
                    "STRING",
                    "Tipo de acción sobre app, ruta o llamada",
                    enumValores = listOf("abrir_app", "cerrar_app", "forzar_cierre", "navegar", "llamar")
                ),
                ParametroUtilidad("objetivo", "STRING", "Nombre de la app, dirección/lugar o contacto")
            )
        ),
        UtilidadIris(
            nombre = TOOL_REDACTAR_EXTERNO,
            descripcion = "Redacta, prellena o envía mensajes, correos o búsquedas en apps externas (WhatsApp, Telegram, Instagram, Facebook, VK, Gmail, Outlook, Chrome) o inyecta texto en la pantalla activa.",
            parametros = listOf(
                ParametroUtilidad(
                    "app",
                    "STRING",
                    "App destino (ej. WhatsApp, Telegram, Instagram, Facebook, VK, Gmail, Outlook, Chrome o 'pantalla' para el campo activo)"
                ),
                ParametroUtilidad(
                    "destinatario",
                    "STRING",
                    "Contacto, número telefónico, correo electrónico o URL destino",
                    requerido = false
                ),
                ParametroUtilidad("asunto", "STRING", "Asunto del correo electrónico si aplica", requerido = false),
                ParametroUtilidad("texto", "STRING", "Contenido limpio a escribir, enviar o buscar"),
                ParametroUtilidad(
                    "enviar",
                    "STRING",
                    "true si pide enviar/publicar inmediatamente en pantalla, false si solo debe redactar/prellenar",
                    requerido = false,
                    enumValores = listOf("true", "false")
                )
            )
        ),
        UtilidadIris(
            nombre = TOOL_MEMORIA,
            descripcion = "Guarda un dato personal del usuario o consulta recuerdos previos en memoria local.",
            parametros = listOf(
                ParametroUtilidad("accion", "STRING", "Operación de memoria", enumValores = listOf("recordar", "consultar")),
                ParametroUtilidad("dato", "STRING", "Hecho a memorizar o pregunta sobre recuerdos")
            )
        ),
        UtilidadIris(
            nombre = TOOL_WEB,
            descripcion = "Consulta clima actual o información en tiempo real de internet.",
            parametros = listOf(
                ParametroUtilidad("query", "STRING", "Consulta de búsqueda o ciudad para el clima")
            )
        ),
        UtilidadIris(
            nombre = TOOL_PREGUNTAR_USUARIO,
            descripcion = "Pide aclaración breve al usuario cuando exista ambigüedad real entre varias órdenes, pronombres sin antecedente claro o falte un dato obligatorio.",
            parametros = listOf(
                ParametroUtilidad("pregunta", "STRING", "Pregunta clara y directa para resolver la ambigüedad")
            )
        ),
        UtilidadIris(
            nombre = TOOL_DELEGAR_NUBE,
            descripcion = "Escala a Gemini en la nube cuando se pide generar imágenes, videos, audios o análisis profundo.",
            parametros = listOf(
                ParametroUtilidad("capacidad", "STRING", "Tipo de tarea pesada", enumValores = listOf("imagen", "video", "audio", "razonamiento")),
                ParametroUtilidad("prompt", "STRING", "Instrucción completa del usuario")
            )
        )
    )

    /**
     * Prompt compacto para que Gemma 4 E2B-it / Gemma 3 decida herramientas en JSON
     * con soporte de órdenes encadenadas, historial corto de 2-3 turnos y desambiguación.
     */
    fun generarPromptCompactoLocal(
        contextoUsuario: String = "",
        historialTurnos: List<String> = emptyList()
    ): String {
        val listaTools = catalogo.joinToString("\n") { tool ->
            val params = tool.parametros.joinToString(",") { p ->
                if (p.enumValores.isNotEmpty()) "${p.nombre}:(${p.enumValores.joinToString("|")})"
                else p.nombre
            }
            "- ${tool.nombre}{$params}: ${tool.descripcion}"
        }

        val bloqueHistorial = historialTurnos
            .takeLast(3)
            .filter { it.isNotBlank() }
            .takeIf { it.isNotEmpty() }
            ?.joinToString("\n") { "  * $it" }
            ?.let { "\nHistorial reciente (úsalos para resolver pronombres como 'apágala', 'ciérrala' o 'envíalo'):\n$it\n" }
            .orEmpty()

        val bloqueContexto = contextoUsuario.trim()
            .takeIf { it.isNotEmpty() }
            ?.let { "\nContexto usuario:\n$it\n" }
            .orEmpty()

        return """
Eres el enrutador de utilidades de Iris. Analiza la orden del usuario y responde ÚNICAMENTE con un arreglo JSON válido de llamadas.
Reglas obligatorias:
1. Si el usuario encadena varias órdenes en una sola frase, devuelve TODAS las llamadas en orden dentro del arreglo JSON.
2. Si usa un pronombre ("apágala", "ciérrala", "detenlo"), resuélvelo con el historial reciente; si no hay antecedente claro o hay ambigüedad real, usa "$TOOL_PREGUNTAR_USUARIO" en lugar de adivinar parámetros vacíos.
3. Si es solo charla general sin acciones ni herramientas, responde: [{"tool":"$TOOL_RESPONDER","args":{"texto":"tu respuesta breve en español"}}]

Herramientas disponibles:
$listaTools
$bloqueHistorial$bloqueContexto
Formato estricto de salida (sin razonamiento, sin markdown ni texto extra):
[{"tool":"nombre_tool","args":{"param":"valor"}}]
        """.trimIndent()
    }

    /**
     * Parsea de forma resiliente la respuesta de Gemma 4 E2B-it / Gemma 3 local.
     * Limpia trazas de razonamiento (`<channel|>`, `<thought>`), bloques ```json ... ```
     * y tolera objetos sueltos {...} o arreglos [...].
     */
    fun parsearLlamadasLocales(respuestaCruda: String): List<LlamadaUtilidad> {
        val sinCanal = if (respuestaCruda.contains("<channel|>")) {
            respuestaCruda.substringAfterLast("<channel|>")
        } else {
            respuestaCruda
        }

        val limpia = sinCanal
            .replace(Regex("""<thought>[\s\S]*?</thought>""", RegexOption.IGNORE_CASE), "")
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()

        if (limpia.isEmpty()) return emptyList()

        return try {
            val array = when {
                limpia.startsWith("[") -> JSONArray(limpia)
                limpia.startsWith("{") -> JSONArray().put(JSONObject(limpia))
                else -> {
                    val inicioArr = limpia.indexOf('[')
                    val finArr = limpia.lastIndexOf(']')
                    val inicioObj = limpia.indexOf('{')
                    val finObj = limpia.lastIndexOf('}')
                    when {
                        inicioArr >= 0 && finArr > inicioArr ->
                            JSONArray(limpia.substring(inicioArr, finArr + 1))
                        inicioObj >= 0 && finObj > inicioObj ->
                            JSONArray().put(JSONObject(limpia.substring(inicioObj, finObj + 1)))
                        else -> return emptyList()
                    }
                }
            }

            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val tool = obj.optString("tool").trim()
                    if (tool.isEmpty()) continue
                    val argsObj = obj.optJSONObject("args") ?: JSONObject()
                    val mapaArgs = mutableMapOf<String, String>()
                    val keys = argsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = argsObj.opt(k)?.toString()?.trim().orEmpty()
                        if (v.isNotEmpty() && v != "null") {
                            mapaArgs[k] = v
                        }
                    }
                    add(LlamadaUtilidad(tool = tool, args = mapaArgs))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Genera el objeto `functionDeclarations` compatible con la API REST de Gemini
     * para habilitar Function Calling nativo en consultas conectadas (Nivel 2).
     */
    fun generarFunctionDeclarationsGemini(): JSONArray {
        val declaraciones = JSONArray()
        for (utilidad in catalogo) {
            if (utilidad.nombre == TOOL_DELEGAR_NUBE || utilidad.nombre == TOOL_RESPONDER) continue

            val properties = JSONObject()
            val required = JSONArray()

            for (param in utilidad.parametros) {
                val propObj = JSONObject().apply {
                    put("type", param.tipo)
                    put("description", param.descripcion)
                    if (param.enumValores.isNotEmpty()) {
                        put("enum", JSONArray(param.enumValores))
                    }
                }
                properties.put(param.nombre, propObj)
                if (param.requerido) required.put(param.nombre)
            }

            val parameters = JSONObject().apply {
                put("type", "OBJECT")
                put("properties", properties)
                if (required.length() > 0) put("required", required)
            }

            declaraciones.put(
                JSONObject().apply {
                    put("name", utilidad.nombre)
                    put("description", utilidad.descripcion)
                    put("parameters", parameters)
                }
            )
        }
        return declaraciones
    }
}
