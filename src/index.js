// Límites de tamaño: acotan el coste máximo de cada petición.
const MAX_JSON_BYTES = 256 * 1024;
const MAX_AUDIO_BYTES = 4 * 1024 * 1024;
const MAX_TTS_CHARS = 2500;


const MODELO_DECISION = "gemini-decision-1";
const MODELO_AUTO = "auto";
const MODELO_BUSQUEDA = "gemini-2.5-flash-lite";

const MODELOS_GEMINI = new Set([
  MODELO_DECISION,
  "gemini-3.5-flash-lite",
  "gemini-3.1-flash-lite",
  "gemini-4-hydrogen",
  "gemini-3.8-flash",
  "gemini-3.6-flash",
  MODELO_BUSQUEDA,
  "gemma-4-26b-a4b-it",
  "gemma-4-31b-it"
]);

const MODELOS_AVANZADOS = new Set(["gemini-3.8-flash", "gemini-4-hydrogen", "gemini-3.6-flash"]);

const RUTA_GEMINI = /^\/v1beta\/models\/([a-z0-9.-]+):generateContent$/;
const RUTA_DECISIONS = "/v1beta/decisions";
const RUTA_AUDD = "/recognize";
const RUTA_TTS = "/tts";
const GOOGLE_BASE = "https://generativelanguage.googleapis.com/v1beta";
const CAMPOS_GEMINI = ["systemInstruction", "contents", "tools", "generationConfig"];

// Tiempos. El móvil espera como máximo 10 s de lectura por intento, así que el Worker responde
// siempre antes de ~9 s (decisión + cadena de modelos) y nunca deja la petición colgada.
const PRESUPUESTO_TOTAL_MS = 9000;
const TIMEOUT_DECISION_MS = 2500;
const TIMEOUT_DECISIONS_DIRECTA_MS = 6000;
const MIN_INTENTO_MS = 1500;
const MAX_CHARS_DECISION = 4000;
const UMBRAL_CONFIANZA_RUTA = 0.5;
const TTL_CACHE_SEGUNDOS = 300;

// Límites del paso directo a /v1beta/decisions.
const MAX_PREGUNTAS_DECISIONS = 20;
const MAX_CHARS_ENTRADA_DECISIONS = 8000;
const TIPOS_DECISION = new Set(["choice", "noul", "score"]);

// Cadenas de respaldo por ruta. Reglas:
//  - `busqueda: true` solo adjunta tools:[{google_search:{}}] y solo si el modelo es gemini-2.5-flash-lite.
//  - Los modelos "Gemini 3 y posteriores" NUNCA reciben `tools` (cuota 0/0 => HTTP 400 inmediato).
const CADENAS = {
  BUSQUEDA_ACTUAL: [
    { modelo: MODELO_BUSQUEDA, busqueda: true, timeoutMs: 6000 },
    { modelo: "gemini-3.5-flash-lite", timeoutMs: 4000 },
    { modelo: "gemini-3.1-flash-lite", timeoutMs: 3000 }
  ],
  RAZONAMIENTO_COMPLEJO: [
    { modelo: "gemini-3.8-flash", avanzado: true, timeoutMs: 6000 },
    { modelo: "gemini-4-hydrogen", avanzado: true, timeoutMs: 4500 },
    { modelo: "gemini-3.6-flash", avanzado: true, timeoutMs: 4500 },
    { modelo: "gemma-4-31b-it", timeoutMs: 4000 },
    { modelo: "gemini-3.5-flash-lite", timeoutMs: 3000 }
  ],
  CONVERSACION_GENERAL: [
    { modelo: "gemini-3.5-flash-lite", timeoutMs: 5000 },
    { modelo: "gemini-3.1-flash-lite", timeoutMs: 4000 },
    { modelo: "gemma-4-26b-a4b-it", timeoutMs: 4000 }
  ]
};

