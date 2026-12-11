package com.miasistente.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.miasistente.app.BuildConfig
import com.miasistente.app.actualizaciones.ActualizadorIris
import com.miasistente.app.actualizaciones.InfoActualizacion
import com.miasistente.app.comandos.ModeloLocal
import com.miasistente.app.data.Ajustes
import com.miasistente.app.data.CatalogoModelosLocales
import com.miasistente.app.data.HardwareDispositivo
import com.miasistente.app.data.InteligenciaConfig
import com.miasistente.app.data.ModoEjecucionLocal
import com.miasistente.app.memoria.ClasificadorCuadernos
import com.miasistente.app.memoria.Cuaderno
import com.miasistente.app.memoria.MemoriaLocal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// --- Navegación principal de configuración ---

@Composable
fun IrisSettingsScreen(
    darkTheme: Boolean,
    amoledMode: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    avatarEnabled: Boolean = false,
    onAvatarChanged: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    onAction: (String) -> Unit,
    initialPage: String = "main"
) {
    var currentPage by rememberSaveable { mutableStateOf(initialPage) }
    var activeModalAction by rememberSaveable { mutableStateOf<String?>(null) }

    val handleAction: (String) -> Unit = { action ->
        when (action) {
            "account", "limits", "skills" -> activeModalAction = action
            else -> onAction(action)
        }
    }

    BackHandler(enabled = currentPage != "main") {
        currentPage = "main"
    }

    AnimatedContent(
        targetState = currentPage,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        transitionSpec = {
            if (targetState != "main") {
                (slideInHorizontally(tween(220)) { it } + fadeIn(tween(180)))
                    .togetherWith(slideOutHorizontally(tween(220)) { -it / 3 } + fadeOut(tween(150)))
            } else {
                (slideInHorizontally(tween(220)) { -it / 3 } + fadeIn(tween(180)))
                    .togetherWith(slideOutHorizontally(tween(220)) { it } + fadeOut(tween(150)))
            }
        },
        label = "settings-navigation"
    ) { page ->
        when (page) {
            "main" -> MainSettingsContent(
                darkTheme = darkTheme,
                onDarkThemeChange = onDarkThemeChange,
                avatarEnabled = avatarEnabled,
                onAvatarChanged = onAvatarChanged,
                onBack = onBack,
                onAction = handleAction,
                onNavigate = { currentPage = it }
            )
            "intelligence" -> IntelligencePage(
                onImportModel = { onAction("import_model") },
                onBack = { currentPage = "main" }
            )
            "theme" -> ThemeSubmenuPage(
                darkTheme = darkTheme,
                amoledMode = amoledMode,
                onDarkThemeChange = onDarkThemeChange,
                onAmoledChange = onAmoledChange,
                onBack = { currentPage = "main" }
            )
            "notifications" -> NotificationsPage(onBack = { currentPage = "main" })
            "voice" -> VoicePage(
                onImportVoice = { onAction("import_voice") },
                onBack = { currentPage = "main" }
            )
            "multimedia" -> MultimediaPage(onBack = { currentPage = "main" })
            "devices" -> DevicesPage(onBack = { currentPage = "main" })
            "notebook" -> NotebookMockupPage(
                onBack = {
                    if (initialPage == "notebook") onBack() else currentPage = "main"
                }
            )
        }
    }

    activeModalAction?.let { actionKey ->
        val (dialogTitle, dialogBody) = when (actionKey) {
            "account" -> "Administrar cuenta" to "Sesión local activa en Iris. Próximamente sincronización con Google."
            "limits" -> "Límites de uso" to "Modo híbrido: consultas ligeras en modelo local y complejas en la nube."
            "skills" -> "Habilidades" to "Cuadernos inteligentes, memoria offline, visión y comandos de voz activos."
            else -> "Iris" to "Función en desarrollo."
        }
        AlertDialog(
            onDismissRequest = { activeModalAction = null },
            title = { Text(dialogTitle) },
            text = { Text(dialogBody) },
            confirmButton = {
                TextButton(onClick = { activeModalAction = null }) {
                    Text("Entendido")
                }
            }
        )
    }
}

// --- Menú principal de ajustes y actualizaciones ---

