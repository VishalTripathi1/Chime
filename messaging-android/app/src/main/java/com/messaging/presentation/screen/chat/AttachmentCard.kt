package com.messaging.presentation.screen.chat

import android.content.ClipData
import android.content.Intent
import android.media.MediaPlayer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.messaging.domain.entity.Message
import com.messaging.util.AttachmentFiles
import kotlinx.coroutines.*
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AttachmentCard(message: Message, isOwnMessage: Boolean, accessToken: String?, onLongClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val address = remember(message.attachmentPath) { runCatching { AttachmentFiles.url(message.attachmentPath.orEmpty()) }.getOrNull() }
    val name = message.attachmentFileName ?: "attachment"
    val mime = AttachmentFiles.mime(message.attachmentFileType, name)
    val photo = message.messageType == "IMAGE" || mime.startsWith("image/")
    val voice = message.messageType == "VOICE" || mime.startsWith("audio/")
    var busy by remember(message.id) { mutableStateOf(false) }
    var error by remember(message.id) { mutableStateOf<String?>(null) }
    var preview by remember(message.id) { mutableStateOf(false) }
    var localFile by remember(message.id, accessToken) { mutableStateOf<File?>(null) }
    var saveFile by remember { mutableStateOf<File?>(null) }
    var playing by remember(message.id) { mutableStateOf(false) }
    var position by remember(message.id) { mutableStateOf(0) }
    var duration by remember(message.id) { mutableStateOf(0) }
    var ready by remember(message.id) { mutableStateOf(false) }
    var retry by remember(message.id) { mutableStateOf(0) }
    val player = remember(message.id) { MediaPlayer() }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(playing) {
        while (playing) {
            position = runCatching { player.currentPosition }.getOrDefault(0)
            delay(250)
        }
    }
    fun report(t: Throwable) {
        if (t is CancellationException) throw t
        error = when (t) {
            is android.content.ActivityNotFoundException -> "No installed app can open this file. Save it and install a compatible viewer."
            else -> t.message ?: "Couldn't open this file. Please retry."
        }
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        val file = saveFile
        if (uri != null && file != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                        ?: throw java.io.IOException("Couldn't save to this location")
                }
                Toast.makeText(context, "Attachment saved", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) { report(t) }
            finally { busy = false; saveFile = null }
        } else saveFile = null
    }
    fun transfer(action: (File) -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val file = localFile ?: AttachmentFiles.download(context, address ?: error("Attachment address is missing"), name, accessToken,
                    (context.applicationContext as com.messaging.MessagingApp).attachmentHttpClient)
                localFile = file
                action(file)
            } catch (t: Throwable) { report(t) }
            finally { busy = false }
        }
    }
    fun openExternal(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            clipData = ClipData.newRawUri(name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Open with"))
    }
    fun open() {
        if (busy) return
        if (photo) { preview = true; transfer {} }
        else if (voice && ready) {
            if (playing) player.pause() else { if (position >= duration) player.seekTo(0); player.start() }
            playing = !playing
        } else transfer { file ->
            if (voice) {
                player.reset()
                player.setDataSource(file.absolutePath)
                player.setOnPreparedListener { ready = true; duration = it.duration; it.start(); playing = true }
                player.setOnCompletionListener { playing = false; position = duration }
                player.setOnErrorListener { _, _, _ ->
                    playing = false; ready = false; error = "Couldn't play this recording. Try Open with or save the file."; true
                }
                player.prepareAsync()
            } else openExternal(file)
        }
    }
    var attachmentMenu by remember { mutableStateOf(false) }
    val imageRequest = remember(address, retry, accessToken) {
        ImageRequest.Builder(context).data(address).crossfade(true).build()
    }
    Column(Modifier.widthIn(max = 260.dp)) {
        if (photo) {
            Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                .combinedClickable(onClick = { open() }, onLongClick = { onLongClick?.invoke() }), contentAlignment = Alignment.Center) {
                SubcomposeAsyncImage(model = localFile ?: imageRequest, contentDescription = "Photo attachment. Tap to open",
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                    loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } },
                    error = {
                        Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(Icons.Default.BrokenImage, null)
                            Text("Preview unavailable", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { retry++; open() }) { Text("Retry / open") }
                        }
                    })
            }
        } else {
            Row(Modifier.fillMaxWidth().combinedClickable(onClick = { open() }, onLongClick = { onLongClick?.invoke() }).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = .12f)) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        Icon(if (voice) { if (playing) Icons.Default.Pause else Icons.Default.PlayArrow }
                            else if (mime.startsWith("video/")) Icons.Default.Videocam else Icons.Default.Description,
                            contentDescription = "Open attachment", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(if (voice) "Voice message" else name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (voice && ready) "${position / 60000}:${((position / 1000) % 60).toString().padStart(2, '0')} / ${duration / 60000}:${((duration / 1000) % 60).toString().padStart(2, '0')}"
                        else formatFileSize(message.attachmentFileSize ?: 0), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (voice && ready) Slider(value = position.toFloat().coerceIn(0f, duration.toFloat().coerceAtLeast(1f)),
                onValueChange = { position = it.toInt(); player.seekTo(position) }, valueRange = 0f..duration.toFloat().coerceAtLeast(1f))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text("Downloading…", style = MaterialTheme.typography.labelSmall)
            } else if (photo) {
                Icon(Icons.Default.Photo, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(formatFileSize(message.attachmentFileSize ?: 0), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(onClick = { attachmentMenu = true }, enabled = !busy, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.MoreHoriz, "Attachment options", modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = attachmentMenu, onDismissRequest = { attachmentMenu = false }) {
                    DropdownMenuItem(text = { Text("Save to device") }, leadingIcon = { Icon(Icons.Default.Download, null) },
                        onClick = { attachmentMenu = false; transfer { saveFile = it; saveLauncher.launch(name) } })
                    DropdownMenuItem(text = { Text("Open with") }, leadingIcon = { Icon(Icons.Default.OpenInNew, null) },
                        onClick = { attachmentMenu = false; transfer { openExternal(it) } })
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    if (preview) Dialog(onDismissRequest = { preview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var zoom by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (localFile != null) SubcomposeAsyncImage(model = localFile, contentDescription = "Full photo",
                modifier = Modifier.fillMaxSize().padding(top = 56.dp).pointerInput(Unit) {
                    detectTransformGestures { _, pan, scale, _ ->
                        zoom = (zoom * scale).coerceIn(1f, 5f)
                        offset = if (zoom == 1f) Offset.Zero else offset + pan
                    }
                }.graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = offset.x, translationY = offset.y), contentScale = ContentScale.Fit,
                error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("This image couldn't be displayed. Try Open with.", color = Color.White) } })
            else Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (busy) CircularProgressIndicator(color = Color.White)
                else { Text(error ?: "Couldn't load this photo", color = Color.White); TextButton(onClick = { transfer {} }) { Text("Retry") } }
            }
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .8f)), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { preview = false }) { Icon(Icons.Default.Close, "Close photo", tint = Color.White) }
                Text("Photo", color = Color.White, modifier = Modifier.weight(1f))
                IconButton(onClick = { transfer { openExternal(it) } }, enabled = !busy) { Icon(Icons.Default.OpenInNew, "Open with", tint = Color.White) }
                IconButton(onClick = { transfer { saveFile = it; saveLauncher.launch(name) } }, enabled = !busy) { Icon(Icons.Default.Download, "Save photo", tint = Color.White) }
            }
        }
    }
}