// Pregunta única que se hace a gemini-decision-1 (tipo "choice"; las claves van en minúsculas).
const PREGUNTA_RUTA = {
  ruta: {
    type: "choice",
    instructions:
      "Clasifica lo que necesita el usuario en su último mensaje para elegir el modelo de IA adecuado.",
    criteria: {
      busqueda_actual:
        "Necesita datos actuales o en tiempo real de internet: noticias, resultados deportivos, " +
        "precios o cotizaciones, clima, eventos o personas de actualidad.",
      razonamiento_complejo:
        "Programación, depuración, arquitectura de software, análisis profundo, comparativas " +
        "técnicas o problemas de varios pasos.",
      conversacion_general:
        "Preguntas generales, redacción, resúmenes, traducciones, saludos o charla casual."
    }
  }
};

const RUTAS_POR_ETIQUETA = new Map([
  ["busqueda_actual", "BUSQUEDA_ACTUAL"],
  ["razonamiento_complejo", "RAZONAMIENTO_COMPLEJO"],
  ["conversacion_general", "CONVERSACION_GENERAL"]
]);

function respuesta(estado, cuerpo, cabeceras) {
  return new Response(typeof cuerpo === "string" ? cuerpo : JSON.stringify(cuerpo), {
    status: estado,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...(cabeceras || {})
    }
  });
}

function error(estado, mensaje, cabeceras) {
  return respuesta(estado, { error: { message: mensaje } }, cabeceras);
}

function secreto(env, nombre) {
  const valor = env[nombre];
  return typeof valor === "string" ? valor.trim() : "";
}

function faltaSecreto(env, nombre) {
  const vistos = Object.keys(env).sort().join(", ") || "ninguna";
  console.error("Falta el secreto " + nombre + ". Variables vistas: " + vistos);
  return error(500, "Servicio no disponible");
}

function iguales(a, b) {
  const enc = new TextEncoder();
  const x = enc.encode(a);
  const y = enc.encode(b);
  let diff = x.length ^ y.length;
  const n = Math.max(x.length, y.length);
  for (let i = 0; i < n; i++) diff |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return diff === 0;
}

async function leerLimitado(request, maximo) {
  const declarado = Number(request.headers.get("Content-Length"));
  if (Number.isFinite(declarado) && declarado > maximo) return null;
  if (!request.body) return new Uint8Array(0);

  const lector = request.body.getReader();
  const partes = [];
  let total = 0;
  while (true) {
    const { done, value } = await lector.read();
    if (done) break;
    total += value.byteLength;
    if (total > maximo) {
      await lector.cancel();
      return null;
    }
    partes.push(value);
  }

  const todo = new Uint8Array(total);
  let pos = 0;
  for (const parte of partes) {
    todo.set(parte, pos);
    pos += parte.length;
  }
  return todo;
}

async function reconocerMusica(request, env) {
  const tipo = request.headers.get("Content-Type") || "";
  if (!tipo.toLowerCase().startsWith("multipart/form-data")) {
    return error(400, "Formato no válido");
  }

  const bytes = await leerLimitado(request, MAX_AUDIO_BYTES);
  if (bytes === null) return error(413, "Audio demasiado grande");

  let formulario;
  try {
    formulario = await new Response(bytes, { headers: { "Content-Type": tipo } }).formData();
  } catch {
    return error(400, "Formato no válido");
  }

  const archivo = formulario.get("file");
  if (!archivo || typeof archivo === "string") {
    return error(400, "Falta el archivo de audio");
  }

  const salida = new FormData();
  salida.set("api_token", secreto(env, "AUDD_API_TOKEN"));
  salida.set("return", "spotify,apple_music");
  salida.set("file", archivo, archivo.name || "audio.mp3");

  const audd = await fetch("https://api.audd.io/", { method: "POST", body: salida });
  return respuesta(audd.status, await audd.text());
}

