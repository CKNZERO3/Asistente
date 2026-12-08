package com.miasistente.app.comandos

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.provider.Settings
import android.util.Log
import com.miasistente.app.accesibilidad.IrisAccessibilityService
import com.miasistente.app.data.Ajustes
import com.miasistente.app.data.InteligenciaConfig
import com.miasistente.app.data.ModoEjecucionLocal
import com.miasistente.app.data.PerfilUsuario
import com.miasistente.app.data.ProveedorIA
import com.miasistente.app.memoria.MemoriaLocal
import com.miasistente.app.ui.ChatAttachment
import kotlinx.coroutines.CancellationException

class ProcesadorComandos(context: Context) {

    private val appContext = context.applicationContext
    private val parser = IntentParser()
    private val local = EjecutorLocal(appContext)
    private val gemini = GeminiClient()
    private val clienteProveedores = ClienteProveedoresIA()
    private val habilidades = HabilidadesLocales()
    private val clima = ClimaOpenMeteo()
    private val buscadorWeb = BuscadorWebLocal()
    private val generadorDocs = GeneradorDocumentosLocal(appContext)
    private val modeloLocal = ModeloLocal(context)
    private val ajustes = Ajustes(appContext)
    private val perfil = PerfilUsuario(appContext)
    private val notas = GestorNotas(appContext)
    private val memoria = MemoriaLocal.get(appContext)
    private val inteligencia = InteligenciaConfig(appContext)
    private val despachador = DespachadorUtilidades(parser, local, notas, memoria, clima, buscadorWeb)
    private val hybridRouter = HybridIntentRouter(
        localEngine = object : HybridIntentRouter.LocalOneTokenEngine {
            override val isLoaded: Boolean
                get() = modeloLocal.estaCargadoEnMemoria()

            override suspend fun inferSingleToken(prompt: String): String =
                modeloLocal.inferirDosTokens(prompt)
        }
    )

    fun limpiarHistorialChat() {
        gemini.limpiarHistorial()
        HistorialTurnosRouter.limpiar()
    }

    suspend fun procesar(
        texto: String,
        palabraClave: String = ajustes.palabraClave
    ): ResultadoComando {
        val comando = quitarPalabraClave(texto, palabraClave)
        if (comando.isBlank()) {
            return ResultadoComando(false, "No escuché ningún comando.")
        }

        if (patronLeerPantalla.containsMatchIn(normalizar(comando))) {
            return leerPantalla().also { registrarSiRespuestaUtil(it) }
        }

        if (patronCalendario.containsMatchIn(normalizar(comando))) {
            return abrirCalendario()
        }

        return try {
            ComandosMemoria.interpretar(comando)?.let { accion ->
                responderMemoria(accion)?.let { return it }
            }

            ExtractorNota.analizar(comando)?.let { peticion ->
                return notas.guardar(peticion).also {
                    if (it.exito) HistorialTurnosRouter.registrarTurno(comando, it.mensaje)
                }
            }

            // Nivel 0 multi-orden: si encadena varias acciones locales deterministas, las ejecuta en orden
            val segmentos = parser.dividirOrdenesEncadenadas(comando)
            if (segmentos.size > 1) {
                val mensajes = mutableListOf<String>()
                val adjuntos = mutableListOf<ChatAttachment>()
                var algunoExito = false
                for (seg in segmentos) {
                    val resSeg = procesarOrdenSimple(seg)
                    if (resSeg.exito) algunoExito = true
                    if (resSeg.mensaje.isNotBlank()) mensajes.add(resSeg.mensaje)
                    if (resSeg.adjuntos.isNotEmpty()) adjuntos.addAll(resSeg.adjuntos)
                }
                return ResultadoComando(
                    exito = algunoExito,
                    mensaje = mensajes.joinToString(" "),
                    adjuntos = adjuntos
                ).also { registrarSiRespuestaUtil(it) }
            }

            procesarOrdenSimple(comando)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResultadoComando(false, "No pude completar esa acción.")
        }
    }

