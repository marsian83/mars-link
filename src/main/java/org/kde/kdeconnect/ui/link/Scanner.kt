package org.kde.kdeconnect.ui.link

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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

@Composable
fun CameraScanner(onCode: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(onCode)
    val view = remember {
        BarcodeView(context).apply {
            decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            decodeContinuous(BarcodeCallback { result -> result.text?.let { latest(it) } })
        }
    }
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.resume()
        onDispose {
            lifecycle.removeObserver(observer)
            view.pause()
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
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