async function sintetizarVozElevenLabs(request, env) {
  const bytes = await leerLimitado(request, MAX_JSON_BYTES);
  if (bytes === null) return error(413, "Petición demasiado grande");

  let entrada;
  try {
    entrada = JSON.parse(new TextDecoder().decode(bytes));
  } catch {
    return error(400, "JSON no válido");
  }

  if (!entrada || typeof entrada !== "object" || Array.isArray(entrada)) {
    return error(400, "JSON no válido");
  }

  const texto = typeof entrada.text === "string" ? entrada.text.trim().slice(0, MAX_TTS_CHARS) : "";
  if (!texto) {
    return error(400, "Falta el texto a sintetizar");
  }

  const voiceIdRaw = typeof entrada.voice_id === "string" ? entrada.voice_id.trim() : "";
  const voiceId = /^[a-zA-Z0-9_-]{8,64}$/.test(voiceIdRaw) ? voiceIdRaw : "pNInz6obpgDQGcFmaJgB";
  const modelId = typeof entrada.model_id === "string" && entrada.model_id.trim()
    ? entrada.model_id.trim()
    : "eleven_flash_v2_5";
  const outputFormatRaw = typeof entrada.output_format === "string" ? entrada.output_format.trim() : "";
  const outputFormat = /^[a-z0-9_]{4,24}$/.test(outputFormatRaw) ? outputFormatRaw : "pcm_24000";

  const payload = {
    text: texto,
    model_id: modelId,
    voice_settings: entrada.voice_settings && typeof entrada.voice_settings === "object"
      ? entrada.voice_settings
      : { stability: 0.5, similarity_boost: 0.75 }
  };

  const urlEleven = `https://api.elevenlabs.io/v1/text-to-speech/${voiceId}/stream?output_format=${outputFormat}`;
  const eleven = await fetch(urlEleven, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "Accept": "audio/pcm, audio/mpeg",
      "xi-api-key": secreto(env, "ELEVEN_API_KEY")
    },
    body: JSON.stringify(payload)
  });

  if (!eleven.ok) {
    const detalle = await eleven.text();
    return new Response(detalle, {
      status: eleven.status,
      headers: {
        "Content-Type": eleven.headers.get("Content-Type") || "application/json",
        "Cache-Control": "no-store"
      }
    });
  }

  return new Response(eleven.body, {
    status: 200,
    headers: {
      "Content-Type": eleven.headers.get("Content-Type") || "audio/pcm",
      "Cache-Control": "no-store"
    }
  });
}

// ---------------------------------------------------------------------------------------------
// Utilidades de Gemini
// ---------------------------------------------------------------------------------------------

function fetchConTimeout(url, opciones, ms) {
  return fetch(url, { ...opciones, signal: AbortSignal.timeout(Math.max(1, Math.floor(ms))) });
}

function esObjetoPlano(valor) {
  return valor !== null && typeof valor === "object" && !Array.isArray(valor);
}

function ultimoTextoUsuario(contents) {
  for (let i = contents.length - 1; i >= 0; i--) {
    const turno = contents[i];
    if (!esObjetoPlano(turno)) continue;
    if (turno.role && turno.role !== "user") continue;
    const partes = Array.isArray(turno.parts) ? turno.parts : [];
    const texto = partes
      .map((parte) => (esObjetoPlano(parte) && typeof parte.text === "string" ? parte.text : ""))
      .join("\n")
      .trim();
    if (texto) return texto;
  }
  return "";
}

function textoDeInstruccion(instruccion) {
  if (!esObjetoPlano(instruccion) || !Array.isArray(instruccion.parts)) return "";
  return instruccion.parts
    .map((parte) => (esObjetoPlano(parte) && typeof parte.text === "string" ? parte.text : ""))
    .join("\n")
    .trim();
}

// Gemma no admite `systemInstruction` de forma fiable en la API: se antepone al primer turno del usuario.
function fusionarInstruccionEnPrompt(cuerpo) {
  const instruccion = textoDeInstruccion(cuerpo.systemInstruction);
  delete cuerpo.systemInstruction;
  if (!instruccion) return cuerpo;

  const contents = cuerpo.contents.map((turno) => (esObjetoPlano(turno) ? { ...turno } : turno));
  const indice = contents.findIndex((turno) => esObjetoPlano(turno) && (!turno.role || turno.role === "user"));
  if (indice >= 0) {
    const partes = Array.isArray(contents[indice].parts) ? [...contents[indice].parts] : [];
    partes.unshift({ text: "Instrucciones para el asistente:\n" + instruccion + "\n\n" });
    contents[indice] = { ...contents[indice], parts: partes };
  }
  cuerpo.contents = contents;
  return cuerpo;
}

