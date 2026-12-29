package com.miasistente.app.backup

import org.json.JSONArray
import org.json.JSONObject

data class CuadernoBackup(
    val id: Long,
    val titulo: String,
    val tituloNorm: String,
    val cuerpo: String,
    val papel: String,
    val fondo: String,
    val fijado: Int,
    val bloqueado: Int,
    val creado: Long,
    val actualizado: Long
)

data class EntradaBackup(
    val id: Long,
    val cuadernoId: Long,
    val tipo: String,
    val texto: String,
    val uri: String?,
    val mime: String?,
    val nombre: String?,
    val creado: Long
)

data class MemoriaBackup(
    val id: Long,
    val tipo: String,
    val valor: String,
    val creado: Long
)

data class HabitoBackup(
    val contexto: String,
    val opcion: String,
    val peso: Double,
    val usos: Int,
    val actualizado: Long
)

data class IrisBackupDbSnapshot(
    val schemaVersion: Int,
    val cuadernos: List<CuadernoBackup>,
    val entradas: List<EntradaBackup>,
    val memoria: List<MemoriaBackup>,
    val habitos: List<HabitoBackup>
)

sealed interface PrefValue {
    data class Bool(val value: Boolean) : PrefValue
    data class IntVal(val value: Int) : PrefValue
    data class LongVal(val value: Long) : PrefValue
    data class FloatVal(val value: Float) : PrefValue
    data class Str(val value: String) : PrefValue
    data class StrSet(val values: Set<String>) : PrefValue
}

data class IrisBackupPayload(
    val db: IrisBackupDbSnapshot,
    val prefs: Map<String, Map<String, PrefValue>>,
    val exportedAtMs: Long,
    val appVersion: String
)

object IrisBackupCodec {

    private const val PAYLOAD_VERSION = 1