    private suspend fun procesarOrdenSimple(comando: String): ResultadoComando {
        // Nivel 0: comandos deterministas instantáneos (0 ms, 0 tokens)
        return when (val intencion = parser.parsear(comando)) {
            is Intencion.CrearNota -> notas.guardar(
                ExtractorNota.analizar(comando)
                    ?: PeticionGuardar(ExtractorNota.limpiar(intencion.contenido), DestinoNota.SinEspecificar)
            ).also {
                if (it.exito) HistorialTurnosRouter.registrarTurno(comando, it.mensaje)
            }
            is Intencion.AbrirAplicacion -> local.ejecutar(intencion).also {
                if (it.exito) {
                    memoria.registrarHabito(CONTEXTO_APPS, normalizar(intencion.nombreApp))
                    HistorialTurnosRouter.registrarTurno(comando, it.mensaje)
                }
            }
            is Intencion.ConsultaIA -> {
                habilidades.responder(intencion.pregunta)?.let {
                    return ResultadoComando(true, it)
                }
                habilidades.peticionClima(intencion.pregunta)?.let {
                    return consultarClima(it)
                }
                IrisModelSelector.detectarPeticionDocumento(intencion.pregunta)?.let { petDoc ->
                    return generarDocumentoConIA(petDoc)
                }

                // Nivel 1: enrutador de utilidades local con historial de turnos
                if (
                    modeloLocal.disponible() &&
                    inteligencia.modoEjecucionLocal != ModoEjecucionLocal.SOLO_NUBE &&
                    patronAccionSistema.containsMatchIn(normalizar(comando))
                ) {
                    val contexto = memoria.construirContextoUsuario(comando, perfil.nombre)
                    val promptTools = RegistroUtilidades.generarPromptCompactoLocal(
                        contextoUsuario = contexto,
                        historialTurnos = HistorialTurnosRouter.obtenerRecientes()
                    )
                    val salidaJson = modeloLocal.generar(promptTools, comando).getOrDefault("")
                    val llamadas = RegistroUtilidades.parsearLlamadasLocales(salidaJson)
                    val despacho = despachador.despachar(comando, llamadas)

                    if (despacho.manejadoLocalmente && despacho.resultado != null) {
                        return despacho.resultado.also { registrarSiRespuestaUtil(it) }
                    }
                    val consultaFinal = despacho.escalarANubePrompt ?: intencion.pregunta
                    val esComplejaEscalada = hybridRouter.isComplexQuery(consultaFinal)
                    return responderConsulta(consultaFinal, esComplejaEscalada)
                        .also { registrarSiRespuestaUtil(it) }
                }

                val esCompleja = hybridRouter.isComplexQuery(intencion.pregunta)
                responderConsulta(intencion.pregunta, esCompleja).also {
                    registrarSiRespuestaUtil(it)
                }
            }
            else -> local.ejecutar(intencion).also {
                if (it.exito) HistorialTurnosRouter.registrarTurno(comando, it.mensaje)
                registrarSiRespuestaUtil(it)
            }
        }
    }

    private suspend fun generarDocumentoConIA(peticion: PeticionDocumento): ResultadoComando {
        val promptRedaccion =
            "Redacta únicamente el contenido limpio y bien estructurado para un documento titulado " +
                "«${peticion.titulo}» sobre: ${peticion.tema}. " +
                "No incluyas saludos ni comentarios previos o posteriores, solo el cuerpo del documento."

        val resTexto = responderConsulta(promptRedaccion, esCompleja = true)
        if (!resTexto.exito) return resTexto

        val cuerpoLimpio = resTexto.mensaje.removePrefix(AVISO_SIN_NUBE).trim()
        return generadorDocs.generar(peticion.titulo, cuerpoLimpio, peticion.formato).fold(
            onSuccess = { adjunto ->
                ResultadoComando(
                    exito = true,
                    mensaje = "Aquí tienes tu documento ${adjunto.name}.",
                    adjuntos = listOf(adjunto)
                ).also { registrarSiRespuestaUtil(it) }
            },
            onFailure = { err ->
                ResultadoComando(false, err.message ?: "No pude generar el archivo ${peticion.formato}.")
            }
        )
    }