// Construye el cuerpo definitivo para UN modelo concreto aplicando la regla estricta de `tools`.
function prepararCuerpo(base, candidato) {
  const cuerpo = { ...base };
  delete cuerpo.tools;

  // REGLA CRÍTICA: google_search SOLO con gemini-2.5-flash-lite. En "Gemini 3 y posteriores" la cuota
  // de búsqueda es 0/0 y enviarla produce HTTP 400 inmediato.
  if (candidato.busqueda === true && candidato.modelo === MODELO_BUSQUEDA) {
    cuerpo.tools = [{ google_search: {} }];
  }

  const config = esObjetoPlano(base.generationConfig) ? { ...base.generationConfig } : {};
  delete config.thinkingConfig; // El nivel de razonamiento admitido cambia según el modelo: se deja el valor por defecto.
  if (candidato.avanzado) {
    const actual = Number(config.maxOutputTokens);
    config.maxOutputTokens = Math.max(Number.isFinite(actual) ? actual : 0, 2048);
  }
  if (Object.keys(config).length > 0) cuerpo.generationConfig = config;
  else delete cuerpo.generationConfig;

  return candidato.modelo.startsWith("gemma-") ? fusionarInstruccionEnPrompt(cuerpo) : cuerpo;
}

async function llamarGoogle(modelo, cuerpo, apiKey, timeoutMs) {
  const inicio = Date.now();
  try {
    const resp = await fetchConTimeout(
      `${GOOGLE_BASE}/models/${modelo}:generateContent`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
        body: JSON.stringify(cuerpo)
      },
      timeoutMs
    );
    const texto = await resp.text();
    return {
      ok: resp.ok,
      status: resp.status,
      texto,
      retryAfter: resp.headers.get("Retry-After"),
      ms: Date.now() - inicio
    };
  } catch (e) {
    const tiempoAgotado = Boolean(e) && (e.name === "TimeoutError" || e.name === "AbortError");
    return {
      ok: false,
      status: tiempoAgotado ? 504 : 502,
      texto: JSON.stringify({ error: { message: tiempoAgotado ? "Tiempo de espera agotado" : "Error de red" } }),
      retryAfter: null,
      ms: Date.now() - inicio
    };
  }
}

// Una respuesta 200 sin texto final (solo "thought", bloqueada o vacía) cuenta como fallo.
function tieneTextoUtil(texto) {
  try {
    const partes = JSON.parse(texto)?.candidates?.[0]?.content?.parts;
    if (!Array.isArray(partes)) return false;
    return partes.some(
      (parte) => esObjetoPlano(parte) && typeof parte.text === "string" && parte.text.trim() !== "" && parte.thought !== true
    );
  } catch {
    return false;
  }
}

function esErrorDeClave(r) {
  return (r.status === 400 || r.status === 401 || r.status === 403) && /API[_ ]KEY[_ ](INVALID|not valid)/i.test(r.texto);
}

// Clasifica la intención con gemini-decision-1 (0 tokens de salida). Devuelve null si falla o tarda.
async function clasificarRuta(texto, apiKey) {
  const entrada = texto.slice(0, MAX_CHARS_DECISION).trim();
  if (!entrada) return null;
  try {
    const resp = await fetchConTimeout(
      `${GOOGLE_BASE}/decisions`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
        body: JSON.stringify({ model: MODELO_DECISION, input: entrada, questions: PREGUNTA_RUTA })
      },
      TIMEOUT_DECISION_MS
    );
    if (!resp.ok) {
      console.warn("Decision 1 respondió HTTP " + resp.status);
      return null;
    }
    const respuestaRuta = (await resp.json())?.answers?.ruta;
    const ruta = RUTAS_POR_ETIQUETA.get(respuestaRuta?.choice);
    if (!ruta) return null;
    const confianza = Number(respuestaRuta.confidence);
    // Con poca confianza no se gastan los modelos de cuota escasa (20 RPD): charla general.
    if (Number.isFinite(confianza) && confianza < UMBRAL_CONFIANZA_RUTA) {
      return { ruta: "CONVERSACION_GENERAL", confianza };
    }
    return { ruta, confianza: Number.isFinite(confianza) ? confianza : null };
  } catch (e) {
    console.warn("Decision 1 no disponible: " + (e && e.name ? e.name : "desconocido"));
    return null;
  }
}

