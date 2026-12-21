package com.miasistente.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import com.miasistente.app.data.rememberChatWallpaperConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class SavedChatAttachment(
    val uri: String,
    val name: String,
    val mime: String? = null,
    val sizeBytes: Long? = null
)

data class SavedChatMessage(
    val text: String,
    val fromUser: Boolean,
    val attachments: List<SavedChatAttachment> = emptyList()
) {
    val attachment: SavedChatAttachment? get() = attachments.firstOrNull()
}

data class SavedConversation(
    val id: String,
    val title: String,
    val updatedAt: String,
    val messages: List<SavedChatMessage>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IrisScreen(
    userName: String? = null,
    profilePhoto: String? = null,
    userEmail: String? = null,
    avatarEnabled: Boolean = false,
    darkTheme: Boolean = true,
    amoledMode: Boolean = false,
    onDarkThemeChange: (Boolean) -> Unit = {},
    onAmoledChange: (Boolean) -> Unit = {},
    messages: MutableList<ChatMessage>,
    conversations: List<SavedConversation> = emptyList(),
    activeConversationId: String = "",
    onSelectConversation: (SavedConversation) -> Unit = {},
    onDeleteConversation: (String) -> Unit = {},
    isThinking: Boolean = false,
    isSpeaking: Boolean = false,
    speakingMessageText: String? = null,
    micActive: Boolean = false,
    micPulse: Boolean = false,
    voiceStatus: String? = null,
    permissionPrompt: PermissionPrompt? = null,
    pendingAttachments: List<ChatAttachment> = emptyList(),
    onRemoveAttachment: (Int) -> Unit = {},
    onPermissionConfirm: () -> Unit = {},
    onPermissionDismiss: () -> Unit = {},
    onAvatarChanged: (Boolean) -> Unit = {},
    onSend: (String) -> Unit = {},
    onVoice: () -> Unit = {},
    onSpeakMessage: (String) -> Unit = {},
    onStopSpeaking: () -> Unit = {},
    onAttach: () -> Unit = {},
    onPhotoSelected: (Uri) -> Unit = {},
    onAction: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val palette = when {
        !darkTheme -> IrisLightPalette
        amoledMode -> IrisAmoledPalette
        else -> IrisDarkPalette
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val outerOnStopSpeaking = onStopSpeaking

    var message by rememberSaveable { mutableStateOf("") }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var settingsInitialPage by rememberSaveable { mutableStateOf("main") }
    var showAttachMenu by rememberSaveable { mutableStateOf(false) }
    var showIrisGallery by rememberSaveable { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }

    var lastPromptWasVoice by rememberSaveable { mutableStateOf(false) }
    var showStopVoicePill by remember { mutableStateOf(false) }

    var liveListening by remember { mutableStateOf(false) }
    var liveTranscript by remember { mutableStateOf<String?>(null) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    LaunchedEffect(isSpeaking, isThinking, lastPromptWasVoice, messages.size) {
        val ultimoMensaje = messages.lastOrNull()
        val esError = ultimoMensaje != null && !ultimoMensaje.fromUser && esMensajeDeError(ultimoMensaje.text)
        if (isSpeaking && !esError) {
            showStopVoicePill = true
        } else {
            showStopVoicePill = false
            if (!isThinking && !isSpeaking) {
                lastPromptWasVoice = false
            }
        }
    }

    fun stopSpeechRecognition() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
        liveListening = false
        liveTranscript = null
    }

    DisposableEffect(Unit) {
        onDispose { stopSpeechRecognition() }
    }

    fun submitUserPrompt(rawText: String, fromVoice: Boolean) {
        val clean = rawText.trim()
        if (clean.isEmpty() && pendingAttachments.isEmpty()) return
        lastPromptWasVoice = fromVoice
        onAction(if (fromVoice) "tts_voice_mode" else "tts_text_mode")
        if (!fromVoice) {
            onStopSpeaking()
            onAction("stop_speaking")
        }
        onSend(clean)
        message = ""
    }

    fun startLiveSpeechRecognition() {
        focusManager.clearFocus()
        if (liveListening) {
            stopSpeechRecognition()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            lastPromptWasVoice = true
            onVoice()
            return
        }

        stopSpeechRecognition()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = recognizer
        liveListening = true
        liveTranscript = "Escuchando..."

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { liveTranscript = "Escuchando..." }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { liveListening = false }
            override fun onError(error: Int) {
                val partial = liveTranscript?.takeIf { it != "Escuchando..." }?.trim()
                stopSpeechRecognition()
                if (!partial.isNullOrEmpty()) submitUserPrompt(partial, fromVoice = true)
            }
            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val finalText = matches?.firstOrNull()?.trim() ?: liveTranscript?.takeIf { it != "Escuchando..." }?.trim()
                stopSpeechRecognition()
                if (!finalText.isNullOrEmpty()) submitUserPrompt(finalText, fromVoice = true)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!partial.isNullOrEmpty()) liveTranscript = partial
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-VE")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }
        recognizer.startListening(intent)
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startLiveSpeechRecognition()
    }

    fun handleMicTap() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) startLiveSpeechRecognition() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun handle(action: String) {
        when (action) {
            "settings" -> {
                focusManager.clearFocus()
                settingsInitialPage = "main"
                showSettings = true
            }
            "gallery" -> {
                focusManager.clearFocus()
                showIrisGallery = true
            }
            "new_chat" -> {
                focusManager.clearFocus()
                onAction("new_chat")
            }
            "about", "privacy", "account" -> dialog = action
            else -> onAction(action)
        }
    }

    fun navigate(action: String) {
        scope.launch {
            drawerState.close()
            handle(action)
        }
    }

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            secondary = palette.neonBlue,
            background = if (amoledMode) Color.Black else Color(0xFF080C21),
            surface = if (amoledMode) Color(0xFF101018) else Color(0xFF1D1B36),
            surfaceVariant = if (amoledMode) Color(0xFF181926) else Color(0xFF262144),
            onSurface = palette.text,
            onBackground = palette.text,
            outline = palette.outline
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            secondary = palette.neonBlue,
            background = Color(0xFFF8F6FF),
            surface = Color.White,
            surfaceVariant = Color(0xFFF2EEFD),
            onSurface = palette.text,
            onBackground = palette.text,
            outline = palette.outline
        )
    }

    CompositionLocalProvider(LocalIrisPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, typography = IrisTypography) {
            Box(Modifier.fillMaxSize()) {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    scrimColor = palette.scrim,
                    drawerContent = {
                        ModalDrawerSheet(
                            modifier = Modifier
                                .width(320.dp)
                                .fillMaxHeight(),
                            drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                            drawerContainerColor = Color.Transparent,
                            windowInsets = WindowInsets(0, 0, 0, 0)
                        ) {
                            IrisDrawer(
                                userName = userName,
                                profilePhoto = profilePhoto,
                                userEmail = userEmail,
                                conversations = conversations,
                                activeConversationId = activeConversationId,
                                onSelectConversation = { conv ->
                                    scope.launch {
                                        drawerState.close()
                                        onSelectConversation(conv)
                                    }
                                },
                                onDeleteConversation = { convId ->
                                    onDeleteConversation(convId)
                                },
                                onAction = ::navigate
                            )
                        }
                    }
                ) {
                    val effectiveMicActive = liveListening || micActive
                    val effectiveStatus = liveTranscript ?: voiceStatus

                    IrisMain(
                        userName = userName,
                        messages = messages,
                        isThinking = isThinking,
                        isSpeaking = isSpeaking,
                        speakingMessageText = speakingMessageText,
                        showStopSpeaking = showStopVoicePill,
                        micActive = effectiveMicActive,
                        micPulse = liveListening || micPulse,
                        voiceStatus = effectiveStatus,
                        message = message,
                        pendingAttachments = pendingAttachments,
                        onRemoveAttachment = onRemoveAttachment,
                        darkTheme = darkTheme,
                        amoledMode = amoledMode,
                        onMessageChange = { message = it },
                        onOpenDrawer = {
                            focusManager.clearFocus()
                            scope.launch { drawerState.open() }
                        },
                        onNewChat = { handle("new_chat") },
                        onAttach = {
                            focusManager.clearFocus()
                            showAttachMenu = true
                        },
                        onVoice = ::handleMicTap,
                        onSpeakMessage = onSpeakMessage,
                        onStopSpeaking = {
                            showStopVoicePill = false
                            lastPromptWasVoice = false
                            outerOnStopSpeaking()
                            onAction("stop_speaking")
                        },
                        onSend = { submitUserPrompt(message, fromVoice = false) }
                    )
                }

                AnimatedVisibility(
                    visible = showSettings,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut()
                ) {
                    IrisSettingsScreen(
                        darkTheme = darkTheme,
                        amoledMode = amoledMode,
                        onDarkThemeChange = onDarkThemeChange,
                        onAmoledChange = onAmoledChange,
                        avatarEnabled = avatarEnabled,
                        onAvatarChanged = onAvatarChanged,
                        initialPage = settingsInitialPage,
                        onBack = { showSettings = false },
                        onAction = { handle(it) }
                    )
                }

                AnimatedVisibility(
                    visible = showIrisGallery,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut()
                ) {
                    IrisGalleryScreen(onBack = { showIrisGallery = false })
                }

                var lastPrompt by remember { mutableStateOf<PermissionPrompt?>(null) }
                SideEffect { if (permissionPrompt != null) lastPrompt = permissionPrompt }
                val shownPrompt = permissionPrompt ?: lastPrompt
                AnimatedVisibility(
                    visible = permissionPrompt != null,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(start = 20.dp, end = 20.dp, bottom = 88.dp),
                    enter = slideInVertically { it / 2 } + fadeIn(),
                    exit = slideOutVertically { it / 2 } + fadeOut()
                ) {
                    if (shownPrompt != null) {
                        PermissionCard(
                            prompt = shownPrompt,
                            onConfirm = onPermissionConfirm,
                            onDismiss = onPermissionDismiss
                        )
                    }
                }

                if (showAttachMenu) {
                    AttachBottomSheet(
                        onDismissRequest = { showAttachMenu = false },
                        onPhotos = {
                            showAttachMenu = false
                            onAction("open_photos")
                        },
                        onCamera = {
                            showAttachMenu = false
                            onAction("open_camera")
                        },
                        onFiles = {
                            showAttachMenu = false
                            onAction("open_files")
                            onAttach()
                        },
                        onDrive = {
                            showAttachMenu = false
                            onAction("open_drive")
                        },
                        onNotebooks = {
                            showAttachMenu = false
                            settingsInitialPage = "notebook"
                            showSettings = true
                        },
                        onMap = {
                            showAttachMenu = false
                            onAction("use_gps_location")
                        },
                        onQuickAction = { action ->
                            showAttachMenu = false
                            message = action
                        },
                        onPhotoSelected = { uri ->
                            showAttachMenu = false
                            onPhotoSelected(uri)
                        }
                    )
                }

                dialog?.let { dialogType ->
                    val (title, body) = when (dialogType) {
                        "about" -> "Acerca de Iris" to "Asistente híbrido con ejecución local LiteRT-LM y capacidades en la nube."
                        "privacy" -> "Privacidad" to "Tus cuadernos y modelos locales permanecen almacenados en tu dispositivo."
                        "account" -> "Cuenta" to (userEmail ?: "Sesión local activa en Iris.")
                        else -> "Iris" to ""
                    }
                    InfoDialog(title = title, text = body) { dialog = null }
                }
            }

            BackHandler(enabled = showIrisGallery) { showIrisGallery = false }
            BackHandler(enabled = showSettings && !showIrisGallery) { showSettings = false }
        }
    }
}

