// Límites de tamaño: acotan el coste máximo de cada petición.
const MAX_JSON_BYTES = 256 * 1024;
const MAX_AUDIO_BYTES = 4 * 1024 * 1024;
const MAX_TTS_CHARS = 2500;

// Modelos de texto activos permitidos para generateContent (2026).
const MODELOS_GEMINI = new Set([
  "gemini-3.5-flash-lite",
  "gemini-3.1-flash-lite",
  "gemini-3.5-flash",
  "gemini-3.6-flash",
  "gemini-3.8-flash"
]);

const RUTA_GEMINI = /^\/v1beta\/models\/([a-z0-9.-]+):generateContent$/;
const RUTA_AUDD = "/recognize";
const RUTA_TTS = "/tts";
const CAMPOS_GEMINI = ["systemInstruction", "contents", "tools", "generationConfig"];

function respuesta(estado, cuerpo) {
  return new Response(typeof cuerpo === "string" ? cuerpo : JSON.stringify(cuerpo), {
    status: estado,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store"
    }
  });
}

function error(estado, mensaje) {
  return respuesta(estado, { error: { message: mensaje } });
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

async function claveCacheGemini(modelo, cuerpo) {
  const texto = JSON.stringify({ modelo, contents: cuerpo.contents });
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(texto));
  const hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, "0")).join("");
  return new Request(`https://cache.iris.internal/gemini/${hex}`, { method: "GET" });
}

async function llamarGoogleGemini(modelo, cuerpo, apiKey) {
  return fetch(`https://generativelanguage.googleapis.com/v1beta/models/${modelo}:generateContent`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-goog-api-key": apiKey
    },
    body: JSON.stringify(cuerpo)
  });
}

async function consultarGemini(request, env, modeloInicial) {
  const bytes = await leerLimitado(request, MAX_JSON_BYTES);
  if (bytes === null) return error(413, "Consulta demasiado grande");

  let entrada;
  try {
    entrada = JSON.parse(new TextDecoder().decode(bytes));
  } catch {
    return error(400, "JSON no válido");
  }

  if (entrada === null || typeof entrada !== "object" || Array.isArray(entrada)) {
    return error(400, "JSON no válido");
  }

  const cuerpo = {};
  for (const campo of CAMPOS_GEMINI) {
    if (Object.prototype.hasOwnProperty.call(entrada, campo)) {
      cuerpo[campo] = entrada[campo];
    }
  }

  // Solo se permite Google Search en el borde. Las herramientas locales Android se resuelven en el cliente.
  if (Array.isArray(cuerpo.tools)) {
    cuerpo.tools = cuerpo.tools.filter(
      (herramienta) =>
        herramienta &&
        typeof herramienta === "object" &&
        Object.keys(herramienta).every((clave) => clave === "google_search")
    );
    if (cuerpo.tools.length === 0) delete cuerpo.tools;
  }

  if (!Array.isArray(cuerpo.contents) || cuerpo.contents.length === 0) {
    return error(400, "Falta el contenido de la consulta");
  }

  const esCacheable = !cuerpo.tools && cuerpo.contents.length === 1;
  const cache = caches.default;
  let cacheKey = null;

  if (esCacheable) {
    cacheKey = await claveCacheGemini(modeloInicial, cuerpo);
    const hit = await cache.match(cacheKey);
    if (hit) {
      return new Response(hit.body, {
        status: 200,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "no-store",
          "X-Iris-Cache": "HIT"
        }
      });
    }
  }

  const apiKey = secreto(env, "GEMINI_API_KEY");
  let gemini = await llamarGoogleGemini(modeloInicial, cuerpo, apiKey);

  // Respaldo inmediato en el borde si el modelo principal sufre 429/503
  if (gemini.status === 429 || gemini.status === 503) {
    if (modeloInicial === "gemini-3.5-flash-lite") {
      gemini = await llamarGoogleGemini("gemini-3.1-flash-lite", cuerpo, apiKey);
    } else if (modeloInicial === "gemini-3.8-flash") {
      gemini = await llamarGoogleGemini("gemini-3.5-flash", cuerpo, apiKey);
    }
  }

  const contenido = await gemini.text();
  const headersRespuesta = {
    "Content-Type": gemini.headers.get("Content-Type") || "application/json",
    "Cache-Control": "no-store"
  };
  const retryAfter = gemini.headers.get("Retry-After");
  if (retryAfter) {
    headersRespuesta["Retry-After"] = retryAfter;
  }

  if (gemini.status === 200 && esCacheable && cacheKey) {
    await cache.put(
      cacheKey,
      new Response(contenido, {
        status: 200,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "public, max-age=300"
        }
      })
    );
  }

  return new Response(contenido, {
    status: gemini.status,
    headers: headersRespuesta
  });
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
      const coincidenciaGemini = ruta.match(RUTA_GEMINI);
      const modeloGemini = coincidenciaGemini?.[1] || null;
      const esGemini = modeloGemini !== null;

      if (!esAudd && !esTts && !esGemini) return error(404, "Ruta no encontrada");
      if (esGemini && !MODELOS_GEMINI.has(modeloGemini)) {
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
      if (esGemini && !secreto(env, "GEMINI_API_KEY")) return faltaSecreto(env, "GEMINI_API_KEY");

      if (esAudd) return await reconocerMusica(request, env);
      if (esTts) return await sintetizarVozElevenLabs(request, env);
      return await consultarGemini(request, env, modeloGemini);
    } catch (e) {
      console.error("Error interno del Worker:", e);
      return error(500, "Error interno del servicio (" + (e && e.name ? e.name : "desconocido") + ")");
    }
  }
};