function candidatosParaRuta(ruta, permiteBusqueda) {
  const rutaEfectiva = ruta === "BUSQUEDA_ACTUAL" && !permiteBusqueda ? "CONVERSACION_GENERAL" : ruta;
  return { ruta: rutaEfectiva, candidatos: CADENAS[rutaEfectiva] };
}

// Petición con modelo explícito: ese modelo primero y, si falla, el resto de su cadena.
function candidatosParaModelo(modelo, permiteBusqueda) {
  let cadena = CADENAS.CONVERSACION_GENERAL;
  if (modelo === MODELO_BUSQUEDA) cadena = CADENAS.BUSQUEDA_ACTUAL;
  else if (MODELOS_AVANZADOS.has(modelo) || modelo === "gemma-4-31b-it") cadena = CADENAS.RAZONAMIENTO_COMPLEJO;

  const propio = cadena.find((c) => c.modelo === modelo) || { modelo, timeoutMs: 5000 };
  const resto = cadena.filter((c) => c.modelo !== modelo);
  return [propio, ...resto].map((c) => ({ ...c, busqueda: c.busqueda === true && permiteBusqueda }));
}

async function ejecutarCadena(candidatos, base, apiKey, limite) {
  let intentos = 0;
  let todos429 = true;
  let ultimo = null;
  let retryAfter = null;

  for (const candidato of candidatos) {
    const restante = limite - Date.now();
    if (restante < MIN_INTENTO_MS) break;
    intentos++;

    const r = await llamarGoogle(
      candidato.modelo,
      prepararCuerpo(base, candidato),
      apiKey,
      Math.min(candidato.timeoutMs, restante - 200)
    );

    if (r.ok && tieneTextoUtil(r.texto)) return { exito: true, r, candidato, intentos };

    console.warn(`Gemini ${candidato.modelo}: HTTP ${r.status}${r.ok ? " sin texto" : ""} (${r.ms} ms)`);
    ultimo = r;
    if (r.status !== 429) todos429 = false;
    if (r.retryAfter && !retryAfter) retryAfter = r.retryAfter;
    if (esErrorDeClave(r)) break; // La clave no sirve: probar otros modelos no ayuda.
  }

  return { exito: false, ultimo, intentos, todos429: intentos > 0 && todos429, retryAfter };
}

async function claveCacheGemini(modelo, contents, permiteBusqueda) {
  const texto = JSON.stringify({ modelo, web: permiteBusqueda, contents });
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(texto));
  const hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, "0")).join("");
  return new Request(`https://cache.iris.internal/gemini/${hex}`, { method: "GET" });
}