private fun esMensajeDeError(texto: String): Boolean {
    val t = texto.trim()
    return t.startsWith("Estoy atendiendo") ||
        t.startsWith("No pude ") ||
        t.startsWith("Ahora mismo no tengo") ||
        t.startsWith("Mi servicio de inteligencia") ||
        t.startsWith("Tuve un problema") ||
        t.startsWith("No tengo autorización") ||
        t.startsWith("La consulta tardó") ||
        t.startsWith("Error:")
}

@Composable
private fun InfoDialog(title: String, text: String, onDismiss: () -> Unit) {
    val p = LocalIrisPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar", color = p.accent) } }
    )
}

@Composable
private fun IrisMain(
    userName: String?,
    messages: List<ChatMessage>,
    isThinking: Boolean,
    isSpeaking: Boolean,
    speakingMessageText: String?,
    showStopSpeaking: Boolean,
    micActive: Boolean,
    micPulse: Boolean,
    voiceStatus: String?,
    message: String,
    pendingAttachments: List<ChatAttachment>,
    onRemoveAttachment: (Int) -> Unit,
    darkTheme: Boolean,
    amoledMode: Boolean,
    onMessageChange: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onSpeakMessage: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    onSend: () -> Unit
) {
    val context = LocalContext.current
    val p = LocalIrisPalette.current
    val hasContent = messages.isNotEmpty() || isThinking
    val listState = rememberLazyListState()
    val wallpaperConfig by rememberChatWallpaperConfig(context)

    val isScrolled by remember(hasContent) {
        derivedStateOf {
            hasContent && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 14)
        }
    }
    val headerBackdropProgress by animateFloatAsState(
        targetValue = if (isScrolled) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "header-scroll-backdrop"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // Capa 1: Fondo dinámico del chat (Imagen personalizada > AMOLED forzado > Uno de los 10 presets)
        ChatWallpaperLayer(
            customUri = wallpaperConfig.customImageUri,
            presetIndex = wallpaperConfig.presetIndex,
            darkTheme = darkTheme,
            amoledMode = amoledMode
        )

        // Capa 2: Área de mensajes que se desplaza limpiamente debajo de la cabecera translúcida
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .clipToBounds()
        ) {
            if (!hasContent) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 64.dp, bottom = 92.dp, start = 20.dp, end = 20.dp)
                ) {
                    IrisWelcome(userName)
                }
            } else {
                IrisChatList(
                    listState = listState,
                    messages = messages,
                    isThinking = isThinking,
                    isSpeaking = isSpeaking,
                    speakingMessageText = speakingMessageText,
                    onSpeakMessage = onSpeakMessage,
                    onStopSpeaking = onStopSpeaking
                )
            }
        }

        // Capa 3: Cabecera semitransparente dinámica con desenfoque progresivo en capa separada
        IrisTopHeader(
            backdropProgress = headerBackdropProgress,
            hasConversation = hasContent,
            micActive = micActive,
            onOpenDrawer = onOpenDrawer,
            onNewChat = onNewChat,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Capa 4: Controles inferiores flotantes (píldora detener voz, estado de voz, adjuntos y compositor)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            if (showStopSpeaking) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .background(p.card)
                        .border(1.dp, p.accent.copy(alpha = 0.75f), CircleShape)
                        .clickable(onClick = onStopSpeaking)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.StopCircle,
                        contentDescription = "Detener voz",
                        tint = p.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Detener a Iris", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (voiceStatus != null) {
                Text(
                    text = voiceStatus,
                    color = p.accent,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                        .clip(CircleShape)
                        .background(p.card.copy(alpha = 0.94f))
                        .border(1.dp, p.outline, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            if (pendingAttachments.isNotEmpty()) {
                PendingAttachmentsRow(
                    attachments = pendingAttachments,
                    onRemove = onRemoveAttachment,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            IrisComposer(
                value = message,
                hasAttachment = pendingAttachments.isNotEmpty(),
                onValueChange = onMessageChange,
                micActive = micActive,
                micPulse = micPulse,
                onAttach = onAttach,
                onVoice = onVoice,
                onSend = onSend
            )

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ChatWallpaperLayer(
    customUri: String?,
    presetIndex: Int,
    darkTheme: Boolean,
    amoledMode: Boolean
) {
    val customBitmapResult = rememberUriBitmap(customUri, 1440)
    val customBitmap = customBitmapResult.bitmap

    Box(modifier = Modifier.fillMaxSize()) {
        if (customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Velo adaptativo de contraste para asegurar legibilidad de todas las burbujas
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (darkTheme) Color.Black.copy(alpha = 0.44f)
                        else Color.White.copy(alpha = 0.36f)
                    )
            )
        } else {
            val effectivePreset = if (darkTheme && amoledMode) 3 else presetIndex
            IrisPresetWallpaperCanvas(
                presetIndex = effectivePreset,
                darkTheme = darkTheme,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun IrisTopHeader(
    backdropProgress: Float,
    hasConversation: Boolean,
    micActive: Boolean,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalIrisPalette.current
    val glassAlpha = if (p.isDark) 0.76f * backdropProgress else 0.84f * backdropProgress

    Box(modifier = modifier.fillMaxWidth()) {
        // Capa de fondo translúcida independiente (desenfoque seguro en API 31+, scrim multicapa en < 31)
        if (backdropProgress > 0.01f) {
            val glassModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .matchParentSize()
                    .blur((14.dp * backdropProgress))
                    .background(p.headerGlass.copy(alpha = glassAlpha))
            } else {
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                p.headerGlass.copy(alpha = (glassAlpha + 0.14f).coerceAtMost(0.95f)),
                                p.headerGlass.copy(alpha = glassAlpha)
                            )
                        )
                    )
            }

            Box(modifier = glassModifier)

            // Filete inferior sutil que aparece progresivamente al hacer scroll
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                p.neonBlue.copy(alpha = 0.32f * backdropProgress),
                                p.neonPurple.copy(alpha = 0.36f * backdropProgress),
                                Color.Transparent
                            )
                        )
                    )
            )
        }

        // Contenido en primer plano siempre 100% nítido
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (backdropProgress > 0.15f) Color.Transparent
                        else p.card.copy(alpha = if (p.isDark) 0.55f else 0.72f)
                    )
                    .border(
                        width = 1.dp,
                        color = if (backdropProgress > 0.15f) Color.Transparent else p.outline,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .clickable(role = Role.Button, onClickLabel = "Abrir menú", onClick = onOpenDrawer)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = null,
                    tint = p.muted,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(9.dp))
                IrisSolidLogo(modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Iris",
                    color = p.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )
                if (micActive) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF84E9A5))
                    )
                }
            }

            if (hasConversation) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(p.card.copy(alpha = if (p.isDark) 0.78f else 0.88f))
                        .border(1.dp, p.outline, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Nueva conversación", onClick = onNewChat),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.EditNote,
                        contentDescription = "Nueva conversación",
                        tint = p.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingAttachmentsRow(
    attachments: List<ChatAttachment>,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalIrisPalette.current
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Adjuntos (${attachments.size}/5)",
            color = p.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            attachments.forEachIndexed { index, attachment ->
                PendingAttachmentThumbnail(
                    attachment = attachment,
                    onRemove = { onRemove(index) }
                )
            }
        }
    }
}