@Composable
private fun MainSettingsContent(
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    avatarEnabled: Boolean,
    onAvatarChanged: (Boolean) -> Unit,
    onBack: () -> Unit,
    onAction: (String) -> Unit,
    onNavigate: (String) -> Unit
) {
    val p = LocalIrisPalette.current
    val context = LocalContext.current
    val ajustes = remember(context) { Ajustes(context) }
    val scope = rememberCoroutineScope()
    var buscandoActualizacion by remember { mutableStateOf(false) }
    var actualizacionEncontrada by remember { mutableStateOf<InfoActualizacion?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        SettingsTopBar("Configuración", onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SettingsCard {
                SettingsItem("Administrar cuenta", null, Icons.Outlined.PersonOutline) { onAction("account") }
            }
            Spacer(modifier = Modifier.height(12.dp))
            SettingsCard {
                SettingsItem("Límites de uso", null, Icons.Outlined.Schedule) { onAction("limits") }
            }

            SettingsSection("Preferencias")
            SettingsCard {
                SettingsItem("Notificaciones", null, Icons.Outlined.Notifications) { onNavigate("notifications") }
                SettingsDivider()
                SettingsItem(
                    "Inteligencia personalizada",
                    "Hardware, modelos locales (.litertlm) y modo híbrido",
                    Icons.Outlined.AutoAwesome
                ) { onNavigate("intelligence") }
                SettingsDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onNavigate("theme") }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.DarkMode, null, tint = p.text, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Tema y apariencia", color = p.text, fontSize = 16.sp)
                        Text("Modo oscuro, AMOLED y fondos del chat", color = p.muted, fontSize = 13.sp)
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = p.muted)
                }

                SettingsDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAvatarChanged(!avatarEnabled) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.ViewInAr, null, tint = p.text, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Avatar 3D", color = p.text, fontSize = 16.sp)
                        Text("Animación del sistema", color = p.muted, fontSize = 13.sp)
                    }
                    Switch(
                        checked = avatarEnabled,
                        onCheckedChange = onAvatarChanged,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = p.accent,
                            uncheckedThumbColor = if (p.isDark) p.muted else Color.White,
                            uncheckedTrackColor = if (p.isDark) Color(0xFF39304D) else Color(0xFFD9D1EE)
                        )
                    )
                }

                SettingsDivider()
                SettingsItem("Habilidades", null, Icons.Outlined.Extension) { onAction("skills") }
                SettingsDivider()
                val activeVoiceSubtitle = Ajustes.VOCES_ELEVENLABS
                    .firstOrNull { it.voiceId == ajustes.elevenLabsVoiceId }
                    ?.nombre
                SettingsItem("Voz", activeVoiceSubtitle, Icons.Outlined.RecordVoiceOver) { onNavigate("voice") }
                SettingsDivider()
                SettingsItem("Contenido multimedia", null, Icons.Outlined.MusicNote) { onNavigate("multimedia") }
                SettingsDivider()
                SettingsItem("Controles de dispositivos", null, Icons.Outlined.Devices) { onNavigate("devices") }
                SettingsDivider()
                SettingsItem("Iris Notebook", null, Icons.Outlined.Book) { onNavigate("notebook") }
            }

            SettingsSection("Datos y privacidad")
            SettingsCard {
                SettingsItem("Importar memoria", null, Icons.Outlined.UploadFile) { onAction("import") }
                SettingsDivider()
                SettingsItem(
                    "Importar modelo de IA local",
                    "Archivo .litertlm (p. ej. Gemma 3, 3n, 4 o Llama 3.2). Responde sin gastar cuota.",
                    Icons.Outlined.UploadFile
                ) { onAction("import_model") }
            }

            SettingsSection("Acerca de Iris")
            SettingsCard {
                SettingsItem(
                    title = if (buscandoActualizacion) "Buscando actualizaciones…" else "Buscar actualizaciones",
                    subtitle = "Versión instalada: v${BuildConfig.VERSION_NAME}",
                    icon = Icons.Outlined.SystemUpdate
                ) {
                    if (!buscandoActualizacion) {
                        buscandoActualizacion = true
                        scope.launch {
                            val info = ActualizadorIris.buscarActualizacion(context)
                            buscandoActualizacion = false
                            if (info != null) {
                                actualizacionEncontrada = info
                            } else {
                                Toast.makeText(
                                    context,
                                    "Ya tienes la última versión de Iris (v${BuildConfig.VERSION_NAME})",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            Text(
                text = "© 2026 Iris · Cristian Nava.\nTodos los derechos reservados.",
                color = p.muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )

            Spacer(Modifier.height(32.dp))
        }
    }

    actualizacionEncontrada?.let { info ->
        DialogoActualizacionManual(
            info = info,
            onDismiss = { actualizacionEncontrada = null }
        )
    }
}

@Composable
private fun DialogoActualizacionManual(
    info: InfoActualizacion,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var descargando by remember { mutableStateOf(false) }
    var progreso by remember { mutableFloatStateOf(0f) }
    var mensajeError by remember { mutableStateOf<String?>(null) }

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
                    text = "✨ Nueva versión v${info.version}",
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
                            mensajeError = null
                            scope.launch {
                                ActualizadorIris.descargarEInstalar(
                                    context = context,
                                    urlApk = info.urlApk,
                                    onProgreso = { progreso = it },
                                    onError = {
                                        descargando = false
                                        mensajeError = it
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

// --- Página de inteligencia personalizada y descarga directa de modelos ---

@Composable
fun IntelligencePage(
    onImportModel: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalIrisPalette.current
    val context = LocalContext.current
    val config = remember { InteligenciaConfig(context) }
    val modeloLocal = remember { ModeloLocal(context) }
    val hardware = remember { HardwareDispositivo.inspeccionar(context) }

    val catalogo = remember { CatalogoModelosLocales.modelos }
    val modeloRecomendado = remember(hardware) { CatalogoModelosLocales.recomendadoPara(hardware) }
    var modeloElegido by remember {
        mutableStateOf(
            CatalogoModelosLocales.porId(config.modeloCatalogoId) ?: modeloRecomendado
        )
    }
    var perfilSeleccionado by remember { mutableStateOf(modeloElegido.perfilRequerido) }
    var modoEjecucion by remember { mutableStateOf(config.modoEjecucionLocal) }
    var urlPersonalizada by remember(modeloElegido) {
        mutableStateOf(config.urlModeloCatalogo(modeloElegido))
    }
    var mostrarUrlManual by remember { mutableStateOf(false) }
    var modeloInstalado by remember { mutableStateOf(modeloLocal.disponible()) }
    val descarga by ModeloLocal.estadoDescarga.collectAsState()

    LaunchedEffect(descarga.completado) {
        if (descarga.completado) {
            modeloInstalado = modeloLocal.disponible()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        SettingsTopBar("Inteligencia personalizada", onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SettingsSection("Capacidad del dispositivo")
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "RAM: ${String.format(Locale.US, "%.1f", hardware.ramTotalMb / 1024.0)} GB total (${hardware.ramDisponibleMb} MB libres)",
                        color = p.text,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "CPU: ${hardware.nucleosCpu} núcleos · Espacio libre: ${String.format(Locale.US, "%.1f", hardware.almacenamientoLibreMb / 1024.0)} GB",
                        color = p.muted,
                        fontSize = 13.sp
                    )
                    Text(
                        text = if (modeloInstalado) {
                            val nombre = config.nombreModeloLocalInstalado.ifBlank { "modelo_local.litertlm" }
                            "Modelo activo: $nombre (${modeloLocal.tamanoLegible()})"
                        } else {
                            "Sin modelo local instalado (usando nube o habilidades offline)"
                        },
                        color = if (modeloInstalado) p.accent else p.muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    hardware.motivoNubeRecomendada?.let { avisoHw ->
                        Text(
                            text = avisoHw,
                            color = p.muted,
                            fontSize = 12.sp
                        )
                    }
                    if (modeloInstalado) {
                        Text(
                            text = "Respaldo sin internet activo: el modelo local responderá automáticamente si pierdes conexión o eliges modo local.",
                            color = p.muted,
                            fontSize = 12.sp
                        )
                        TextButton(
                            onClick = {
                                modeloLocal.eliminar()
                                modeloInstalado = false
                            },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Eliminar modelo local instalado", color = Color(0xFFFF6B6B), fontSize = 13.sp)
                        }
                    }
                }
            }

            SettingsSection("Modelos disponibles para tu equipo")
            SettingsCard {
                catalogo.forEachIndexed { idx, item ->
                    val compatible = hardware.esCompatible(item.perfilRequerido)
                    val esRecomendado = item.id == modeloRecomendado.id
                    val motivoBloqueo = hardware.motivoIncompatibilidad(item.perfilRequerido)
                    val titulo = buildString {
                        append("${item.nombre} · ${item.tamanoTexto}")
                        if (esRecomendado) append(" · Recomendado")
                    }
                    val subtitulo = motivoBloqueo ?: item.descripcion

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = compatible) {
                                modeloElegido = item
                                perfilSeleccionado = item.perfilRequerido
                                config.perfilModeloLocal = item.perfilRequerido
                                config.modeloCatalogoId = item.id
                                urlPersonalizada = config.urlModeloCatalogo(item)
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = titulo,
                                color = if (compatible) p.text else p.muted,
                                fontSize = 15.sp,
                                fontWeight = if (esRecomendado || modeloElegido.id == item.id) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subtitulo,
                                color = if (compatible) p.muted else Color(0xFFFF8A80),
                                fontSize = 12.sp
                            )
                        }
                        RadioButton(
                            selected = modeloElegido.id == item.id,
                            enabled = compatible,
                            onClick = if (compatible) {
                                {
                                    modeloElegido = item
                                    perfilSeleccionado = item.perfilRequerido
                                    config.perfilModeloLocal = item.perfilRequerido
                                    config.modeloCatalogoId = item.id
                                    urlPersonalizada = config.urlModeloCatalogo(item)
                                }
                            } else null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = p.accent,
                                unselectedColor = p.muted
                            )
                        )
                    }
                    if (idx < catalogo.lastIndex) SettingsDivider()
                }
            }

            SettingsSection("Instalar modelo seleccionado")
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (descarga.descargando) {
                        LinearProgressIndicator(
                            progress = { descarga.progreso / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = p.accent
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Descargando ${descarga.perfilNombre}… ${descarga.progreso}%",
                                color = p.muted,
                                fontSize = 12.sp
                            )
                            TextButton(onClick = { modeloLocal.cancelarDescarga() }) {
                                Text("Cancelar", color = Color(0xFFFF6B6B), fontSize = 12.sp)
                            }
                        }
                    } else {
                        descarga.error?.let { err ->
                            Text(err, color = Color(0xFFFF8A80), fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val urlFinal = urlPersonalizada.trim().ifBlank { modeloElegido.urlDirecta }
                                modeloLocal.iniciarDescarga(
                                    urlRaw = urlFinal,
                                    perfil = modeloElegido.perfilRequerido,
                                    nombreModelo = modeloElegido.nombre
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = p.accent),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Descargar ${modeloElegido.nombre} (${modeloElegido.tamanoTexto})", color = Color.White)
                        }
                    }

                    OutlinedButton(
                        onClick = onImportModel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Importar archivo .litertlm del teléfono")
                    }

                    TextButton(
                        onClick = { mostrarUrlManual = !mostrarUrlManual },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text(
                            text = if (mostrarUrlManual) "Ocultar enlace avanzado" else "Usar URL personalizada o mirror propio",
                            color = p.muted,
                            fontSize = 12.sp
                        )
                    }

                    if (mostrarUrlManual) {
                        OutlinedTextField(
                            value = urlPersonalizada,
                            onValueChange = {
                                urlPersonalizada = it
                                config.guardarUrlModeloCatalogo(modeloElegido, it)
                            },
                            singleLine = true,
                            label = { Text("URL directa del archivo .litertlm") },
                            placeholder = { Text("https://.../modelo.litertlm") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            SettingsSection("Estrategia híbrida (Local vs Nube)")
            SettingsCard {
                ModoEjecucionLocal.entries.forEachIndexed { idx, modo ->
                    SettingsRadioItem(
                        title = modo.titulo,
                        subtitle = modo.descripcion,
                        selected = modoEjecucion == modo
                    ) {
                        modoEjecucion = modo
                        config.modoEjecucionLocal = modo
                    }
                    if (idx < ModoEjecucionLocal.entries.lastIndex) SettingsDivider()
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// --- Tema, apariencia y 10 fondos + imagen personalizada ---

@Composable
fun DraggableThemeSwitch(
    isDark: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxTravelPx = remember(density) { with(density) { 24.dp.toPx() } }

    val progress = remember { Animatable(if (isDark) 1f else 0f) }
    var isDragging by remember { mutableStateOf(false) }

    LaunchedEffect(isDark) {
        if (!isDragging) {
            progress.animateTo(
                targetValue = if (isDark) 1f else 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }

    val trackColor by animateColorAsState(
        targetValue = if (progress.value > 0.5f) Color(0xFF39304D) else Color(0xFFD9D1EE),
        animationSpec = tween(160),
        label = "switch-track"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (progress.value > 0.5f) Color(0xFF9564F6) else Color.White,
        animationSpec = tween(160),
        label = "switch-thumb"
    )

    val dragState = rememberDraggableState { delta ->
        scope.launch {
            val next = (progress.value + delta / maxTravelPx).coerceIn(0f, 1f)
            progress.snapTo(next)
        }
    }

    Box(
        modifier = Modifier
            .width(52.dp)
            .height(28.dp)
            .clip(CircleShape)
            .background(trackColor)
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStarted = { isDragging = true },
                onDragStopped = { velocity ->
                    isDragging = false
                    val targetDark = when {
                        velocity > 300f -> true
                        velocity < -300f -> false
                        else -> progress.value >= 0.5f
                    }
                    scope.launch {
                        progress.animateTo(
                            targetValue = if (targetDark) 1f else 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessLow
                            )
                        )
                        if (targetDark != isDark) {
                            onToggle(targetDark)
                        }
                    }
                }
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onToggle(!isDark)
            }
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationX = progress.value * maxTravelPx
                }
                .size(24.dp)
                .clip(CircleShape)
                .background(thumbColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (progress.value >= 0.5f) Icons.Default.DarkMode else Icons.Default.LightMode,
                contentDescription = null,
                tint = if (progress.value >= 0.5f) Color.White else Color(0xFFF59E0B),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
fun ThemeSubmenuPage(
    darkTheme: Boolean,
    amoledMode: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val p = LocalIrisPalette.current
    val context = LocalContext.current
    val systemIsDark = isSystemInDarkTheme()
    val ajustes = remember(context) { Ajustes(context) }
    val prefs = remember {
        context.getSharedPreferences("iris_settings_prefs", Context.MODE_PRIVATE)
    }
    var followSystem by rememberSaveable {
        mutableStateOf(prefs.getBoolean("follow_system_theme", false))
    }
    var selectedWallpaper by rememberSaveable {
        mutableIntStateOf(ajustes.fondoChatPreset)
    }
    var customWallpaperUri by rememberSaveable {
        mutableStateOf(ajustes.fondoChatUri)
    }

    val wallpaperPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val persisted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }.isSuccess

            val finalUriString = if (persisted) {
                uri.toString()
            } else {
                copiarFondoLocalSeguro(context, uri) ?: uri.toString()
            }

            customWallpaperUri = finalUriString
            ajustes.fondoChatUri = finalUriString
        }
    }

    LaunchedEffect(followSystem) {
        prefs.edit()
            .putBoolean("follow_system_theme", followSystem)
            .apply()
    }

    LaunchedEffect(followSystem, systemIsDark) {
        if (followSystem && darkTheme != systemIsDark) {
            onDarkThemeChange(systemIsDark)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        SettingsTopBar("Tema y apariencia", onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.DarkMode, contentDescription = null, tint = p.text, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Modo oscuro", color = p.text, fontSize = 16.sp)
                        Text(
                            text = if (darkTheme) "Activado" else "Desactivado",
                            color = p.muted,
                            fontSize = 13.sp
                        )
                    }
                    DraggableThemeSwitch(
                        isDark = darkTheme,
                        onToggle = {
                            followSystem = false
                            onDarkThemeChange(it)
                        }
                    )
                }

                SettingsDivider()

                AnimatedVisibility(visible = darkTheme) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onAmoledChange(!amoledMode) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Contrast, null, tint = p.text, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Fondo Negro AMOLED", color = p.text, fontSize = 16.sp)
                                Text("Ahorra batería con negros puros", color = p.muted, fontSize = 13.sp)
                            }
                            Switch(
                                checked = amoledMode,
                                onCheckedChange = onAmoledChange,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = p.accent,
                                    uncheckedThumbColor = p.muted,
                                    uncheckedTrackColor = Color(0xFF39304D)
                                )
                            )
                        }
                        SettingsDivider()
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            followSystem = !followSystem
                            if (followSystem && darkTheme != systemIsDark) {
                                onDarkThemeChange(systemIsDark)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.BrightnessAuto, contentDescription = null, tint = p.text, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sincronizar con el sistema", color = p.text, fontSize = 16.sp)
                        Text(
                            text = if (systemIsDark) "Sistema en modo oscuro" else "Sistema en modo claro",
                            color = p.muted,
                            fontSize = 13.sp
                        )
                    }
                    Switch(
                        checked = followSystem,
                        onCheckedChange = {
                            followSystem = it
                            if (it && darkTheme != systemIsDark) {
                                onDarkThemeChange(systemIsDark)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = p.accent,
                            uncheckedThumbColor = if (p.isDark) p.muted else Color.White,
                            uncheckedTrackColor = if (p.isDark) Color(0xFF39304D) else Color(0xFFD9D1EE)
                        )
                    )
                }
            }

            SettingsSection("Imagen personalizada del chat")
            SettingsCard {
                val customPreview = rememberUriBitmap(customWallpaperUri, 420).bitmap
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (customWallpaperUri != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(116.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(2.dp, p.accent, RoundedCornerShape(16.dp))
                        ) {
                            if (customPreview != null) {
                                Image(
                                    bitmap = customPreview,
                                    contentDescription = "Fondo personalizado activo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(p.surfaceElevated),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Imagen personalizada activa", color = p.text, fontSize = 13.sp)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(10.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.68f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF84E9A5), modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Fondo propio aplicado", color = Color.White, fontSize = 11.sp)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { wallpaperPicker.launch(arrayOf("image/*")) },
                            colors = ButtonDefaults.buttonColors(containerColor = p.accent),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (customWallpaperUri != null) "Cambiar imagen" else "Elegir desde galería",
                                color = Color.White,
                                fontSize = 13.5.sp
                            )
                        }

                        if (customWallpaperUri != null) {
                            OutlinedButton(
                                onClick = {
                                    customWallpaperUri = null
                                    ajustes.fondoChatUri = null
                                },
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Quitar", color = p.text, fontSize = 13.5.sp)
                            }
                        }
                    }
                }
            }

            SettingsSection("Fondos preestablecidos (10)")
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IrisChatWallpapers.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowItems.forEach { wallpaper ->
                            val isSelected = customWallpaperUri == null && selectedWallpaper == wallpaper.id
                            WallpaperPresetCard(
                                wallpaper = wallpaper,
                                isSelected = isSelected,
                                darkTheme = darkTheme,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    customWallpaperUri = null
                                    selectedWallpaper = wallpaper.id
                                    ajustes.fondoChatPreset = wallpaper.id
                                    if (wallpaper.id == 3 && darkTheme && !amoledMode) {
                                        onAmoledChange(true)
                                    } else if (wallpaper.id != 3 && amoledMode) {
                                        onAmoledChange(false)
                                    }
                                }
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun WallpaperPresetCard(
    wallpaper: IrisChatWallpaper,
    isSelected: Boolean,
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val p = LocalIrisPalette.current
    val shape = RoundedCornerShape(18.dp)

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(shape)
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) p.accent else p.outline,
                    shape = shape
                )
                .clickable(onClick = onClick)
        ) {
            IrisPresetWallpaperCanvas(
                presetIndex = wallpaper.id,
                darkTheme = darkTheme,
                modifier = Modifier.fillMaxSize()
            )

            // Mini vista previa de burbujas de chat dentro de la tarjeta
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(62.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(p.assistantBubble.copy(alpha = 0.92f))
                        .border(0.5.dp, p.outline, RoundedCornerShape(6.dp))
                )
                Box(
                    modifier = Modifier
                        .padding(start = 22.dp)
                        .width(54.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(p.userBubbleBrush)
                )
            }

            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(p.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = wallpaper.name,
            color = if (isSelected) p.text else p.muted,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = wallpaper.subtitle,
            color = p.muted.copy(alpha = 0.8f),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun copiarFondoLocalSeguro(context: Context, sourceUri: Uri): String? =
    runCatching {
        val dir = File(context.filesDir, "iris_wallpapers").apply { mkdirs() }
        val dest = File(dir, "custom_chat_bg.img")
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        if (dest.exists() && dest.length() > 0L) Uri.fromFile(dest).toString() else null
    }.getOrNull()

// --- Submenús de notificaciones, voz, multimedia y dispositivos ---

@Composable
fun NotificationsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("iris_settings_prefs", Context.MODE_PRIVATE)
    }
    var notifResponses by rememberSaveable { mutableStateOf(prefs.getBoolean("notif_responses", true)) }
    var notifReminders by rememberSaveable { mutableStateOf(prefs.getBoolean("notif_reminders", true)) }
    var notifVoiceWake by rememberSaveable { mutableStateOf(prefs.getBoolean("notif_voice_wake", true)) }
    var notifSmartSuggestions by rememberSaveable { mutableStateOf(prefs.getBoolean("notif_smart_suggestions", false)) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.systemBars)) {
        SettingsTopBar("Notificaciones", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            SettingsCard {
                SettingsToggleItem("Respuestas de Iris", notifResponses) { notifResponses = it }
                SettingsDivider()
                SettingsToggleItem("Recordatorios y tareas", notifReminders) { notifReminders = it }
                SettingsDivider()
                SettingsToggleItem("Avisos de activación por voz", notifVoiceWake) { notifVoiceWake = it }
                SettingsDivider()
                SettingsToggleItem("Sugerencias inteligentes", notifSmartSuggestions) { notifSmartSuggestions = it }
            }
        }
        SettingsSaveButton("Listo") {
            prefs.edit()
                .putBoolean("notif_responses", notifResponses)
                .putBoolean("notif_reminders", notifReminders)
                .putBoolean("notif_voice_wake", notifVoiceWake)
                .putBoolean("notif_smart_suggestions", notifSmartSuggestions)
                .apply()
            onBack()
        }
    }
}

@Composable
fun VoicePage(onImportVoice: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val ajustes = remember(context) { Ajustes(context) }
    val prefs = remember(context) {
        context.getSharedPreferences("iris_settings_prefs", Context.MODE_PRIVATE)
    }
    val voices = Ajustes.VOCES_ELEVENLABS

    var selectedVoiceId by rememberSaveable {
        mutableStateOf(ajustes.elevenLabsVoiceId)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        SettingsTopBar("Voz", onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            SettingsCard {
                voices.forEachIndexed { idx, perfil ->
                    SettingsRadioItem(
                        title = perfil.nombre,
                        subtitle = perfil.descripcion,
                        selected = selectedVoiceId == perfil.voiceId
                    ) {
                        selectedVoiceId = perfil.voiceId
                        ajustes.elevenLabsVoiceId = perfil.voiceId
                        prefs.edit()
                            .putInt("voice_selected_index", idx)
                            .putString("voice_selected_name", perfil.nombre)
                            .apply()
                    }
                    if (idx < voices.lastIndex) SettingsDivider()
                }
            }
        }
        SettingsSaveButton("Personalizar o importar voz", onImportVoice)
    }
}

@Composable
fun MultimediaPage(onBack: () -> Unit) {
    val p = LocalIrisPalette.current
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("iris_settings_prefs", Context.MODE_PRIVATE)
    }
    var audioQuality by rememberSaveable { mutableStateOf(prefs.getFloat("media_audio_quality", 0.8f)) }
    var autoPlayMedia by rememberSaveable { mutableStateOf(prefs.getBoolean("media_autoplay", true)) }
    var saveGeneratedImages by rememberSaveable { mutableStateOf(prefs.getBoolean("media_save_generated", true)) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.systemBars)) {
        SettingsTopBar("Contenido multimedia", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            SettingsCard {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Calidad de audio y respuesta", color = p.text, fontSize = 16.sp)
                        Text("${(audioQuality * 100).toInt()}%", color = p.accent, fontSize = 14.sp)
                    }
                    Slider(
                        value = audioQuality,
                        onValueChange = { audioQuality = it },
                        colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent)
                    )
                }
                SettingsDivider()
                SettingsToggleItem("Reproducción automática", autoPlayMedia) { autoPlayMedia = it }
                SettingsDivider()
                SettingsToggleItem("Guardar imágenes generadas", saveGeneratedImages) { saveGeneratedImages = it }
            }
        }
        SettingsSaveButton("Listo") {
            prefs.edit()
                .putFloat("media_audio_quality", audioQuality)
                .putBoolean("media_autoplay", autoPlayMedia)
                .putBoolean("media_save_generated", saveGeneratedImages)
                .apply()
            onBack()
        }
    }
}

@Composable
fun DevicesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("iris_settings_prefs", Context.MODE_PRIVATE)
    }
    var lockscreenVoice by rememberSaveable { mutableStateOf(prefs.getBoolean("device_lockscreen_voice", true)) }
    var autoBluetooth by rememberSaveable { mutableStateOf(prefs.getBoolean("device_auto_bluetooth", true)) }
    var syncAccessories by rememberSaveable { mutableStateOf(prefs.getBoolean("device_sync_accessories", false)) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.systemBars)) {
        SettingsTopBar("Controles de dispositivos", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            SettingsCard {
                SettingsToggleItem("Control por voz en pantalla bloqueada", lockscreenVoice) { lockscreenVoice = it }
                SettingsDivider()
                SettingsToggleItem("Audio Bluetooth automático", autoBluetooth) { autoBluetooth = it }
                SettingsDivider()
                SettingsToggleItem("Sincronizar con accesorios", syncAccessories) { syncAccessories = it }
            }
        }
        SettingsSaveButton("Listo") {
            prefs.edit()
                .putBoolean("device_lockscreen_voice", lockscreenVoice)
                .putBoolean("device_auto_bluetooth", autoBluetooth)
                .putBoolean("device_sync_accessories", syncAccessories)
                .apply()
            onBack()
        }
    }
}

// --- Iris Notebook y cuadernos digitales ---

data class NotebookEntry(
    val id: Int,
    val title: String,
    val body: String,
    val date: String,
    val pinned: Boolean = false,
    val locked: Boolean = false,
    val paperType: String = "Líneas"
)

data class NotebookAttachment(
    val id: Long = 0L,
    val uri: String,
    val name: String,
    val isImage: Boolean
)

private fun Cuaderno.aEntrada(): NotebookEntry = NotebookEntry(
    id = id.toInt(),
    title = titulo,
    body = cuerpo,
    date = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(actualizado)),
    paperType = papel
)

@Composable
fun NotebookMockupPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val memoria = remember { MemoriaLocal.get(context) }
    val scope = rememberCoroutineScope()
    var openedNoteId by rememberSaveable { mutableStateOf<Int?>(null) }
    var notes by remember { mutableStateOf<List<NotebookEntry>>(emptyList()) }
    var attachments by remember { mutableStateOf<List<NotebookAttachment>>(emptyList()) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newNotebookInput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        notes = memoria.cuadernos().map { it.aEntrada() }
    }
    LaunchedEffect(openedNoteId) {
        val id = openedNoteId
        attachments = if (id == null) {
            emptyList()
        } else {
            memoria.adjuntos(id.toLong()).mapNotNull { e ->
                e.uri?.let {
                    NotebookAttachment(
                        id = e.id,
                        uri = it,
                        name = e.nombre ?: "archivo",
                        isImage = e.tipo == MemoriaLocal.TIPO_IMAGEN
                    )
                }
            }
        }
    }

    val p = LocalIrisPalette.current

    if (openedNoteId != null) {
        val note = notes.find { it.id == openedNoteId } ?: return
        NotebookDigitalPlanner(
            note = note,
            allNotes = notes,
            attachments = attachments,
            onUpdate = { updated ->
                notes = notes.map { if (it.id == updated.id) updated else it }
                scope.launch {
                    memoria.actualizarCuaderno(
                        updated.id.toLong(),
                        updated.title,
                        updated.body,
                        updated.paperType
                    )
                }
            },
            onAddAttachments = { uris ->
                val targetId = note.id.toLong()
                scope.launch {
                    uris.forEach { uri ->
                        val mime = context.contentResolver.getType(uri)
                        val isImg = mime?.startsWith("image/") == true
                        val displayName = obtenerNombreArchivo(context, uri)
                        saveUriToIrisMedia(context, uri, if (isImg) "photo" else "file")
                        val savedUri = loadIrisMedia(context)
                            .firstOrNull { it.name == displayName }?.uri ?: uri.toString()
                        memoria.agregarEntrada(
                            cuadernoId = targetId,
                            tipo = if (isImg) MemoriaLocal.TIPO_IMAGEN else MemoriaLocal.TIPO_ARCHIVO,
                            uri = savedUri,
                            mime = mime,
                            nombre = displayName
                        )
                    }
                    attachments = memoria.adjuntos(targetId).mapNotNull { e ->
                        e.uri?.let {
                            NotebookAttachment(
                                id = e.id,
                                uri = it,
                                name = e.nombre ?: "archivo",
                                isImage = e.tipo == MemoriaLocal.TIPO_IMAGEN
                            )
                        }
                    }
                }
            },
            onRemoveAttachment = { attachmentId ->
                scope.launch {
                    memoria.eliminarEntrada(attachmentId)
                    attachments = attachments.filterNot { it.id == attachmentId }
                }
            },
            onDelete = { id ->
                notes = notes.filterNot { it.id == id }
                openedNoteId = null
                scope.launch { memoria.eliminarCuaderno(id.toLong()) }
            },
            onNavigate = { newId -> openedNoteId = newId },
            onBack = { openedNoteId = null }
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.systemBars)
        ) {
            SettingsTopBar("Mis Cuadernos", onBack)
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(notes.size, key = { notes[it].id }) { idx ->
                    val note = notes[idx]
                    Box(
                        modifier = Modifier
                            .aspectRatio(0.7f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFE2E0D8))
                            .border(1.dp, p.outline, RoundedCornerShape(14.dp))
                            .clickable { openedNoteId = note.id }
                    ) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .width(24.dp)
                                .background(Color(0xFF232234))
                                .align(Alignment.CenterStart)
                        )
                        Column(
                            modifier = Modifier.padding(start = 36.dp, top = 16.dp, end = 12.dp)
                        ) {
                            Text(
                                text = note.title,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Última mod: ${note.date}",
                                fontSize = 10.sp,
                                color = Color.DarkGray
                            )
                        }

                        if (note.pinned || note.locked) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (note.pinned) {
                                    Icon(
                                        Icons.Default.PushPin,
                                        contentDescription = "Fijado",
                                        tint = Color(0xFF333333),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                if (note.locked) {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = "Bloqueado",
                                        tint = Color(0xFF333333),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Button(
                    onClick = {
                        newNotebookInput = ""
                        showCreateDialog = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.accent)
                ) {
                    Text("Crear Cuaderno", color = Color.White)
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Nuevo cuaderno") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Escribe un nombre o describe el tema (si lo dejas vacío, se creará uno automático).",
                        fontSize = 13.sp,
                        color = p.muted
                    )
                    OutlinedTextField(
                        value = newNotebookInput,
                        onValueChange = { newNotebookInput = it },
                        singleLine = true,
                        placeholder = { Text("Ej: Recetas, Trabajo, Finanzas...") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val entrada = newNotebookInput.trim()
                        showCreateDialog = false
                        scope.launch {
                            val existente = if (entrada.isNotBlank()) {
                                memoria.buscarCuadernoPorNombre(entrada)
                            } else {
                                null
                            }
                            if (existente != null) {
                                openedNoteId = existente.id.toInt()
                            } else {
                                val tituloFinal = if (entrada.isBlank()) {
                                    "Nuevo tema ${notes.size + 1}"
                                } else {
                                    ClasificadorCuadernos.tituloDesdeEntrada(entrada)
                                }
                                val created = memoria.crearCuaderno(tituloFinal).aEntrada()
                                notes = notes + created
                                openedNoteId = created.id
                            }
                        }
                    }
                ) {
                    Text("Abrir / Crear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

private fun obtenerNombreArchivo(context: Context, uri: Uri): String {
    if (uri.scheme == "content") {
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "archivo_${System.currentTimeMillis()}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotebookDigitalPlanner(
    note: NotebookEntry,
    allNotes: List<NotebookEntry>,
    attachments: List<NotebookAttachment> = emptyList(),
    onUpdate: (NotebookEntry) -> Unit,
    onAddAttachments: (List<Uri>) -> Unit = {},
    onRemoveAttachment: (Long) -> Unit = {},
    onDelete: (Int) -> Unit,
    onNavigate: (Int) -> Unit,
    onBack: () -> Unit
) {
    var titleField by remember(note.id) { mutableStateOf(TextFieldValue(note.title)) }
    var bodyField by remember(note.id) { mutableStateOf(TextFieldValue(note.body)) }
    var paperType by remember(note.id) { mutableStateOf(note.paperType) }
    var showMenu by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<NotebookAttachment?>(null) }
    val context = LocalContext.current
    val p = LocalIrisPalette.current

    val currentOnUpdate by rememberUpdatedState(onUpdate)
    val currentNote by rememberUpdatedState(note)

    fun flushChanges() {
        val cleanTitle = titleField.text.ifBlank { currentNote.title }
        if (cleanTitle != currentNote.title ||
            bodyField.text != currentNote.body ||
            paperType != currentNote.paperType
        ) {
            currentOnUpdate(
                currentNote.copy(
                    title = cleanTitle,
                    body = bodyField.text,
                    paperType = paperType
                )
            )
        }
    }

    DisposableEffect(note.id) {
        onDispose {
            flushChanges()
        }
    }

    BackHandler {
        flushChanges()
        onBack()
    }

    LaunchedEffect(note.id, titleField.text, bodyField.text, paperType) {
        delay(450L)
        flushChanges()
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onAddAttachments(uris)
        }
    }

    val paperColors = listOf(Color(0xFFFFFFFF), Color(0xFFF9F7E8))
    val tabColors = listOf(
        Color(0xFFB5E6D8), Color(0xFFFFD1D1), Color(0xFFE5D4ED),
        Color(0xFFFFF0B3), Color(0xFFD4E4FF), Color(0xFFFFCFA1)
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFE8E5DD))
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
            .padding(top = 8.dp, bottom = 8.dp, start = 12.dp, end = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                .background(paperColors[0])
                .drawBehind {
                    val lineColor = Color(0xFFD3D3D3)
                    when (paperType) {
                        "Líneas" -> {
                            val spacing = 32.dp.toPx()
                            var y = 100.dp.toPx()
                            while (y < size.height) {
                                drawLine(
                                    color = lineColor,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 2f
                                )
                                y += spacing
                            }
                        }
                        "Cuadrícula" -> {
                            val spacing = 24.dp.toPx()
                            var y = spacing
                            while (y < size.height) {
                                drawLine(
                                    color = lineColor,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 2f
                                )
                                y += spacing
                            }
                            var x = spacing
                            while (x < size.width) {
                                drawLine(
                                    color = lineColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = 2f
                                )
                                x += spacing
                            }
                        }
                        "Puntos" -> {
                            val spacing = 24.dp.toPx()
                            var y = spacing
                            while (y < size.height) {
                                var x = spacing
                                while (x < size.width) {
                                    drawCircle(
                                        color = lineColor,
                                        radius = 2f,
                                        center = Offset(x, y)
                                    )
                                    x += spacing
                                }
                                y += spacing
                            }
                        }
                    }
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        flushChanges()
                        onBack()
                    }
                ) {
                    Icon(Icons.Outlined.Home, contentDescription = "Inicio", tint = Color.Black)
                }
                BasicTextField(
                    value = titleField,
                    onValueChange = { titleField = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = Color.Black,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    cursorBrush = SolidColor(p.accent),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                )
                IconButton(
                    onClick = { mediaPicker.launch(arrayOf("image/*", "*/*")) }
                ) {
                    Icon(
                        Icons.Default.AttachFile,
                        contentDescription = "Adjuntar imagen o archivo",
                        tint = Color.Black
                    )
                }
                IconButton(onClick = { showMenu = !showMenu }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Menú", tint = Color.Black)
                }
            }

            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    attachments.forEach { item ->
                        NotebookAttachmentThumb(
                            item = item,
                            onRemove = if (item.id > 0L) {
                                { onRemoveAttachment(item.id) }
                            } else {
                                null
                            },
                            onClick = { previewAttachment = item }
                        )
                    }
                }
            }

            BasicTextField(
                value = bodyField,
                onValueChange = { bodyField = it },
                textStyle = TextStyle(
                    color = Color(0xFF333333),
                    fontSize = 18.sp,
                    lineHeight = 28.sp
                ),
                cursorBrush = SolidColor(p.accent),
                decorationBox = { innerTextField ->
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (bodyField.text.isEmpty()) {
                            Text(
                                text = "Escribe aquí o adjunta imágenes y archivos...",
                                color = Color(0xFF999999),
                                fontSize = 16.sp
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            )
        }

        Column(
            modifier = Modifier
                .width(42.dp)
                .fillMaxHeight()
                .padding(vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.End
        ) {
            allNotes.take(12).forEachIndexed { idx, tabNote ->
                val isActive = tabNote.id == note.id
                Box(
                    modifier = Modifier
                        .fillMaxWidth(if (isActive) 1f else 0.82f)
                        .height(if (isActive) 56.dp else 42.dp)
                        .clip(RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp))
                        .background(tabColors[idx % tabColors.size])
                        .then(
                            if (isActive) {
                                Modifier.border(
                                    width = 2.dp,
                                    color = p.accent,
                                    shape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp)
                                )
                            } else {
                                Modifier
                            }
                        )
                        .clickable {
                            if (!isActive) {
                                flushChanges()
                                onNavigate(tabNote.id)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${idx + 1}",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium
                        )
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(p.accent)
                            )
                        }
                    }
                }
            }
        }
    }

    previewAttachment?.let { selected ->
        Dialog(
            onDismissRequest = { previewAttachment = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xEE000000), Color(0xFF111111)),
                            startY = 0f,
                            endY = 1200f
                        )
                    )
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                val fullBitmap = if (selected.isImage) rememberUriBitmap(selected.uri, 1280).bitmap else null
                if (fullBitmap != null) {
                    Image(
                        bitmap = fullBitmap,
                        contentDescription = selected.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.InsertDriveFile,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(selected.name, color = Color.White, fontSize = 16.sp)
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                runCatching {
                                    val parsed = Uri.parse(selected.uri)
                                    val shareUri = if (parsed.scheme == "file" && parsed.path != null) {
                                        FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.archivos",
                                            File(parsed.path!!)
                                        )
                                    } else {
                                        parsed
                                    }
                                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(shareUri, context.contentResolver.getType(shareUri) ?: "*/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(viewIntent, "Abrir archivo"))
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "No hay una app disponible para abrir este archivo",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        ) {
                            Text("Abrir con app externa")
                        }
                    }
                }
                IconButton(
                    onClick = { previewAttachment = null },
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Cerrar vista previa", tint = Color.White)
                }
            }
        }
    }

    if (showMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMenu = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Tipo de papel", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Lisa", "Líneas", "Cuadrícula", "Puntos").forEach { type ->
                        val selected = paperType == type
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) p.accent else MaterialTheme.colorScheme.background)
                                .clickable {
                                    paperType = type
                                    onUpdate(
                                        note.copy(
                                            title = titleField.text.ifBlank { note.title },
                                            body = bodyField.text,
                                            paperType = type
                                        )
                                    )
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(type, color = if (selected) Color.White else p.text, fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        showMenu = false
                        mediaPicker.launch(arrayOf("image/*", "*/*"))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Adjuntar imagen o archivo")
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        onDelete(note.id)
                        showMenu = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Eliminar cuaderno", color = Color.White)
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun NotebookAttachmentThumb(
    item: NotebookAttachment,
    onRemove: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(10.dp)
    val bitmap = if (item.isImage) rememberUriBitmap(item.uri, 240).bitmap else null
    Box(
        modifier = Modifier
            .size(76.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .border(1.dp, Color(0xFFD3D3D3), shape)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(Color(0xFFEDEBE3))
                    .border(1.dp, Color(0xFFD3D3D3), shape)
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.InsertDriveFile, contentDescription = null, tint = Color(0xFF555555))
                Text(
                    text = item.name,
                    color = Color(0xFF333333),
                    fontSize = 9.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onRemove != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Quitar adjunto",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

// --- Componentes reutilizables de configuración ---

@Composable
fun SettingsTopBar(title: String, onBack: () -> Unit) {
    val p = LocalIrisPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.Default.ArrowBack, contentDescription = "Volver", tint = p.text)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            color = p.text,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun SettingsSection(title: String) {
    val p = LocalIrisPalette.current
    Text(
        text = title,
        color = p.accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp)
    )
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    val p = LocalIrisPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(p.card)
            .border(1.dp, p.outline, RoundedCornerShape(22.dp)),
        content = content
    )
}

@Composable
fun SettingsItem(title: String, subtitle: String? = null, icon: ImageVector, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = p.text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.text, fontSize = 16.sp)
            if (subtitle != null) {
                Text(subtitle, color = p.muted, fontSize = 13.sp)
            }
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = p.muted)
    }
}

@Composable
fun SettingsToggleItem(title: String, checked: Boolean) {
    val p = LocalIrisPalette.current
    var isChecked by remember { mutableStateOf(checked) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { isChecked = !isChecked }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = p.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = isChecked,
            onCheckedChange = { isChecked = it },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = p.accent,
                uncheckedThumbColor = p.muted,
                uncheckedTrackColor = Color(0xFF39304D)
            )
        )
    }
}

@Composable
fun SettingsToggleItem(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = LocalIrisPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = p.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = p.accent,
                uncheckedThumbColor = p.muted,
                uncheckedTrackColor = Color(0xFF39304D)
            )
        )
    }
}

@Composable
fun SettingsRadioItem(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.text, fontSize = 16.sp)
            Text(subtitle, color = p.muted, fontSize = 13.sp)
        }
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = p.accent, unselectedColor = p.muted)
        )
    }
}

@Composable
fun SettingsDivider() {
    val p = LocalIrisPalette.current
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = p.outline)
}

@Composable
fun SettingsSaveButton(title: String, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(p.userBubbleBrush)
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}
