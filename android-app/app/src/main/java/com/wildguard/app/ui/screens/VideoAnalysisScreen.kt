package com.wildguard.app.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.wildguard.app.ai.Detection
import com.wildguard.app.ai.WildGuardDetector
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private fun stamp(ms: Long) = "%02d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)
private fun percent(value: Float) = "${(value * 100).roundToInt()}%"

private fun photo(context: Context, uri: Uri): Bitmap {
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val factor = maxOf(info.size.width, info.size.height) / 2048f
            if (factor > 1) decoder.setTargetSize(
                (info.size.width / factor).toInt().coerceAtLeast(1),
                (info.size.height / factor).toInt().coerceAtLeast(1))
        }
    }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
    opts.inJustDecodeBounds = false
    return requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) })
}

private fun annotate(source: Bitmap, boxes: List<Detection>): Bitmap {
    val result = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(result)
    val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    val unit = maxOf(result.width, result.height) / 480f
    for (box in boxes) {
        val mint = Color.rgb(74, 241, 175)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 2.5f * unit
        pen.color = mint
        canvas.drawRect(box.left, box.top, box.right, box.bottom, pen)
        pen.style = Paint.Style.FILL
        pen.textSize = 12f * unit
        val label = "${box.label}  ${percent(box.confidence)}"
        val width = pen.measureText(label) + 8 * unit
        val x = box.left.coerceAtMost(result.width - width).coerceAtLeast(0f)
        val y = (box.top - 19 * unit).coerceAtLeast(0f)
        canvas.drawRect(x, y, x + width, y + 19 * unit, pen)
        pen.color = Color.BLACK
        canvas.drawText(label, x + 4 * unit, y + 14 * unit, pen)
    }
    return result
}

private const val MEDIA_TAG = "WildGuardMedia"
private const val MAX_BYTES = 512L * 1024 * 1024
private const val MAX_DURATION_MS = 10 * 60 * 1000L

private class MediaFailure(message: String, cause: Throwable? = null) : IOException(message, cause)

private suspend fun copyClip(context: Context, uri: Uri, destination: File): Unit =
    withContext(Dispatchers.IO) {
        val buffer = ByteArray(128 * 1024)
        var copied = 0L
        val source = context.contentResolver.openInputStream(uri)
            ?: throw MediaFailure("Android could not open the selected file.")
        source.use { input ->
            destination.outputStream().use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    copied += count
                    if (copied > MAX_BYTES) throw MediaFailure("Choose a clip smaller than 512 MB.")
                    output.write(buffer, 0, count)
                }
            }
        }
        if (copied == 0L) throw MediaFailure("The selected video is empty.")
        Unit
    }

private fun Bitmap.softwareFrame(): Bitmap {
    if (Build.VERSION.SDK_INT < 26 || config != Bitmap.Config.HARDWARE) return this
    return try { copy(Bitmap.Config.ARGB_8888, false) } finally { recycle() }
}

private fun MediaMetadataRetriever.sample(ms: Long): Bitmap? {
    val mode = MediaMetadataRetriever.OPTION_CLOSEST
    if (Build.VERSION.SDK_INT >= 27) {
        try {
            getScaledFrameAtTime(ms * 1000, mode, 960, 960)?.let { return it.softwareFrame() }
        } catch (e: RuntimeException) {
            Log.w(MEDIA_TAG, "Scaled decode failed at ${ms}ms; trying normal decode", e)
        }
    }
    // Keep the same time-selection mode. Repeated keyframes would distort tracking.
    val original = getFrameAtTime(ms * 1000, mode)?.softwareFrame() ?: return null
    val factor = maxOf(original.width, original.height) / 960f
    if (factor <= 1) return original
    return try {
        Bitmap.createScaledBitmap(original, (original.width / factor).toInt().coerceAtLeast(1),
            (original.height / factor).toInt().coerceAtLeast(1), true)
    } finally { original.recycle() }
}

private fun evidenceFile(directory: File, time: Long) = File(directory, "frame-$time.jpg")