    suspend fun guardarAdjuntos(texto: String, adjuntos: List<AdjuntoNota>): ResultadoComando? {
        if (adjuntos.isEmpty()) return null
        val comando = quitarPalabraClave(texto, ajustes.palabraClave)
        val peticion = ExtractorNota.analizar(comando) ?: return null
        return notas.guardar(peticion, adjuntos)
    }

    private suspend fun responderMemoria(accion: AccionMemoria): ResultadoComando? = when (accion) {
        AccionMemoria.NoSeGuardo -> notas.reintentarUltima()
        is AccionMemoria.Recordar -> {
            memoria.recordar(accion.hecho)
            ResultadoComando(true, "Entendido, lo recordaré: ${accion.hecho}")
        }
        is AccionMemoria.Consultar -> {
            val encontrados = if (accion.tema == null) memoria.hechos() else memoria.buscar(accion.tema)
            if (encontrados.isEmpty()) {
                ResultadoComando(
                    true,
                    if (accion.tema == null) "Todavía no me has pedido que recuerde nada. Dime «recuerda que…» o importa un archivo de memoria."
                    else "No tengo nada guardado sobre «${accion.tema}»."
                )
            } else {
                ResultadoComando(true, "Esto es lo que recuerdo:\n" + encontrados.joinToString("\n") { "• $it" })
            }
        }
    }

    private fun registrarSiRespuestaUtil(resultado: ResultadoComando) {
        if (resultado.exito && resultado.mensaje.isNotBlank()) {
            val limpio = resultado.mensaje.removePrefix(AVISO_SIN_NUBE).trim()
            GestorNotas.registrarContenidoGenerado(limpio)
        }
    }

    private suspend fun systemPromptLocal(consulta: String): String {
        val nombreUsuario = perfil.nombre.ifBlank {
            appContext.getSharedPreferences("iris_prefs", Context.MODE_PRIVATE)
                .getString("user_name", null)
        }
        val contexto = memoria.construirContextoUsuario(consulta, nombreUsuario)
        val instrucciones = inteligencia.construirBloqueInstrucciones()
        return construirInstruccionLocal(contexto, instrucciones)
    }

    private val patronLeerPantalla =
        Regex("""\b(?:lee|leer|leeme|lea)\b.*\b(?:pantalla|pagina|web|sitio|contenido)\b""")

    private val patronCalendario =
        Regex("""^(?:abre|abrir|muestra|ver|consulta|revisa)\s+(?:el\s+|mi\s+)?(?:calendario|agenda)$""")

    private fun abrirCalendario(): ResultadoComando {
        if (!inteligencia.conectorCalendario) {
            return ResultadoComando(
                false,
                "El conector de Calendario está desactivado en Configuración → Inteligencia personalizada."
            )
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            ResultadoComando(true, "Abriendo tu calendario.")
        } catch (_: Exception) {
            ResultadoComando(false, "No encontré una aplicación de calendario disponible.")
        }
    }

    private fun quitarPalabraClave(texto: String, palabra: String): String {
        val original = texto.trim()
        val norm = normalizar(original)
        val p = normalizar(palabra)
        if (p.isEmpty()) return original

        val m = Regex(
            """^(?:(?:oye|hey|ok|mira)\s+)?${Regex.escape(p)}\b[\s,.:;!?-]*"""
        ).find(norm) ?: return original

        return (if (original.length == norm.length) original else norm).substring(m.value.length)
    }