@Composable
private fun PendingAttachmentThumbnail(
    attachment: ChatAttachment,
    onRemove: () -> Unit
) {
    val p = LocalIrisPalette.current
    val shape = RoundedCornerShape(14.dp)
    val thumbResult = if (attachment.isImage) rememberUriBitmap(attachment.uri, 180) else null

    Box(
        modifier = Modifier
            .size(width = 96.dp, height = 74.dp)
            .clip(shape)
            .background(p.card)
            .border(1.dp, p.accent.copy(alpha = 0.55f), shape)
    ) {
        val btm = thumbResult?.bitmap
        if (btm != null) {
            Image(
                bitmap = btm,
                contentDescription = attachment.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = if (attachment.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = p.accent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = attachment.name,
                    color = p.text,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(role = Role.Button, onClickLabel = "Quitar adjunto", onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Quitar adjunto",
                tint = Color.White,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

@Composable
private fun IrisWelcome(userName: String?) {
    val p = LocalIrisPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        IrisLogo(modifier = Modifier.size(108.dp))
        Spacer(Modifier.height(26.dp))
        Text(
            text = userName?.takeIf { it.isNotBlank() }?.let { "Hola, $it." } ?: "Hola.",
            color = p.muted,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(10.dp))
        Text("¿Qué tienes en mente?", color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Un espacio para tus ideas.", color = p.muted, fontSize = 13.5.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IrisChatList(
    listState: LazyListState,
    messages: List<ChatMessage>,
    isThinking: Boolean,
    isSpeaking: Boolean,
    speakingMessageText: String?,
    onSpeakMessage: (String) -> Unit,
    onStopSpeaking: () -> Unit
) {
    val total = messages.size + if (isThinking) 1 else 0
    val currentTotal by rememberUpdatedState(total)
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime

    LaunchedEffect(total, messages.lastOrNull()?.text) {
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    LaunchedEffect(listState, density) {
        snapshotFlow { imeInsets.getBottom(density) > 0 }
            .distinctUntilChanged()
            .collect { tecladoAbierto ->
                if (tecladoAbierto && currentTotal > 0) {
                    listState.animateScrollToItem(currentTotal - 1)
                }
            }
    }

    LazyColumn(
        state = listState,
        userScrollEnabled = true,
        modifier = Modifier
            .fillMaxSize()
            .imeNestedScroll(),
        contentPadding = PaddingValues(top = 68.dp, bottom = 108.dp, start = 16.dp, end = 16.dp)
    ) {
        itemsIndexed(messages, key = { _, msg -> msg.id }) { index, message ->
            val prevFromSameSender = index > 0 && messages[index - 1].fromUser == message.fromUser
            val nextFromSameSender = index < messages.lastIndex && messages[index + 1].fromUser == message.fromUser
            val topGap = if (index == 0) 0.dp else if (prevFromSameSender) 4.dp else 14.dp

            val isSpeakingThis = !message.fromUser &&
                isSpeaking &&
                speakingMessageText == message.text

            Box(modifier = Modifier.padding(top = topGap)) {
                ChatBubble(
                    text = message.text,
                    fromUser = message.fromUser,
                    attachments = message.attachments,
                    showAssistantHeader = !message.fromUser && !prevFromSameSender,
                    compactTopCorner = prevFromSameSender,
                    compactBottomCorner = nextFromSameSender,
                    isSpeakingThis = isSpeakingThis,
                    onSpeakClick = {
                        if (isSpeakingThis) onStopSpeaking() else onSpeakMessage(message.text)
                    }
                )
            }
        }
        if (isThinking) {
            item(key = "thinking") {
                val topGap = if (messages.isEmpty()) 0.dp else if (!messages.last().fromUser) 6.dp else 14.dp
                Box(modifier = Modifier.padding(top = topGap)) {
                    IrisThinkingBubble()
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    text: String,
    fromUser: Boolean,
    attachments: List<ChatAttachment>,
    showAssistantHeader: Boolean = true,
    compactTopCorner: Boolean = false,
    compactBottomCorner: Boolean = false,
    isSpeakingThis: Boolean = false,
    onSpeakClick: () -> Unit = {}
) {
    val p = LocalIrisPalette.current
    val clipboard = LocalClipboardManager.current
    var copiedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1600L)
            copiedFeedback = false
        }
    }

    val shape = if (fromUser) {
        RoundedCornerShape(
            topStart = 20.dp,
            topEnd = if (compactTopCorner) 10.dp else 20.dp,
            bottomStart = 20.dp,
            bottomEnd = if (compactBottomCorner) 10.dp else 6.dp
        )
    } else {
        RoundedCornerShape(
            topStart = if (compactTopCorner) 10.dp else 20.dp,
            topEnd = 20.dp,
            bottomStart = if (compactBottomCorner) 10.dp else 6.dp,
            bottomEnd = 20.dp
        )
    }

    val hasAttachments = attachments.isNotEmpty()
    val textColor = if (fromUser) Color.White else p.text
    val bubbleBorder = if (fromUser) {
        Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), shape)
    } else {
        Modifier.border(1.dp, p.outline, shape)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 316.dp)
                .shadow(
                    elevation = if (p.isAmoled) 0.dp else 3.dp,
                    shape = shape,
                    ambientColor = if (fromUser) p.neonPurple.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.18f),
                    spotColor = if (fromUser) p.neonBlue.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.18f)
                )
                .clip(shape)
                .background(if (fromUser) p.userBubbleBrush else SolidColor(p.assistantBubble))
                .then(bubbleBorder)
                .padding(
                    horizontal = if (hasAttachments) 9.dp else 15.dp,
                    vertical = if (hasAttachments) 9.dp else 11.dp
                )
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (showAssistantHeader) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = if (hasAttachments) Modifier.padding(horizontal = 4.dp) else Modifier
                    ) {
                        IrisSolidLogo(modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Iris",
                            color = p.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.2.sp
                        )
                    }
                }

                if (attachments.size == 1) {
                    AttachmentPreview(attachments.first(), onAccent = fromUser)
                } else if (attachments.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        attachments.forEach { item ->
                            AttachmentPreview(item, onAccent = fromUser)
                        }
                    }
                }

                if (text.isNotBlank()) {
                    Text(
                        text = text,
                        color = textColor,
                        fontSize = 14.5.sp,
                        lineHeight = 20.5.sp,
                        modifier = if (hasAttachments) Modifier.padding(horizontal = 6.dp, vertical = 2.dp) else Modifier
                    )
                }

                if (!fromUser && text.isNotBlank()) {
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (isSpeakingThis) p.accent.copy(alpha = 0.18f)
                                    else Color.Transparent
                                )
                                .clickable(role = Role.Button, onClick = onSpeakClick)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isSpeakingThis) Icons.Default.StopCircle else Icons.Outlined.VolumeUp,
                                contentDescription = if (isSpeakingThis) "Detener lectura" else "Leer en voz alta",
                                tint = if (isSpeakingThis) p.accent else p.muted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isSpeakingThis) "Detener" else "Escuchar",
                                color = if (isSpeakingThis) p.accent else p.muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    clipboard.setText(AnnotatedString(text))
                                    copiedFeedback = true
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (copiedFeedback) Icons.Default.Check else Icons.Outlined.ContentCopy,
                                contentDescription = "Copiar respuesta",
                                tint = if (copiedFeedback) Color(0xFF84E9A5) else p.muted,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (copiedFeedback) "Copiado" else "Copiar",
                                color = if (copiedFeedback) Color(0xFF84E9A5) else p.muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Indicador dinámico de procesamiento con animación orbital y frases que rotan suavemente. */
@Composable
private fun IrisThinkingBubble() {
    val p = LocalIrisPalette.current
    val shape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomStart = 6.dp,
        bottomEnd = 20.dp
    )

    val statusPhrases = remember {
        listOf(
            "Analizando tu solicitud…",
            "Procesando información…",
            "Preparando una respuesta…",
            "Organizando los detalles…"
        )
    }
    var phraseIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(2200L)
            phraseIndex = (phraseIndex + 1) % statusPhrases.size
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "iris_thinking_orbital")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_angle"
    )
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.78f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "core_pulse"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(shape)
                .background(p.assistantBubble)
                .border(
                    width = 1.dp,
                    brush = Brush.horizontalGradient(
                        listOf(
                            p.neonBlue.copy(alpha = 0.45f),
                            p.neonPurple.copy(alpha = 0.45f),
                            p.outline
                        )
                    ),
                    shape = shape
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Animación orbital compacta a la izquierda
            Canvas(modifier = Modifier.size(26.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val orbitRadius = size.minDimension * 0.34f

                // Halo suave de fondo
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(p.accent.copy(alpha = 0.24f), Color.Transparent),
                        center = center,
                        radius = size.minDimension * 0.5f
                    ),
                    radius = size.minDimension * 0.5f,
                    center = center
                )

                // Núcleo central pulsante
                drawCircle(
                    color = p.accent,
                    radius = 2.8.dp.toPx() * pulseScale,
                    center = center
                )

                // 3 nodos luminosos orbitando en desfase
                val nodeColors = listOf(p.neonBlue, p.accent, p.neonPurple)
                nodeColors.forEachIndexed { idx, color ->
                    val phase = orbitAngle + (idx * (2f * PI / 3f)).toFloat()
                    val nodeCenter = Offset(
                        x = center.x + cos(phase) * orbitRadius,
                        y = center.y + sin(phase) * orbitRadius
                    )
                    drawCircle(
                        color = color,
                        radius = 2.3.dp.toPx(),
                        center = nodeCenter
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            // Texto dinámico a la derecha con transición suave
            AnimatedContent(
                targetState = statusPhrases[phraseIndex],
                transitionSpec = {
                    (fadeIn(tween(260)) + slideInVertically { it / 3 })
                        .togetherWith(fadeOut(tween(200)) + slideOutVertically { -it / 3 })
                },
                label = "thinking_phrase_transition"
            ) { currentPhrase ->
                Text(
                    text = currentPhrase,
                    color = p.text.copy(alpha = 0.90f),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun IrisComposer(
    value: String,
    hasAttachment: Boolean = false,
    onValueChange: (String) -> Unit,
    micActive: Boolean,
    micPulse: Boolean,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onSend: () -> Unit
) {
    val p = LocalIrisPalette.current
    val shape = RoundedCornerShape(28.dp)
    val canSend = value.isNotBlank() || hasAttachment

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (p.isAmoled) 0.dp else 8.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.25f)
            )
            .clip(shape)
            .background(p.composer)
            .border(
                width = 1.dp,
                color = if (canSend) p.accent.copy(alpha = 0.55f) else p.outline,
                shape = shape
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        IconButton(onClick = onAttach) {
            Icon(Icons.Default.Add, contentDescription = "Adjuntar", tint = p.muted)
        }

        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp, vertical = 14.dp),
            textStyle = TextStyle(color = p.text, fontSize = 14.5.sp),
            cursorBrush = SolidColor(p.accent),
            maxLines = 4,
            decorationBox = { innerTextField ->
                Box {
                    if (value.isEmpty()) Text("Pregúntale algo a Iris...", color = p.muted, fontSize = 14.5.sp)
                    innerTextField()
                }
            }
        )

        AnimatedContent(
            targetState = canSend,
            transitionSpec = {
                (fadeIn(animationSpec = tween(150)) + scaleIn(initialScale = 0.85f))
                    .togetherWith(fadeOut(animationSpec = tween(150)) + scaleOut(targetScale = 0.85f))
            },
            label = "composer-action-button"
        ) { showSend ->
            if (showSend) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(p.userBubbleBrush)
                        .clickable(role = Role.Button, onClickLabel = "Enviar", onClick = onSend),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = "Enviar", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            } else {
                MicButton(active = micActive, pulsing = micPulse, onClick = onVoice)
            }
        }
    }
}