async function consultarGemini(request, env, modeloRuta) {
  const bytes = await leerLimitado(request, MAX_JSON_BYTES);
  if (bytes === null) return error(413, "Consulta demasiado grande");

  let entrada;
  try {
    entrada = JSON.parse(new TextDecoder().decode(bytes));
  } catch {
    return error(400, "JSON no válido");
  }

  if (!esObjetoPlano(entrada)) {
    return error(400, "JSON no válido");
  }

  const cuerpo = {};
  for (const campo of CAMPOS_GEMINI) {
    if (Object.prototype.hasOwnProperty.call(entrada, campo)) {
      cuerpo[campo] = entrada[campo];
    }
  }

  if (!Array.isArray(cuerpo.contents) || cuerpo.contents.length === 0) {
    return error(400, "Falta el contenido de la consulta");
  }

  // Permiso de búsqueda web: el usuario puede desactivarla en la app. Se acepta la cabecera nueva o,
  // por compatibilidad con versiones anteriores, un `tools` con google_search. Las herramientas del
  // cliente nunca se reenvían: el Worker decide si adjunta google_search (solo con gemini-2.5-flash-lite).
  const herramientas = Array.isArray(cuerpo.tools) ? cuerpo.tools : [];
  const permiteBusqueda =
    request.headers.get("X-Iris-Busqueda-Web") === "1" ||
    herramientas.some((h) => esObjetoPlano(h) && Object.prototype.hasOwnProperty.call(h, "google_search"));
  delete cuerpo.tools;

  const modeloCuerpo = typeof entrada.model === "string" ? entrada.model.trim() : "";
  const esAuto =
    modeloRuta === MODELO_AUTO || modeloRuta === MODELO_DECISION ||
    modeloCuerpo === MODELO_AUTO || modeloCuerpo === MODELO_DECISION;
  const modeloClave = esAuto ? MODELO_AUTO : modeloRuta;

  const esCacheable = cuerpo.contents.length === 1;
  const cache = caches.default;
  let cacheKey = null;

  if (esCacheable) {
    cacheKey = await claveCacheGemini(modeloClave, cuerpo.contents, permiteBusqueda);
    const hit = await cache.match(cacheKey);
    if (hit) {
      return new Response(hit.body, {
        status: 200,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "no-store",
          "X-Iris-Cache": "HIT",
          "X-Iris-Modelo": hit.headers.get("X-Iris-Modelo") || "",
          "X-Iris-Ruta": hit.headers.get("X-Iris-Ruta") || ""
        }
      });
    }
  }

  const apiKey = secreto(env, "GEMINI_API_KEY");
  const limite = Date.now() + PRESUPUESTO_TOTAL_MS;

  let ruta = "MANUAL";
  let candidatos;
  if (esAuto) {
    // Si Decision 1 falla o tarda más de 2,5 s se sigue con la conversación general
    // (gemini-3.5-flash-lite sin tools) sin abortar la petición.
    const decision = await clasificarRuta(ultimoTextoUsuario(cuerpo.contents), apiKey);
    const elegida = candidatosParaRuta(decision ? decision.ruta : "CONVERSACION_GENERAL", permiteBusqueda);
    ruta = elegida.ruta;
    candidatos = elegida.candidatos;
  } else {
    candidatos = candidatosParaModelo(modeloRuta, permiteBusqueda);
  }

  const resultado = await ejecutarCadena(candidatos, cuerpo, apiKey, limite);

  if (!resultado.exito) {
    const cabeceras = { "X-Iris-Ruta": ruta, "X-Iris-Intentos": String(resultado.intentos) };
    if (resultado.retryAfter) cabeceras["Retry-After"] = resultado.retryAfter;
    if (resultado.todos429) return error(429, "Cuota de modelos agotada temporalmente", cabeceras);
    return error(503, "Servicio de IA no disponible temporalmente", cabeceras);
  }

  const { r, candidato, intentos } = resultado;
  const cabecerasIris = {
    "X-Iris-Modelo": candidato.modelo,
    "X-Iris-Ruta": ruta,
    "X-Iris-Intentos": String(intentos)
  };

  // Las respuestas con búsqueda web son datos en vivo: no se guardan en caché.
  if (esCacheable && cacheKey && !(candidato.busqueda === true && candidato.modelo === MODELO_BUSQUEDA)) {
    await cache.put(
      cacheKey,
      new Response(r.texto, {
        status: 200,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": `public, max-age=${TTL_CACHE_SEGUNDOS}`,
          "X-Iris-Modelo": candidato.modelo,
          "X-Iris-Ruta": ruta
        }
      })
    );
  }

  return new Response(r.texto, {
    status: 200,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...cabecerasIris
    }
  });
}

