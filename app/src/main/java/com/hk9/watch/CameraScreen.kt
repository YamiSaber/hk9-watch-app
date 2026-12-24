package com.hk9.watch

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaActionSound
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Whether the camera page is on screen. If not, a press on the watch shows a notification that opens it. */
object CameraRemote {
    @Volatile var onScreen = false
}

/** Device → Camera: a camera whose shutter is the button on the watch (or the one on screen). */
@Composable
fun CameraPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val needed = remember {
        listOfNotNull(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE.takeIf { Build.VERSION.SDK_INT < 29 })
    }
    fun allowed() = needed.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    var ok by remember { mutableStateOf(allowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ok = allowed() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTitle("Camera", onBack)
        if (!ok) Section {
            Text("Take photos with the button on your watch.")
            Hint("The app needs the camera for this. It is only used while this page is open.")
            Button(onClick = { ask.launch(needed.toTypedArray()) }, Modifier.fillMaxWidth()) { Text("Allow camera") }
            Hint("Nothing happens when you tap? Allow the camera in the phone's Settings → Apps → HK9 Watch → Permissions.")
        } else Viewfinder(st)
    }
}

@Composable
private fun Viewfinder(st: UiState) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val sound = remember { MediaActionSound() }
    val controller = remember { LifecycleCameraController(ctx).apply { setEnabledUseCases(CameraController.IMAGE_CAPTURE) } }
    var front by rememberSaveable { mutableStateOf(false) }
    var flash by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var good by remember { mutableStateOf(true) }
    var taken by remember { mutableIntStateOf(0) }

    fun shoot() {
        if (busy) return
        busy = true
        takePhoto(ctx, controller) { error ->
            busy = false
            good = error == null
            if (error == null) { taken++; note = "Saved to your gallery (Pictures/HK9 Watch) · $taken taken" } else note = error
        }
        sound.play(MediaActionSound.SHUTTER_CLICK)
    }

    DisposableEffect(controller) {
        try { controller.bindToLifecycle(owner) } catch (e: Exception) { good = false; note = "The camera couldn't be started." }
        view.keepScreenOn = true
        onDispose { controller.unbind(); view.keepScreenOn = false; sound.release() }
    }
    LaunchedEffect(front) {
        try { controller.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA }
        catch (e: Exception) { good = false; note = "This camera isn't available." }
    }
    LaunchedEffect(flash) { controller.imageCaptureFlashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF }

    // The watch shows its shutter button only while this page is open. Also after a reconnect.
    LifecycleResumeEffect(st.conn) {
        CameraRemote.onScreen = true
        if (st.conn == Conn.CONNECTED) svc()?.cameraMode(true)
        onPauseOrDispose {
            CameraRemote.onScreen = false
            if (WatchState.ui.value.conn == Conn.CONNECTED) svc()?.cameraMode(false)
        }
    }
    // Only presses from after the page was opened.
    var seen by remember { mutableIntStateOf(WatchState.ui.value.cameraTriggers) }
    var flips by remember { mutableIntStateOf(WatchState.ui.value.cameraFlips) }
    LaunchedEffect(st.cameraFlips) { if (st.cameraFlips != flips) { flips = st.cameraFlips; front = !front } }
    LaunchedEffect(st.cameraTriggers) { if (st.cameraTriggers != seen) { seen = st.cameraTriggers; shoot() } }

    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp).aspectRatio(3f / 4f)
        .clip(RoundedCornerShape(24.dp)).background(Color.Black)) {
        AndroidView(factory = { PreviewView(it).apply { this.controller = controller } }, modifier = Modifier.fillMaxSize())
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { flash = !flash }) {
            Icon(if (flash) Icons.Filled.FlashOn else Icons.Filled.FlashOff, if (flash) "Flash is on" else "Flash is off")
        }
        Box(Modifier.size(72.dp).border(4.dp, MaterialTheme.colorScheme.onSurface, CircleShape).padding(8.dp).clip(CircleShape)
            .background(if (busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            .clickable(enabled = !busy) { shoot() }.semantics { contentDescription = "Take photo" })
        IconButton(onClick = { front = !front }) { Icon(Icons.Filled.Cameraswitch, "Switch camera") }
    }
    Column(Modifier.padding(horizontal = 22.dp)) {
        note?.let { Hint(it, if (good) Good else Warn) }
        Hint(if (st.conn == Conn.CONNECTED) "Ready. Press the camera button on your watch." else "Watch not connected. You can still use the button here.")
    }
}

/** Saves one photo to the gallery. [done] gets null, or what went wrong. */
private fun takePhoto(ctx: Context, controller: LifecycleCameraController, done: (String?) -> Unit) {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "HK9_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()))
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/HK9 Watch")
    }
    val out = ImageCapture.OutputFileOptions.Builder(ctx.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
    try {
        controller.takePicture(out, ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) = done(null)
            override fun onError(e: ImageCaptureException) {
                WatchState.log("Photo failed: ${e.imageCaptureError}")
                done("The photo couldn't be saved. Try again.")
            }
        })
    } catch (e: Exception) { done("The camera isn't ready yet. Try again.") }
}