    fun encode(payload: IrisBackupPayload): ByteArray {
        val root = JSONObject().apply {
            put("payloadVersion", PAYLOAD_VERSION)
            put("exportedAtMs", payload.exportedAtMs)
            put("appVersion", payload.appVersion)
            put("schemaVersion", payload.db.schemaVersion)
            put("cuadernos", JSONArray().apply {
                payload.db.cuadernos.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("titulo", c.titulo)
                        put("titulo_norm", c.tituloNorm)
                        put("cuerpo", c.cuerpo)
                        put("papel", c.papel)
                        put("fondo", c.fondo)
                        put("fijado", c.fijado)
                        put("bloqueado", c.bloqueado)
                        put("creado", c.creado)
                        put("actualizado", c.actualizado)
                    })
                }
            })
            put("entradas", JSONArray().apply {
                payload.db.entradas.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id)
                        put("cuaderno_id", e.cuadernoId)
                        put("tipo", e.tipo)
                        put("texto", e.texto)
                        put("uri", e.uri ?: JSONObject.NULL)
                        put("mime", e.mime ?: JSONObject.NULL)
                        put("nombre", e.nombre ?: JSONObject.NULL)
                        put("creado", e.creado)
                    })
                }
            })
            put("memoria", JSONArray().apply {
                payload.db.memoria.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id)
                        put("tipo", m.tipo)
                        put("valor", m.valor)
                        put("creado", m.creado)
                    })
                }
            })
            put("habitos", JSONArray().apply {
                payload.db.habitos.forEach { h ->
                    put(JSONObject().apply {
                        put("contexto", h.contexto)
                        put("opcion", h.opcion)
                        put("peso", h.peso)
                        put("usos", h.usos)
                        put("actualizado", h.actualizado)
                    })
                }
            })
            put("prefs", JSONObject().apply {
                payload.prefs.forEach { (fileName, entries) ->
                    val prefObj = JSONObject()
                    entries.forEach { (k, v) -> prefObj.put(k, encodePref(v)) }
                    put(fileName, prefObj)
                }
            })
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): IrisBackupPayload {
        val root = JSONObject(String(bytes, Charsets.UTF_8))
        val pVer = root.optInt("payloadVersion", -1)
        require(pVer == PAYLOAD_VERSION) { "Formato de datos interno no compatible (v$pVer)." }

        val cuadernosArr = root.optJSONArray("cuadernos") ?: JSONArray()
        val cuadernos = List(cuadernosArr.length()) { i ->
            val o = cuadernosArr.getJSONObject(i)
            CuadernoBackup(
                id = o.getLong("id"),
                titulo = o.getString("titulo"),
                tituloNorm = o.optString("titulo_norm", ""),
                cuerpo = o.optString("cuerpo", ""),
                papel = o.optString("papel", "Líneas"),
                fondo = o.optString("fondo", "Ninguno"),
                fijado = o.optInt("fijado", 0),
                bloqueado = o.optInt("bloqueado", 0),
                creado = o.getLong("creado"),
                actualizado = o.getLong("actualizado")
            )
        }

        val entradasArr = root.optJSONArray("entradas") ?: JSONArray()
        val entradas = List(entradasArr.length()) { i ->
            val o = entradasArr.getJSONObject(i)
            EntradaBackup(
                id = o.getLong("id"),
                cuadernoId = o.getLong("cuaderno_id"),
                tipo = o.getString("tipo"),
                texto = o.optString("texto", ""),
                uri = o.optNullableString("uri"),
                mime = o.optNullableString("mime"),
                nombre = o.optNullableString("nombre"),
                creado = o.getLong("creado")
            )
        }

        val memoriaArr = root.optJSONArray("memoria") ?: JSONArray()
        val memoria = List(memoriaArr.length()) { i ->
            val o = memoriaArr.getJSONObject(i)
            MemoriaBackup(
                id = o.getLong("id"),
                tipo = o.getString("tipo"),
                valor = o.getString("valor"),
                creado = o.getLong("creado")
            )
        }

        val habitosArr = root.optJSONArray("habitos") ?: JSONArray()
        val habitos = List(habitosArr.length()) { i ->
            val o = habitosArr.getJSONObject(i)
            HabitoBackup(
                contexto = o.getString("contexto"),
                opcion = o.getString("opcion"),
                peso = o.getDouble("peso"),
                usos = o.getInt("usos"),
                actualizado = o.getLong("actualizado")
            )
        }

        val prefsMap = linkedMapOf<String, Map<String, PrefValue>>()
        val prefsRoot = root.optJSONObject("prefs")
        if (prefsRoot != null) {
            val fileNames = prefsRoot.keys()
            while (fileNames.hasNext()) {
                val file = fileNames.next()
                val fileObj = prefsRoot.optJSONObject(file) ?: continue
                val entries = linkedMapOf<String, PrefValue>()
                val keys = fileObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val vObj = fileObj.optJSONObject(k) ?: continue
                    decodePref(vObj)?.let { entries[k] = it }
                }
                prefsMap[file] = entries
            }
        }

        return IrisBackupPayload(
            db = IrisBackupDbSnapshot(
                schemaVersion = root.optInt("schemaVersion", 2),
                cuadernos = cuadernos,
                entradas = entradas,
                memoria = memoria,
                habitos = habitos
            ),
            prefs = prefsMap,
            exportedAtMs = root.optLong("exportedAtMs", 0L),
            appVersion = root.optString("appVersion", "")
        )
    }

    private fun encodePref(value: PrefValue): JSONObject = JSONObject().apply {
        when (value) {
            is PrefValue.Bool -> { put("t", "b"); put("v", value.value) }
            is PrefValue.IntVal -> { put("t", "i"); put("v", value.value) }
            is PrefValue.LongVal -> { put("t", "l"); put("v", value.value) }
            is PrefValue.FloatVal -> { put("t", "f"); put("v", value.value.toString()) }
            is PrefValue.Str -> { put("t", "s"); put("v", value.value) }
            is PrefValue.StrSet -> {
                put("t", "ss")
                put("v", JSONArray().apply { value.values.forEach(::put) })
            }
        }
    }

    private fun decodePref(obj: JSONObject): PrefValue? = when (obj.optString("t")) {
        "b" -> PrefValue.Bool(obj.getBoolean("v"))
        "i" -> PrefValue.IntVal(obj.getInt("v"))
        "l" -> PrefValue.LongVal(obj.getLong("v"))
        "f" -> obj.getString("v").toFloatOrNull()?.let { PrefValue.FloatVal(it) }
        "s" -> PrefValue.Str(obj.getString("v"))
        "ss" -> {
            val arr = obj.getJSONArray("v")
            val set = LinkedHashSet<String>(arr.length())
            for (i in 0 until arr.length()) set.add(arr.getString(i))
            PrefValue.StrSet(set)
        }
        else -> null
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) getString(key) else null
}