@Composable
private fun MicButton(active: Boolean, pulsing: Boolean, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    val transition = rememberInfiniteTransition(label = "mic")
    val pulse by transition.animateFloat(
        1f,
        1.15f,
        infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "mic-pulse"
    )
    val scale = if (pulsing) pulse else 1f

    Box(
        modifier = Modifier
            .size(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (active) p.userBubbleBrush else SolidColor(Color.Transparent))
            .clickable(role = Role.Button, onClickLabel = if (active) "Desactivar micrófono" else "Activar micrófono", onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.Mic,
            contentDescription = if (active) "Micrófono activo" else "Hablar con Iris",
            tint = if (active) Color.White else p.text,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun IrisDrawer(
    userName: String?,
    profilePhoto: String?,
    userEmail: String?,
    conversations: List<SavedConversation>,
    activeConversationId: String,
    onSelectConversation: (SavedConversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onAction: (String) -> Unit
) {
    val p = LocalIrisPalette.current
    val photo = rememberUriBitmap(profilePhoto, 160).bitmap

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (p.isAmoled) Color.Black else p.headerGlass)
            .border(
                width = 1.dp,
                color = p.outline,
                shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)
            )
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IrisSolidLogo(Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp))
                Text("Iris", color = p.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.height(24.dp))

            if (userName.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(p.userBubbleBrush)
                        .clickable(role = Role.Button, onClickLabel = "Iniciar sesión") { onAction("sign_in") }
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Iniciar sesión", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.ArrowOutward, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button) { onAction("account") }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (photo != null) {
                        Image(bitmap = photo, contentDescription = "Perfil", contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(CircleShape))
                    } else {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Person, null, tint = p.text)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(userName, color = p.text, fontWeight = FontWeight.SemiBold)
                        Text(userEmail ?: "Tu espacio personal", color = p.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Default.ExpandMore, null, tint = p.muted)
                }
            }

            Spacer(Modifier.height(20.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DrawerAction("Buscar", "Chats y archivos", Icons.Default.Search, Modifier.weight(1f)) { onAction("search") }
                DrawerAction("Galería", "Contenido de Iris", Icons.Default.PhotoLibrary, Modifier.weight(1f)) { onAction("gallery") }
            }

            DrawerSectionTitle("General")
            DrawerItem("Nueva conversación", Icons.Default.Edit) { onAction("new_chat") }

            if (conversations.isNotEmpty()) {
                DrawerSectionTitle("Conversaciones")
                conversations.forEach { conv ->
                    val isCurrent = conv.id == activeConversationId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isCurrent) p.card else Color.Transparent)
                            .border(
                                width = 1.dp,
                                color = if (isCurrent) p.accent.copy(alpha = 0.45f) else Color.Transparent,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectConversation(conv) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.ChatBubbleOutline,
                            null,
                            tint = if (isCurrent) p.accent else p.muted,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = conv.title,
                                color = p.text,
                                fontSize = 13.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (conv.updatedAt.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = conv.updatedAt,
                                    color = p.muted.copy(alpha = 0.65f),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(onClick = { onDeleteConversation(conv.id) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Outlined.Delete, "Borrar", tint = p.muted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        DrawerItem("Ajustes", Icons.Default.Settings) { onAction("settings") }
    }
}

@Composable
private fun IrisGalleryScreen(onBack: () -> Unit) {
    val p = LocalIrisPalette.current
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    val allItems by remember { mutableStateOf(loadIrisMedia(context)) }

    val tabs = listOf("Todo", "Fotos", "Audios", "Archivos")
    val filteredItems = remember(allItems, selectedTab) {
        when (selectedTab) {
            1 -> allItems.filter { it.type == "photo" }
            2 -> allItems.filter { it.type == "audio" }
            3 -> allItems.filter { it.type == "file" }
            else -> allItems
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        SettingsTopBar("Galería de Iris", onBack)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabs.forEachIndexed { idx, label ->
                val active = selectedTab == idx
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (active) p.accent else p.card)
                        .border(1.dp, if (active) p.accent else p.outline, CircleShape)
                        .clickable { selectedTab = idx }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) { Text(label, color = if (active) Color.White else p.text, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
            }
        }

        if (filteredItems.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.PhotoLibrary, null, tint = p.muted, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("No hay nada aquí", color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text("Las fotos, audios y archivos que subas a Iris se guardarán aquí.", color = p.muted, fontSize = 13.sp)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredItems, key = { it.id }) { item ->
                    val bitmapResult = if (item.type == "photo") rememberUriBitmap(item.uri, 300) else null
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.card)
                            .border(1.dp, p.outline, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val btm = bitmapResult?.bitmap
                        if (btm != null) {
                            Image(btm, item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                                Icon(
                                    imageVector = when (item.type) { "audio" -> Icons.Outlined.AudioFile; "photo" -> Icons.Outlined.Image; else -> Icons.Outlined.InsertDriveFile },
                                    contentDescription = null, tint = p.accent, modifier = Modifier.size(28.dp)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(item.name, color = p.text, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun parseSavedAttachment(obj: JSONObject): SavedChatAttachment =
    SavedChatAttachment(
        uri = obj.optString("uri"),
        name = obj.optString("name", "Archivo"),
        mime = obj.optString("mime").takeIf { it.isNotBlank() && it != "null" },
        sizeBytes = if (obj.has("sizeBytes") && !obj.isNull("sizeBytes")) {
            obj.getLong("sizeBytes")
        } else {
            null
        }
    )

fun loadSavedConversations(context: Context): List<SavedConversation> {
    val prefs = context.getSharedPreferences("iris_history", Context.MODE_PRIVATE)
    val raw = prefs.getString("conversations", null) ?: return emptyList()
    return try {
        val array = JSONArray(raw)
        List(array.length()) { i ->
            val obj = array.getJSONObject(i)
            val msgsJson = obj.optJSONArray("messages") ?: JSONArray()
            val msgs = List(msgsJson.length()) { j ->
                val m = msgsJson.getJSONObject(j)
                val attsArr = m.optJSONArray("attachments")
                val attachments = when {
                    attsArr != null -> List(attsArr.length()) { k ->
                        parseSavedAttachment(attsArr.getJSONObject(k))
                    }
                    m.optJSONObject("attachment") != null -> listOf(
                        parseSavedAttachment(m.getJSONObject("attachment"))
                    )
                    else -> emptyList()
                }
                SavedChatMessage(
                    text = m.optString("text"),
                    fromUser = m.optBoolean("fromUser"),
                    attachments = attachments
                )
            }
            SavedConversation(
                id = obj.getString("id"),
                title = obj.getString("title"),
                updatedAt = obj.optString("updatedAt", ""),
                messages = msgs
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}

fun persistSavedConversations(context: Context, list: List<SavedConversation>) {
    val array = JSONArray()
    list.take(30).forEach { conv ->
        val msgsJson = JSONArray()
        conv.messages.forEach { msg ->
            msgsJson.put(
                JSONObject().apply {
                    put("text", msg.text)
                    put("fromUser", msg.fromUser)
                    if (msg.attachments.isNotEmpty()) {
                        val attsArr = JSONArray()
                        msg.attachments.forEach { att ->
                            attsArr.put(
                                JSONObject().apply {
                                    put("uri", att.uri)
                                    put("name", att.name)
                                    put("mime", att.mime ?: JSONObject.NULL)
                                    put("sizeBytes", att.sizeBytes ?: JSONObject.NULL)
                                }
                            )
                        }
                        put("attachments", attsArr)
                    }
                }
            )
        }
        array.put(
            JSONObject().apply {
                put("id", conv.id)
                put("title", conv.title)
                put("updatedAt", conv.updatedAt)
                put("messages", msgsJson)
            }
        )
    }
    context.getSharedPreferences("iris_history", Context.MODE_PRIVATE)
        .edit()
        .putString("conversations", array.toString())
        .apply()
}

@Composable
private fun DrawerSectionTitle(title: String) {
    val p = LocalIrisPalette.current
    Text(title, color = p.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 22.dp, bottom = 8.dp))
}

@Composable
private fun DrawerItem(title: String, icon: ImageVector, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = p.muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, color = p.text, fontSize = 14.sp)
    }
}

@Composable
private fun DrawerAction(title: String, subtitle: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(p.card)
            .border(1.dp, p.outline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = p.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = p.muted, fontSize = 9.sp)
        }
    }
}

@Composable
fun IrisLogo(modifier: Modifier = Modifier) {
    val image = remember { renderIrisLogoWithPrism() }
    Image(bitmap = image, contentDescription = "Iris Logo", modifier = modifier)
}

private fun renderIrisLogoWithPrism(): ImageBitmap {
    val bitmap = Bitmap.createBitmap(554, 554, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)

    val cat = PathParser.createPathFromPathData(
        """
        M160 516 C181 477 180 423 165 365 C151 352 143 334 137 317 C124 292 127 265 140 243
        C119 247 101 239 92 229 L84 220 Q81 217 85 213 L94 201 C90 191 89 180 92 166
        C94 150 104 140 120 134 L108 106 Q106 102 111 105 L151 127 L172 86 Q174 82 178 86
        C205 106 218 142 225 176 C229 202 246 222 275 236 C341 254 388 276 414 349
        C434 358 440 326 430 286 C416 244 381 200 370 157 C351 93 387 43 448 27
        C410 56 398 104 406 139 C413 174 446 222 463 266 C491 350 457 456 390 522
        C406 460 374 416 332 392 C299 372 263 376 237 395 C211 415 195 481 160 516 Z
        """.trimIndent()
    )

    val eye = PathParser.createPathFromPathData("M113 181 Q121 174 129 175")

    val colors = intArrayOf(
        android.graphics.Color.rgb(255, 105, 108), android.graphics.Color.rgb(255, 173, 98),
        android.graphics.Color.rgb(248, 233, 131), android.graphics.Color.rgb(132, 233, 165),
        android.graphics.Color.rgb(118, 231, 238), android.graphics.Color.rgb(123, 158, 255),
        android.graphics.Color.rgb(190, 141, 250), android.graphics.Color.rgb(238, 160, 227)
    )

    val spectrum = LinearGradient(66.48f, 498.6f, 487.52f, 44.32f, colors, floatArrayOf(0f, .16f, .30f, .45f, .60f, .76f, .90f, 1f), Shader.TileMode.CLAMP)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; shader = spectrum }

    fun drawNeon(path: android.graphics.Path, width: Float) {
        paint.strokeWidth = width * 1.6f; paint.alpha = 120; paint.maskFilter = BlurMaskFilter(width * .8f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, paint)
        paint.maskFilter = null; paint.alpha = 255; paint.strokeWidth = width
        canvas.drawPath(path, paint)
    }

    if (cat != null) drawNeon(cat, 8f)
    if (eye != null) drawNeon(eye, 4f)
    return bitmap.asImageBitmap()
}

@Composable
fun IrisSolidLogo(modifier: Modifier = Modifier) {
    val image = remember { renderIrisSolidLogo() }
    Image(bitmap = image, contentDescription = "Iris Logo", modifier = modifier)
}

private fun renderIrisSolidLogo(): ImageBitmap {
    val bitmap = Bitmap.createBitmap(554, 554, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)

    val cat = PathParser.createPathFromPathData(
        "M160 516 C181 477 180 423 165 365 C151 352 143 334 137 317 C124 292 127 265 140 243 C119 247 101 239 92 229 L84 220 Q81 217 85 213 L94 201 C90 191 89 180 92 166 C94 150 104 140 120 134 L108 106 Q106 102 111 105 L151 127 L172 86 Q174 82 178 86 C205 106 218 142 225 176 C229 202 246 222 275 236 C341 254 388 276 414 349 C434 358 440 326 430 286 C416 244 381 200 370 157 C351 93 387 43 448 27 C410 56 398 104 406 139 C413 174 446 222 463 266 C491 350 457 456 390 522 C406 460 374 416 332 392 C299 372 263 376 237 395 C211 415 195 481 160 516 Z"
    )

    val eye = PathParser.createPathFromPathData("M113 181 Q121 174 129 175")

    val colors = intArrayOf(
        android.graphics.Color.rgb(255, 105, 108), android.graphics.Color.rgb(255, 173, 98),
        android.graphics.Color.rgb(248, 233, 131), android.graphics.Color.rgb(132, 233, 165),
        android.graphics.Color.rgb(118, 231, 238), android.graphics.Color.rgb(123, 158, 255),
        android.graphics.Color.rgb(190, 141, 250), android.graphics.Color.rgb(238, 160, 227)
    )

    val spectrum = LinearGradient(66.48f, 498.6f, 487.52f, 44.32f, colors, floatArrayOf(0f, .16f, .30f, .45f, .60f, .76f, .90f, 1f), Shader.TileMode.CLAMP)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        shader = spectrum
        strokeWidth = 24f
    }

    if (cat != null) canvas.drawPath(cat, paint)
    if (eye != null) canvas.drawPath(eye, paint)
    return bitmap.asImageBitmap()
}
