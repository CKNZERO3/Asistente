package com.miasistente.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class IrisSavedMedia(
    val id: String,
    val name: String,
    val uri: String,
    val type: String
)

fun loadIrisMedia(context: Context): List<IrisSavedMedia> {
    val prefs = context.getSharedPreferences("iris_user_media", Context.MODE_PRIVATE)
    val raw = prefs.getString("items", null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            IrisSavedMedia(
                id = obj.getString("id"),
                name = obj.optString("name", "Archivo"),
                uri = obj.getString("uri"),
                type = obj.optString("type", "photo")
            )
        }
    } catch (e: Exception) {
        emptyList()
    }
}

fun saveUriToIrisMedia(context: Context, uri: Uri, type: String) {
    try {
        val dir = File(context.filesDir, "iris_media").apply { mkdirs() }
        val displayName = resolveDisplayName(context, uri)
        val safeFile = File(dir, "${System.currentTimeMillis()}_$displayName")
        context.contentResolver.openInputStream(uri)?.use { input ->
            safeFile.outputStream().use { output -> input.copyTo(output) }
        }
        val storedUri = if (safeFile.exists() && safeFile.length() > 0) {
            Uri.fromFile(safeFile).toString()
        } else {
            uri.toString()
        }

        val current = loadIrisMedia(context).toMutableList()
        current.add(
            0,
            IrisSavedMedia(
                id = "media_${System.currentTimeMillis()}",
                name = displayName,
                uri = storedUri,
                type = type
            )
        )
        val arr = JSONArray()
        current.take(60).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("uri", item.uri)
                    put("type", item.type)
                }
            )
        }
        context.getSharedPreferences("iris_user_media", Context.MODE_PRIVATE)
            .edit()
            .putString("items", arr.toString())
            .apply()
    } catch (e: Exception) {
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    var result: String? = null
    if (uri.scheme == "content") {
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) result = cursor.getString(idx)
                }
            }
        } catch (e: Exception) {
        }
    }
    return result ?: uri.lastPathSegment?.substringAfterLast('/') ?: "archivo_${System.currentTimeMillis()}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachBottomSheet(
    onDismissRequest: () -> Unit,
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
    onDrive: () -> Unit,
    onNotebooks: () -> Unit,
    onMap: () -> Unit,
    onQuickAction: (String) -> Unit,
    onPhotoSelected: (Uri) -> Unit
) {
    val p = LocalIrisPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val savedPhotos = remember { loadIrisMedia(context).filter { it.type == "photo" } }

    var showMapSheet by remember { mutableStateOf(false) }
    var customLocation by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = if (p.isAmoled) Color(0xFF0A0A10) else MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle(color = p.muted.copy(alpha = 0.65f)) },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        AnimatedContent(targetState = showMapSheet, label = "attach_or_map") { isMap ->
            if (isMap) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                ) {
                    Text("Ubicación", color = p.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(p.card)
                            .border(1.dp, p.outline, RoundedCornerShape(20.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(p.neonBlue.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Place,
                                    contentDescription = "Punto en el mapa",
                                    tint = p.accent,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Comparte tu GPS o escribe una ubicación",
                                color = p.muted,
                                fontSize = 13.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    OutlinedButton(
                        onClick = {
                            showMapSheet = false
                            onMap()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Usar mi ubicación actual (GPS)", color = p.text, fontSize = 14.sp)
                    }

                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = customLocation,
                        onValueChange = { customLocation = it },
                        singleLine = true,
                        placeholder = { Text("Ej: Caracas, Venezuela", color = p.muted, fontSize = 14.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    Spacer(Modifier.height(14.dp))

                    Button(
                        onClick = {
                            val ubicacion = customLocation.trim()
                            if (ubicacion.isNotEmpty()) {
                                showMapSheet = false
                                onQuickAction("Ubicación enlazada: $ubicacion ")
                            }
                        },
                        enabled = customLocation.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.accent)
                    ) {
                        Text("Compartir ubicación escrita", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(16.dp))
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AttachBubble("Fotos", Icons.Outlined.Image, p.neonBlue, onPhotos)
                        AttachBubble("Cámara", Icons.Outlined.PhotoCamera, p.accent, onCamera)
                        AttachBubble("Archivos", Icons.Outlined.AttachFile, p.neonPurple, onFiles)
                        AttachBubble("Drive", Icons.Outlined.AddToDrive, p.neonBlue, onDrive)
                        AttachBubble("Cuadernos", Icons.Outlined.Book, p.accent, onNotebooks)
                        AttachBubble("Mapa", Icons.Outlined.Map, p.neonPurple) {
                            showMapSheet = true
                        }
                    }

                    val cardShape = RoundedCornerShape(22.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(p.card)
                            .border(1.dp, p.outline, cardShape)
                            .padding(vertical = 4.dp)
                    ) {
                        AttachRowAction("Crea imágenes", "Visualiza y edita", Icons.Outlined.Image) {
                            onQuickAction("Crea una imagen de ")
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp), color = p.outline)
                        AttachRowAction("Crear videos", "Haz que las ideas cobren vida", Icons.Outlined.Videocam) {
                            onQuickAction("Crea un video de ")
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp), color = p.outline)
                        AttachRowAction("Crear música", "Crea pistas de audio", Icons.Outlined.MusicNote) {
                            onQuickAction("Crea una canción sobre ")
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp), color = p.outline)
                        AttachRowAction("Canvas", "Programa, escribe o crea diapositivas.", Icons.Outlined.AddBox) {
                            onQuickAction("Abre un canvas para ")
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Subidos en Iris",
                        color = p.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
                    )

                    if (savedPhotos.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(92.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(p.card)
                                .border(1.dp, p.outline, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No hay nada aquí",
                                color = p.muted,
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                        ) {
                            items(savedPhotos, key = { it.id }) { item ->
                                val uri = Uri.parse(item.uri)
                                val bitmapResult = rememberUriBitmap(item.uri, 240)
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(p.card)
                                        .border(1.dp, p.outline, RoundedCornerShape(10.dp))
                                        .clickable { onPhotoSelected(uri) }
                                ) {
                                    bitmapResult.bitmap?.let { btm ->
                                        Image(
                                            bitmap = btm,
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun AttachBubble(label: String, icon: ImageVector, tintColor: Color, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(p.card)
                .border(1.dp, tintColor.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = tintColor, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AttachRowAction(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    val p = LocalIrisPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(p.accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = p.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = p.muted, fontSize = 12.5.sp)
        }
    }
}
