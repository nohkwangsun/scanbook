package com.scanbook.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.scanbook.core.Book
import com.scanbook.core.StabilityDetector
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun CaptureScreen(book: Book, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    if (granted) {
        CameraContent(book, onBack)
    } else {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("촬영하려면 카메라 권한이 필요합니다.")
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("권한 요청") }
            TextButton(onClick = onBack) { Text("뒤로") }
        }
    }
}

@Composable
private fun CameraContent(book: Book, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current

    val controller = remember {
        LifecycleCameraController(ctx).apply {
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY // 연산 없이 빠르게 저장
        }
    }
    val mainExecutor = remember { ContextCompat.getMainExecutor(ctx) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val detector = remember { StabilityDetector() }
    val capturing = remember { AtomicBoolean(false) }
    val lastAnalyzed = remember { longArrayOf(0L) }

    var count by remember { mutableIntStateOf(book.pageCount()) }
    var auto by remember { mutableStateOf(false) }
    var stillThreshold by remember { mutableFloatStateOf(2f) }
    var message by remember { mutableStateOf("") }

    fun capture() {
        if (!capturing.compareAndSet(false, true)) return
        val file = book.nextRawFile()
        controller.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    count = book.pageCount()
                    capturing.set(false)
                }

                override fun onError(e: ImageCaptureException) {
                    file.delete()
                    message = "촬영 실패: ${e.message}"
                    capturing.set(false)
                }
            },
        )
    }

    // 촬영 중 화면 유지 (끄면 발열은 줄지만 촬영이 끊김)
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // 자동촬영이 꺼져 있으면 분석 유스케이스 자체를 끄는 것이 발열 절감의 핵심
    DisposableEffect(lifecycleOwner, auto) {
        controller.setEnabledUseCases(
            if (auto) CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS
            else CameraController.IMAGE_CAPTURE
        )
        if (auto) {
            detector.reset()
            controller.setImageAnalysisAnalyzer(analysisExecutor) { proxy ->
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastAnalyzed[0] >= 200 && !capturing.get()) { // 최대 5fps
                        lastAnalyzed[0] = now
                        detector.config = detector.config.copy(stillThreshold = stillThreshold.toDouble())
                        val (gray, w, h) = downsampleLuma(proxy)
                        if (detector.onFrame(gray, w, h)) mainExecutor.execute { capture() }
                    }
                } finally {
                    proxy.close()
                }
            }
        }
        controller.bindToLifecycle(lifecycleOwner)
        onDispose {
            if (auto) controller.clearImageAnalysisAnalyzer()
            controller.unbind()
        }
    }
    DisposableEffect(Unit) { onDispose { analysisExecutor.shutdown() } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c -> PreviewView(c).apply { this.controller = controller; scaleType = PreviewView.ScaleType.FIT_CENTER } },
        )

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (message.isNotEmpty()) Text(message, color = Color.Yellow)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = auto, onCheckedChange = { auto = it })
                Text(" 자동 촬영", color = Color.White)
            }
            if (auto) {
                Text("흔들림 허용치 ${"%.1f".format(stillThreshold)} (낮을수록 엄격)", color = Color.White,
                    style = MaterialTheme.typography.bodySmall)
                Slider(value = stillThreshold, onValueChange = { stillThreshold = it }, valueRange = 0.5f..8f)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onBack) { Text("완료") }
                Button(onClick = { capture() }) { Text("● 촬영  ($count)") }
                OutlinedButton(onClick = { if (book.deleteLastPage()) count = book.pageCount() }, enabled = count > 0) {
                    Text("마지막 삭제")
                }
            }
        }
    }
}

/** Y(밝기) 플레인만 ~160px 폭으로 솎아 추출. 색 변환/비트맵 생성 없음. */
private fun downsampleLuma(p: ImageProxy): Triple<ByteArray, Int, Int> {
    val plane = p.planes[0]
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val pixStride = plane.pixelStride
    val step = maxOf(1, p.width / 160)
    val w = p.width / step
    val h = p.height / step
    val out = ByteArray(w * h)
    for (y in 0 until h) {
        val rowBase = y * step * rowStride
        for (x in 0 until w) out[y * w + x] = buf.get(rowBase + x * step * pixStride)
    }
    return Triple(out, w, h)
}
