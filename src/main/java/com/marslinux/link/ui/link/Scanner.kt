package com.marslinux.link.ui.link

import android.util.Size
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import zxingcpp.BarcodeReader

private const val SCAN_ZOOM_RATIO = 2f
private val ANALYSIS_SIZE = Size(1920, 1080)

@Composable
fun CameraScanner(onCode: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(onCode)
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                )
                .build()
        }
    }
    DisposableEffect(owner, controller) {
        val reader = BarcodeReader(
            BarcodeReader.Options(formats = setOf(BarcodeReader.Format.QR_CODE), tryHarder = true, tryInvert = true),
        )
        val decoding = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        controller.setImageAnalysisAnalyzer(decoding) { image ->
            val text = image.use { reader.read(it) }.firstNotNullOfOrNull { it.text }
            if (text != null) main.execute { latest(text) }
        }
        var zoomedSinceStart = false
        controller.zoomState.observe(owner) { state ->
            if (zoomedSinceStart) return@observe
            zoomedSinceStart = true
            controller.setZoomRatio(SCAN_ZOOM_RATIO.coerceIn(state.minZoomRatio, state.maxZoomRatio))
        }
        val stops = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) zoomedSinceStart = false
        }
        owner.lifecycle.addObserver(stops)
        controller.bindToLifecycle(owner)
        onDispose {
            owner.lifecycle.removeObserver(stops)
            controller.zoomState.removeObservers(owner)
            controller.unbind()
            controller.clearImageAnalysisAnalyzer()
            decoding.shutdown()
        }
    }
    AndroidView(factory = { PreviewView(it).apply { this.controller = controller } }, modifier = modifier)
}

@Composable
fun ScanCorners(locked: Boolean, modifier: Modifier = Modifier) {
    val shrink by animateFloatAsState(if (locked) 0.62f else 1f, tween(420), label = "corners")
    Canvas(modifier.size(220.dp)) {
        val arm = 34.dp.toPx()
        val bend = 16.dp.toPx()
        val width = 3.dp.toPx()
        val stroke = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(shrink) {
            val inset = width / 2
            val far = size.width - inset
            listOf(
                Triple(Offset(inset, inset), 1f, 1f),
                Triple(Offset(far, inset), -1f, 1f),
                Triple(Offset(inset, far), 1f, -1f),
                Triple(Offset(far, far), -1f, -1f),
            ).forEach { (corner, x, y) ->
                val path = Path().apply {
                    moveTo(corner.x, corner.y + y * arm)
                    lineTo(corner.x, corner.y + y * bend)
                    quadraticTo(corner.x, corner.y, corner.x + x * bend, corner.y)
                    lineTo(corner.x + x * arm, corner.y)
                }
                drawPath(path, Color.White, style = stroke)
            }
        }
    }
}