private fun trackDuration(clip: File): Long {
    val extractor = MediaExtractor()
    return try {
        clip.inputStream().use { input ->
            extractor.setDataSource(input.fd)
        }
        (0 until extractor.trackCount).mapNotNull { index ->
            val format = extractor.getTrackFormat(index)
            if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true &&
                format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION) / 1000
            } else null
        }.filter { it > 0 }.maxOrNull() ?: 0L
    } catch (e: Exception) {
        Log.w(MEDIA_TAG, "Track duration unavailable", e)
        0L
    } finally { extractor.release() }
}

private suspend fun scan(context: Context, clip: File, evidence: File, playbackDuration: Long,
                         intervalMs: Long, progress: (Int, Int, Int) -> Unit): List<Sighting> =
    withContext(Dispatchers.IO) {
        val reader = MediaMetadataRetriever()
        try {
            try {
                // Pass an open descriptor to Android's media service, not a private cache path.
                clip.inputStream().use { input ->
                    reader.setDataSource(input.fd, 0L, clip.length())
                }
            } catch (e: Exception) { throw MediaFailure("Cannot open video for frame extraction.", e) }
            val metadataDuration = try {
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.trim()?.toLongOrNull() ?: 0L
            } catch (e: RuntimeException) {
                Log.w(MEDIA_TAG, "Retriever duration unavailable", e)
                0L
            }
            val duration = when {
                metadataDuration > 0 -> metadataDuration
                playbackDuration > 0 -> playbackDuration
                else -> trackDuration(clip)
            }
            Log.i(MEDIA_TAG, "Duration: retriever=$metadataDuration ms, player=$playbackDuration ms, selected=$duration ms")
            if (duration <= 0) throw MediaFailure("Video duration unavailable. Let playback load, then retry.")
            if (duration > MAX_DURATION_MS) throw MediaFailure("Select a clip of 10 minutes or less.")
            require(intervalMs == 500L || intervalMs == 1000L)
            val total = ((duration + intervalMs - 1) / intervalMs).toInt()
            val review = MediaReview()
            var skipped = 0
            var consecutiveMisses = 0
            var lastDecodeError: Throwable? = null
            val detector = try { WildGuardDetector(context) }
            catch (e: Exception) { throw MediaFailure("Could not load the AI model.", e) }
            detector.use {
                for (i in 0 until total) {
                    currentCoroutineContext().ensureActive()
                    val time = i * intervalMs
                    val frame = try { reader.sample(time) }
                    catch (e: RuntimeException) {
                        lastDecodeError = e
                        Log.w(MEDIA_TAG, "Frame decode failed at ${time}ms", e)
                        null
                    }
                    if (frame == null) {
                        skipped++
                        consecutiveMisses++
                        review.accept(time, 1, 1, emptyList())
                    } else try {
                        consecutiveMisses = 0
                        val boxes = try { detector.detect(frame, recordHistory = false) }
                        catch (e: Exception) { throw MediaFailure("AI inference failed at ${stamp(time)}.", e) }
                        review.accept(time, frame.width, frame.height, boxes)
                        val retained = review.timeline().mapTo(mutableSetOf()) { it.time }
                        // Save only frames referenced by the current timeline. No re-decoding on tap.
                        if (time in retained) {
                            val annotated = annotate(frame, boxes)
                            try {
                                evidenceFile(evidence, time).outputStream().use { output ->
                                    check(annotated.compress(Bitmap.CompressFormat.JPEG, 90, output))
                                }
                            } finally { annotated.recycle() }
                            val keep = retained.mapTo(mutableSetOf()) { evidenceFile(evidence, it).name }
                            evidence.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
                        }
                    } finally { frame.recycle() }
                    withContext(Dispatchers.Main) { progress(i + 1, total, skipped) }
                    if (consecutiveMisses >= 12 && skipped == i + 1)
                        throw MediaFailure("No frames could be decoded. Try a 720p H.264 MP4.", lastDecodeError)
                }
            }
            if (skipped == total)
                throw MediaFailure("No frames could be decoded. Try a 720p H.264 MP4.", lastDecodeError)
            review.timeline()
        } finally { reader.release() }
    }