    private suspend fun leerPantalla(): ResultadoComando {
        if (!IrisAccessibilityService.estaActivo()) {
            try {
                appContext.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
            return ResultadoComando(
                false,
                "Activa el servicio de accesibilidad de Iris para poder leer la pantalla."
            )
        }

        val texto = IrisAccessibilityService.textoVisible()?.take(8_000)
            ?: return ResultadoComando(false, "No encontré texto visible en la pantalla.")

        return consultarIris(
            "Este es el texto visible en la pantalla del usuario. " +
                "Léelo y resúmelo en español de forma breve y clara:\n\n$texto"
        )
    }

    private suspend fun responderConsulta(
        pregunta: String,
        esCompleja: Boolean = false
    ): ResultadoComando {
        habilidades.responder(pregunta)?.let { return ResultadoComando(true, it) }
        habilidades.peticionClima(pregunta)?.let { return consultarClima(it) }

        val seleccion = IrisModelSelector.seleccionar(pregunta)
        val complejoFinal = esCompleja || seleccion.categoria == CategoriaTarea.COMPLEJA
        val tiempoReal = IrisModelSelector.requiereTiempoReal(pregunta)

        if (tiempoReal && !inteligencia.conectorBusquedaWeb) {
            return ResultadoComando(
                false,
                "El conector de Búsqueda Web en tiempo real está desactivado en Configuración → Inteligencia personalizada."
            )
        }

        val proveedor = inteligencia.proveedorActivo
        if (proveedor == ProveedorIA.SOLO_LOCAL) {
            if (!modeloLocal.disponible()) {
                return ResultadoComando(
                    false,
                    "Tienes activo el modo «Solo Modelo Local», pero aún no has importado un archivo .litertlm."
                )
            }
            if (tiempoReal && Conectividad.hayInternet(appContext)) {
                val web = buscadorWeb.buscar(pregunta)
                if (web.items.isNotEmpty()) {
                    val promptConWeb =
                        "Pregunta del usuario: $pregunta\n\nResultados web actuales verificados:\n${web.comoContextoParaIa()}\n\nResponde en español usando estos datos:"
                    return modeloLocal.generar(systemPromptLocal(pregunta), promptConWeb).fold(
                        onSuccess = { ResultadoComando(true, it) },
                        onFailure = { ResultadoComando(true, web.comoRespuestaFormateada()) }
                    )
                }
            }
            return modeloLocal.generar(systemPromptLocal(pregunta), pregunta).fold(
                onSuccess = { ResultadoComando(true, it) },
                onFailure = { ResultadoComando(false, "El modelo local no pudo generar una respuesta.") }
            )
        }

        if (tiempoReal && !Conectividad.hayInternet(appContext)) {
            return ResultadoComando(
                false,
                "Para darte datos actuales (noticias, resultados, precios…) necesito conexión a internet."
            )
        }

        val recuerdosRelevantes = if (!tiempoReal) memoria.buscar(pregunta, limite = 3) else emptyList()
        val modoLocal = inteligencia.modoEjecucionLocal
        val usarLocalPrimero = modeloLocal.disponible() && !tiempoReal && when (modoLocal) {
            ModoEjecucionLocal.PRIORIZAR_LOCAL -> true
            ModoEjecucionLocal.SOLO_NUBE -> false
            ModoEjecucionLocal.HIBRIDO -> (!complejoFinal && seleccion.categoria == CategoriaTarea.LIGERA) ||
                (!Conectividad.hayInternet(appContext) && recuerdosRelevantes.isNotEmpty())
        }

        if (usarLocalPrimero) {
            modeloLocal.generar(systemPromptLocal(pregunta), pregunta)
                .onSuccess { return ResultadoComando(true, it) }
        }

        val resultadoNube = consultarIris(
            pregunta = pregunta,
            intentarLocalSiFalla = !usarLocalPrimero && !tiempoReal,
            esCompleja = complejoFinal
        )

        if (!resultadoNube.exito && tiempoReal && Conectividad.hayInternet(appContext)) {
            val webRespaldo = buscadorWeb.buscar(pregunta)
            if (webRespaldo.items.isNotEmpty()) {
                return ResultadoComando(true, webRespaldo.comoRespuestaFormateada())
            }
        }
        return resultadoNube
    }

    suspend fun resumirArchivo(
        nombre: String,
        lectura: LecturaArchivo,
        instruccionUsuario: String? = null
    ): ResultadoComando {
        val contenido = when (lectura) {
            is LecturaArchivo.Rechazado -> return ResultadoComando(false, lectura.motivo)
            is LecturaArchivo.Texto -> lectura.contenido.trim()
        }
        if (contenido.isEmpty()) return ResultadoComando(false, "«$nombre» está vacío.")
        if (contenido.length > PoliticaArchivos.MAX_CARACTERES_NUBE) {
            return ResultadoComando(
                false,
                "«$nombre» es demasiado largo para resumirlo (límite: ${PoliticaArchivos.MAX_CARACTERES_NUBE} caracteres)."
            )
        }

        val indicacion = instruccionUsuario?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Resume en español, de forma breve y clara, el siguiente archivo"
        val peticion = "$indicacion («$nombre»):\n\n$contenido"

        val cabeEnLocal = contenido.length <= PoliticaArchivos.MAX_CARACTERES_LOCAL && modeloLocal.disponible()
        if (cabeEnLocal && inteligencia.modoEjecucionLocal != ModoEjecucionLocal.SOLO_NUBE) {
            modeloLocal.generar(systemPromptLocal(indicacion), peticion)
                .onSuccess {
                    val res = ResultadoComando(true, it)
                    registrarSiRespuestaUtil(res)
                    return res
                }
        }
        return consultarIris(peticion, intentarLocalSiFalla = !cabeEnLocal)
            .also { registrarSiRespuestaUtil(it) }
    }

    private suspend fun consultarClima(peticion: PeticionClima): ResultadoComando {
        val ciudad = peticion.ciudad ?: return ResultadoComando(
            false,
            "¿De qué ciudad quieres saber el clima? Por ejemplo: «clima en Caracas»."
        )
        if (!Conectividad.hayInternet(appContext)) {
            return ResultadoComando(false, "Para consultar el clima necesito conexión a internet.")
        }
        return try {
            val datos = clima.consultar(ciudad)
            if (datos == null) {
                ResultadoComando(false, "No encontré una ciudad llamada «$ciudad».")
            } else {
                ResultadoComando(true, ClimaTexto.resumen(datos))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResultadoComando(false, "No pude consultar el clima ahora mismo. Inténtalo de nuevo.")
        }
    }

    /**
     * Consulta a la nube y, si toda la cadena falla (sin red, tiempo agotado o cuota agotada), responde
     * en silencio con el modelo local cuando [intentarLocalSiFalla] lo permite. Los detalles técnicos
     * de cualquier error van solo a Logcat, nunca al chat.
     */
    private suspend fun consultarIris(
        pregunta: String,
        intentarLocalSiFalla: Boolean = true,
        esCompleja: Boolean = false
    ): ResultadoComando {
        val proveedor = inteligencia.proveedorActivo
        val instruccionesExtra = inteligencia.construirBloqueInstrucciones()
        val permitirWeb = inteligencia.conectorBusquedaWeb

        // Si el usuario eligió un servidor local como Ollama, puede funcionar sin salida WAN
        if (proveedor == ProveedorIA.OLLAMA_LOCAL) {
            val resOllama = clienteProveedores.consultar(
                proveedor = proveedor,
                endpoint = inteligencia.endpointProveedor(proveedor),
                modelo = inteligencia.modeloProveedor(proveedor),
                apiKey = inteligencia.obtenerApiKey(proveedor),
                pregunta = pregunta,
                instruccionesExtra = instruccionesExtra,
                permitirBusquedaWeb = false
            )
            resOllama.onSuccess { return ResultadoComando(true, it) }
            Log.e(TAG, "Ollama local: ${resOllama.exceptionOrNull()?.message?.take(240)}")
            if (intentarLocalSiFalla && modeloLocal.disponible()) {
                modeloLocal.generar(systemPromptLocal(pregunta), pregunta)
                    .onSuccess { return ResultadoComando(true, it) }
            }
            return ResultadoComando(false, "No pude conectar con tu servidor Ollama local.")
        }

        if (!Conectividad.hayInternet(appContext)) {
            if (intentarLocalSiFalla && modeloLocal.disponible()) {
                modeloLocal.generar(systemPromptLocal(pregunta), pregunta)
                    .onSuccess { return ResultadoComando(true, it) }
            }
            return ResultadoComando(false, "Ahora mismo no tengo conexión a internet.")
        }

        if (proveedor == ProveedorIA.GEMINI_DIRECTO || proveedor == ProveedorIA.OPENAI_COMPATIBLE) {
            val resExterno = clienteProveedores.consultar(
                proveedor = proveedor,
                endpoint = inteligencia.endpointProveedor(proveedor),
                modelo = inteligencia.modeloProveedor(proveedor),
                apiKey = inteligencia.obtenerApiKey(proveedor),
                pregunta = pregunta,
                instruccionesExtra = instruccionesExtra,
                permitirBusquedaWeb = permitirWeb
            )
            resExterno.onSuccess { return ResultadoComando(true, it) }
            resExterno.exceptionOrNull()?.let { registrarErrorNube(it) }
            if (intentarLocalSiFalla && modeloLocal.disponible()) {
                modeloLocal.generar(systemPromptLocal(pregunta), pregunta)
                    .onSuccess { return ResultadoComando(true, it) }
            }
            return ResultadoComando(
                false,
                mensajeAmigable(resExterno.exceptionOrNull() ?: IllegalStateException("Error en proveedor externo"))
            )
        }

        // Iris Cloud: UNA petición al Worker; Gemini Decision 1 elige el modelo en el borde
        // ("auto"), salvo que el usuario haya fijado a mano un modelo activo.
        val modeloNube = inteligencia.modeloProveedor(ProveedorIA.IRIS_NUBE)

        return gemini.preguntar(
            pregunta = pregunta,
            modeloSolicitado = modeloNube,
            instruccionesExtra = instruccionesExtra,
            permitirBusquedaWeb = permitirWeb,
            esCompleja = esCompleja
        ).fold(
            onSuccess = { ResultadoComando(true, it) },
            onFailure = { errorNube ->
                registrarErrorNube(errorNube)
                if (intentarLocalSiFalla && modeloLocal.disponible()) {
                    modeloLocal.generar(systemPromptLocal(pregunta), pregunta)
                        .onSuccess { return ResultadoComando(true, it) }
                }
                ResultadoComando(false, mensajeAmigable(errorNube))
            }
        )
    }

    /** Mensaje para el chat: nunca incluye códigos HTTP ni detalles del proveedor (van a Logcat). */
    private fun mensajeAmigable(error: Throwable): String = mensajeBase(error)

    private fun registrarErrorNube(error: Throwable) {
        if (error is HttpException) {
            val detalle = error.message.orEmpty().replace('\n', ' ').take(240)
            Log.e(TAG, "Error de la nube: HTTP ${error.codigo} · ${error.modelo} · $detalle")
        } else {
            Log.e(TAG, "Error de la nube: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(240)}")
        }
    }

    private fun mensajeBase(error: Throwable): String = when {
        error is HttpException && error.codigo == 429 ->
            "Estoy atendiendo muchas consultas en este momento. Inténtalo de nuevo en unos segundos."
        error is HttpException && error.codigo in 401..403 ->
            "No tengo autorización para completar la consulta. Revisa tu API Key en Inteligencia personalizada."
        error is HttpException && error.codigo == 404 ->
            "El servicio de inteligencia no encontró el modelo o ruta configurada."
        error is HttpException && error.codigo >= 500 ->
            "Tuve un problema temporal al preparar la respuesta. Inténtalo de nuevo."
        error is java.io.IOException && error.message?.contains("texto utilizable") == true ->
            "No pude preparar una respuesta esta vez. ¿Puedes intentarlo de otra manera?"
        else ->
            "No pude completar la consulta. Inténtalo de nuevo."
    }

    private companion object {
        const val TAG = "IrisProcesador"
        const val CONTEXTO_APPS = "app_abierta"

        // Ya no se antepone a ninguna respuesta (el respaldo local es silencioso). Se conserva solo para
        // limpiar textos guardados con versiones anteriores.
        const val AVISO_SIN_NUBE =
            "No pude consultar a la nube; esta respuesta viene de mi modelo local y puede tener errores.\n\n"
        val patronAccionSistema = Regex(
            """\b(brillo|volumen|wifi|bluetooth|linterna|no molestar|bateria|alarma|temporizador|cronometro|llama|llamar|navegar|como llegar|pdf|documento|archivo|busca en internet|busca en la web|cierra|cerrar|forzar|envia|enviar|manda|mandar|redacta|redactar|escribe|escribir|whatsapp|telegram|gmail|correo|instagram|facebook|apaga|apagar|enciende|encender|cancela|cancelar|deten|detener|pausa|pausar|reanuda|reanudar|apagala|apagalo|cierrala|cierralo|enciendela|enciendelo|detenla|detenlo|cancelala|cancelalo|enviala|envialo)\b"""
        )
    }
}