// Paso directo a la API Decisions (solo gemini-decision-1, solo texto y con límites).
async function consultarDecisions(request, env) {
  const bytes = await leerLimitado(request, MAX_JSON_BYTES);
  if (bytes === null) return error(413, "Consulta demasiado grande");

  let entrada;
  try {
    entrada = JSON.parse(new TextDecoder().decode(bytes));
  } catch {
    return error(400, "JSON no válido");
  }
  if (!esObjetoPlano(entrada)) return error(400, "JSON no válido");

  if (entrada.model !== undefined && entrada.model !== MODELO_DECISION) {
    return error(404, "Modelo no habilitado en Iris: " + String(entrada.model).slice(0, 60));
  }
  if (typeof entrada.input !== "string" || entrada.input.trim() === "" || entrada.input.length > MAX_CHARS_ENTRADA_DECISIONS) {
    return error(400, "Falta el texto a evaluar o es demasiado largo");
  }
  if (!esObjetoPlano(entrada.questions)) return error(400, "Faltan las preguntas");

  const claves = Object.keys(entrada.questions);
  if (claves.length === 0 || claves.length > MAX_PREGUNTAS_DECISIONS) {
    return error(400, "Número de preguntas no válido");
  }
  for (const clave of claves) {
    const pregunta = entrada.questions[clave];
    if (!esObjetoPlano(pregunta) || !TIPOS_DECISION.has(pregunta.type)) {
      return error(400, "Tipo de pregunta no válido");
    }
  }

  let resp;
  try {
    resp = await fetchConTimeout(
      `${GOOGLE_BASE}/decisions`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": secreto(env, "GEMINI_API_KEY") },
        body: JSON.stringify({ model: MODELO_DECISION, input: entrada.input, questions: entrada.questions })
      },
      TIMEOUT_DECISIONS_DIRECTA_MS
    );
  } catch (e) {
    const tiempoAgotado = Boolean(e) && (e.name === "TimeoutError" || e.name === "AbortError");
    return error(tiempoAgotado ? 504 : 502, "Servicio de decisiones no disponible temporalmente");
  }

  const contenido = await resp.text();
  const cabeceras = {
    "Content-Type": resp.headers.get("Content-Type") || "application/json",
    "Cache-Control": "no-store"
  };
  const retryAfter = resp.headers.get("Retry-After");
  if (retryAfter) cabeceras["Retry-After"] = retryAfter;
  return new Response(contenido, { status: resp.status, headers: cabeceras });
}

export default {
  async fetch(request, env) {
    if (request.method !== "POST") {
      return new Response("Método no permitido", {
        status: 405,
        headers: { Allow: "POST" }
      });
    }

    try {
      const ruta = new URL(request.url).pathname;
      const esAudd = ruta === RUTA_AUDD;
      const esTts = ruta === RUTA_TTS;
      const esDecisions = ruta === RUTA_DECISIONS;
      const coincidenciaGemini = ruta.match(RUTA_GEMINI);
      const modeloGemini = coincidenciaGemini?.[1] || null;
      const esGemini = modeloGemini !== null;

      if (!esAudd && !esTts && !esGemini && !esDecisions) return error(404, "Ruta no encontrada");
      if (esGemini && modeloGemini !== MODELO_AUTO && !MODELOS_GEMINI.has(modeloGemini)) {
        return error(404, "Modelo no habilitado en Iris: " + modeloGemini);
      }

      // 1) Token de la aplicación.
      if (env.APP_TOKEN) {
        const enviado = request.headers.get("X-App-Token") || "";
        if (!iguales(enviado, env.APP_TOKEN)) {
          if (env.TOKEN_MODE === "enforce") return error(401, "No autorizado");
          console.warn("Petición sin token válido (modo de transición)", ruta);
        }
      }

      // 2) Límite adicional del Worker, si está configurado.
      if (env.RATE_LIMITER) {
        const clave = request.headers.get("CF-Connecting-IP") || "desconocida";
        const { success } = await env.RATE_LIMITER.limit({ key: clave });
        if (!success) return error(429, "Demasiadas peticiones al Worker");
      }

      // 3) Verificar secretos.
      if (esAudd && !secreto(env, "AUDD_API_TOKEN")) return faltaSecreto(env, "AUDD_API_TOKEN");
      if (esTts && !secreto(env, "ELEVEN_API_KEY")) return faltaSecreto(env, "ELEVEN_API_KEY");
      if ((esGemini || esDecisions) && !secreto(env, "GEMINI_API_KEY")) return faltaSecreto(env, "GEMINI_API_KEY");

      if (esAudd) return await reconocerMusica(request, env);
      if (esTts) return await sintetizarVozElevenLabs(request, env);
      if (esDecisions) return await consultarDecisions(request, env);
      return await consultarGemini(request, env, modeloGemini);
    } catch (e) {
      console.error("Error interno del Worker:", e);
      return error(500, "Error interno del servicio (" + (e && e.name ? e.name : "desconocido") + ")");
    }
  }
};