@Composable
private fun PreviewFrame(bitmap: Bitmap) = key(bitmap) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val gesture = rememberTransformableState { factor, pan, _ ->
        zoom = (zoom * factor).coerceIn(1f, 5f)
        val dx = size.width * (zoom - 1f) / 2
        val dy = size.height * (zoom - 1f) / 2
        offset = Offset((offset.x + pan.x).coerceIn(-dx, dx), (offset.y + pan.y).coerceIn(-dy, dy))
    }
    Box(Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(16.dp))
        .background(androidx.compose.ui.graphics.Color.Black).onSizeChanged { size = it }
        .transformable(gesture)) {
        Image(bitmap.asImageBitmap(), "Analysis preview", Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom
            scaleY = zoom
            translationX = offset.x
            translationY = offset.y
        })
    }
    Row {
        TextButton(onClick = { zoom = (zoom + 1f).coerceAtMost(5f) }) { Text("Zoom in") }
        TextButton(onClick = { zoom = 1f; offset = Offset.Zero }) { Text("Reset view") }
    }
}

@Composable
fun VideoAnalysisScreen() {
    var selection by remember { mutableStateOf<Pair<Uri, Boolean>?>(null) }
    val image = rememberLauncherForActivityResult(GetContent()) { it?.let { uri -> selection = uri to false } }
    val video = rememberLauncherForActivityResult(GetContent()) { it?.let { uri -> selection = uri to true } }
    val browsePhoto = rememberLauncherForActivityResult(OpenDocument()) { it?.let { uri -> selection = uri to false } }
    val browseVideo = rememberLauncherForActivityResult(OpenDocument()) { it?.let { uri -> selection = uri to true } }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(16.dp))
        Text("Media analysis", style = MaterialTheme.typography.headlineMedium)
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ image.launch("image/*") }, Modifier.weight(1f)) { Text("Photo") }
            OutlinedButton({ video.launch("video/*") }, Modifier.weight(1f)) { Text("Video") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ browsePhoto.launch(arrayOf("image/*")) }, Modifier.weight(1f)) { Text("Browse photos") }
            TextButton({ browseVideo.launch(arrayOf("video/*")) }, Modifier.weight(1f)) { Text("Browse videos") }
        }
        val selected = selection
        if (selected == null) {
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            Text("Review a photo or road clip", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text("Find detections in a photo or jump to encounters in a video. Results stay out of driving history.")
        } else key(selected) {
            if (selected.second) ClipReview(selected.first) else PhotoReview(selected.first)
        }
    }
}

