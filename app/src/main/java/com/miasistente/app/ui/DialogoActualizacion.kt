package com.miasistente.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.miasistente.app.actualizaciones.ActualizadorIris
import com.miasistente.app.actualizaciones.InfoActualizacion
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun GestorActualizacionesIris() {
    val context = LocalContext.current

    var actualizacionDisponible by remember { mutableStateOf<InfoActualizacion?>(null) }
    var novedadesInstaladas by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(Unit) {
        novedadesInstaladas = ActualizadorIris.obtenerNovedadesRecienInstaladas(context)
        actualizacionDisponible = ActualizadorIris.buscarActualizacion(context)
    }

    // 1. Ventana flotante: Nueva versión lista para descargar
    actualizacionDisponible?.let { info ->
        DialogoActualizacionDisponible(
            info = info,
            onDismiss = { actualizacionDisponible = null }
        )
    }

    // 2. Ventana flotante: Novedades tras instalar la actualización
    novedadesInstaladas?.let { (version, notas) ->
        Dialog(onDismissRequest = { novedadesInstaladas = null }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp)
                ) {
                    Text(
                        text = "🚀 Iris v$version",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "¡App actualizada!",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Esto es lo nuevo que ya puedes probar:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                    ) {
                        Text(
                            text = notas,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .padding(12.dp)
                                .verticalScroll(rememberScrollState())
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = { novedadesInstaladas = null },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("¡Genial!")
                    }
                }
            }
        }
    }
}

@Composable
fun DialogoActualizacionDisponible(
    info: InfoActualizacion,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var descargando by remember { mutableStateOf(false) }
    var progreso by remember { mutableFloatStateOf(0f) }
    var mensajeError by remember { mutableStateOf<String?>(null) }

    val etiquetaVersion = remember(info.version, info.tamanoBytes) {
        if (info.tamanoBytes > 0L) {
            val mb = info.tamanoBytes / (1024.0 * 1024.0)
            String.format(Locale.US, "✨ Nueva versión v%s · %.1f MB", info.version, mb)
        } else {
            "✨ Nueva versión v${info.version}"
        }
    }

    Dialog(onDismissRequest = { if (!descargando) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
            ) {
                Text(
                    text = etiquetaVersion,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Actualización disponible",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Lo que incluye esta versión:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                ) {
                    Text(
                        text = info.notas,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }

                if (descargando) {
                    Spacer(modifier = Modifier.height(16.dp))
                    if (progreso >= 0f) {
                        LinearProgressIndicator(
                            progress = { progreso },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Descargando actualización... ${(progreso * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.align(Alignment.End)
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Descargando actualización...",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.align(Alignment.End)
                        )
                    }
                }

                mensajeError?.let { error ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!descargando) {
                        TextButton(onClick = onDismiss) {
                            Text("Más tarde")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Button(
                        enabled = !descargando,
                        onClick = {
                            descargando = true
                            progreso = 0f
                            mensajeError = null
                            scope.launch {
                                ActualizadorIris.descargarEInstalar(
                                    context = context,
                                    urlApk = info.urlApk,
                                    tamanoEsperadoBytes = info.tamanoBytes,
                                    onProgreso = { progreso = it },
                                    onError = {
                                        descargando = false
                                        mensajeError = it
                                    },
                                    onInstaladorLanzado = {
                                        descargando = false
                                    }
                                )
                            }
                        }
                    ) {
                        Text(if (descargando) "Descargando..." else "Actualizar ahora")
                    }
                }
            }
        }
    }
}