@Composable
private fun PhotoReview(uri: Uri) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var boxes by remember { mutableStateOf<List<Detection>>(emptyList()) }
    var status by remember { mutableStateOf("Analysing photo…") }
    var saved by remember { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(CreateDocument("image/jpeg")) { target ->
        val bitmap = preview
        if (target != null && bitmap != null) scope.launch {
            saving = true
            try {
                withContext(Dispatchers.IO) {
                    check(context.contentResolver.openOutputStream(target)?.use {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)
                    } == true)
                }
                saved = target
                note = "Image saved"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { note = "Could not save. Try another folder." }
            finally { saving = false }
        }
    }
    LaunchedEffect(uri) {
        val start = SystemClock.elapsedRealtime()
        try {
            val result = withContext(Dispatchers.IO) {
                val input = photo(context, uri)
                try {
                    val found = WildGuardDetector(context).use { it.detect(input, recordHistory = false) }
                    annotate(input, found) to found
                } finally { input.recycle() }
            }
            preview = result.first
            boxes = result.second
            val summary = when (boxes.size) {
                0 -> "No supported detections"
                1 -> "1 detection"
                else -> "${boxes.size} detections"
            }
            status = "$summary · ${SystemClock.elapsedRealtime() - start} ms"
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Could not analyse this photo. Try another file or check the model." }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text(status, style = MaterialTheme.typography.titleMedium) }
        preview?.let { bitmap ->
            item {
                PreviewFrame(bitmap)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ save.launch("WildGuard-${System.currentTimeMillis()}.jpg") }, enabled = !saving) {
                        Text(if (saving) "Saving…" else "Save image")
                    }
                    saved?.let { output ->
                        OutlinedButton({
                            try {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/jpeg"
                                    putExtra(Intent.EXTRA_STREAM, output)
                                    clipData = ClipData.newRawUri("WildGuard image", output)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share image"))
                            } catch (_: Exception) { note = "Open the saved file in Files to share it." }
                        }) { Text("Share") }
                    }
                }
                if (note.isNotEmpty()) Text(note)
            }
        }
        items(boxes.groupBy { it.label }.toList()) { (label, group) ->
            ListItem(headlineContent = { Text("$label × ${group.size}") },
                supportingContent = { Text(group.joinToString(" · ") { percent(it.confidence) }) })
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun ClipReview(uri: Uri) {
    val context = LocalContext.current
    var directory by remember { mutableStateOf<File?>(null) }
    var importStatus by remember { mutableStateOf("Preparing video…") }

    LaunchedEffect(uri) {
        // Private cache, never upload user media. Own the directory until this screen closes.
        val folder = File(context.cacheDir, "wildguard-review-${java.util.UUID.randomUUID()}")
        try {
            withContext(Dispatchers.IO) {
                check(folder.mkdirs())
                copyClip(context, uri, File(folder, "clip.mp4"))
            }
            directory = folder
            awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.e(MEDIA_TAG, "Video import failed", e)
            importStatus = (e as? MediaFailure)?.message ?: "Could not import video. Check access and free storage."
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
        }
    }
    val folder = directory
    if (folder == null) Text(importStatus)
    else LocalClipReview(folder)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun LocalClipReview(directory: File) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val clip = remember(directory) { File(directory, "clip.mp4") }
    val evidence = remember(directory) { File(directory, "frames") }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var count by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf<List<Sighting>>(emptyList()) }
    var selected by remember { mutableStateOf<Sighting?>(null) }
    var still by remember { mutableStateOf<Bitmap?>(null) }
    var frameNote by remember { mutableStateOf("") }
    var quickPreview by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Standard: two samples per second. Brief appearances can be missed.") }
    var position by remember { mutableLongStateOf(0L) }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) player?.pause()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            player?.release()
            player = null
        }
    }

    LaunchedEffect(job == null) {
        if (job != null || player != null) return@LaunchedEffect
        try {
            message = ""
            val fresh = ExoPlayer.Builder(context).build()
            player = fresh
            fresh.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Log.e(MEDIA_TAG, "Playback failed: ${error.errorCodeName}", error)
                    message = "Playback unavailable (${error.errorCodeName}). Analysis may still work."
                }
            })
            fresh.setMediaItem(MediaItem.fromUri(Uri.fromFile(clip)))
            fresh.seekTo(position)
            fresh.prepare()
        } catch (e: Exception) {
            Log.e(MEDIA_TAG, "Player setup failed", e)
            message = "Playback could not start. You can still try analysis."
            player?.release()
            player = null
        }
    }

    LaunchedEffect(selected) {
        val hit = selected ?: return@LaunchedEffect
        still = null
        frameNote = "Loading frame…"
        try {
            still = withContext(Dispatchers.IO) {
                requireNotNull(BitmapFactory.decodeFile(evidenceFile(evidence, hit.time).absolutePath))
            }
            frameNote = "${hit.label} near ${stamp(hit.time)}"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w(MEDIA_TAG, "Evidence image unavailable", e)
            frameNote = "Frame unavailable"
        }
    }

    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val active = player
            val running = job
            if (active != null && running == null) {
                key(active) {
                    AndroidView(factory = { ctx -> PlayerView(ctx).also { view ->
                        view.player = active
                        view.useController = true
                    } }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                }
            }
            if (running == null && message.isNotEmpty()) Text(message)
            Spacer(Modifier.height(12.dp))
            if (running == null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !quickPreview, onClick = { quickPreview = false }, label = { Text("Standard") })
                    FilterChip(selected = quickPreview, onClick = { quickPreview = true }, label = { Text("Quick preview") })
                }
                Text(if (quickPreview) "1 sample/sec · fewer frames, may miss more brief appearances."
                    else "2 samples/sec · better temporal coverage.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = {
                    // Pausing alone keeps codecs allocated. Release before frame extraction.
                    position = player?.currentPosition ?: 0L
                    val playbackDuration = player?.duration?.takeIf { it > 0L } ?: 0L
                    player?.release()
                    player = null
                    selected = null
                    still = null
                    frameNote = ""
                    events = emptyList()
                    count = 0
                    total = 0
                    skipped = 0
                    val interval = if (quickPreview) 1000L else 500L
                    val modeLabel = if (quickPreview) "Quick preview" else "Standard"
                    status = "Opening clip…"
                    job = scope.launch {
                        val start = SystemClock.elapsedRealtime()
                        try {
                            withContext(Dispatchers.IO) {
                                evidence.deleteRecursively()
                                check(evidence.mkdirs())
                            }
                            events = scan(context, clip, evidence, playbackDuration, interval) { done, size, missed ->
                                count = done
                                total = size
                                skipped = missed
                                val elapsed = SystemClock.elapsedRealtime() - start
                                val remaining = if (done >= 3 && done < size) " · ~${stamp(elapsed * (size - done) / done)} left" else ""
                                status = "$modeLabel · ${done * 100 / size}% · $done of $size samples$remaining"
                            }
                            val elapsed = stamp(SystemClock.elapsedRealtime() - start)
                            status = "$modeLabel · ${events.size} confirmed tracks · ${count - skipped} frames read · $elapsed elapsed"
                        } catch (e: CancellationException) {
                            status = "Analysis cancelled"
                            throw e
                        } catch (e: Exception) {
                            Log.e(MEDIA_TAG, "Video analysis failed", e)
                            status = (e as? MediaFailure)?.message ?: "Analysis failed (${e.javaClass.simpleName}). See WildGuardMedia log."
                        } catch (e: OutOfMemoryError) {
                            Log.e(MEDIA_TAG, "Not enough memory to analyse video", e)
                            status = "Not enough memory. Try a shorter 720p video."
                        } finally { job = null }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Analyse video") }
            } else {
                Text("Playback paused during analysis", style = MaterialTheme.typography.labelMedium)
                if (total > 0) LinearProgressIndicator(progress = { count.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton({ running.cancel() }) { Text("Cancel analysis") }
            }
            Text(status)
            if (skipped > 0) Text("$skipped samples could not be decoded.")
            if (frameNote.isNotEmpty()) Text(frameNote, style = MaterialTheme.typography.titleMedium)
            still?.let { PreviewFrame(it) }
        }
        if (events.isNotEmpty()) {
            item {
                Text("Encounters", style = MaterialTheme.typography.titleLarge)
                Text(events.groupingBy { it.label }.eachCount().entries.joinToString("  ·  ") { "${it.key} × ${it.value}" })
                Text("Tap a track to review its strongest confirmed sample. Times are approximate, tracks may repeat, and visual attention is not collision risk.",
                    style = MaterialTheme.typography.bodySmall)
            }
            items(events) { event ->
                OutlinedCard(onClick = {
                    position = event.time
                    player?.pause()
                    player?.seekTo(event.time)
                    selected = event
                    scope.launch { list.scrollToItem(0) }
                }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("${stamp(event.time)}    ${event.label} · ${percent(event.confidence)}",
                            style = MaterialTheme.typography.titleMedium)
                        Text("Visual attention: ${event.level.displayName} · ${event.score}/100")
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
