package org.kde.kdeconnect.ui.link

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.os.HandlerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.backends.mars.Reach
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect_tp.R

enum class Look { Looking, NotFound }

object Looks {
    private const val TAG = "MarsLink/Looks"
    private const val RING_COUNT = 3
    private const val RING_PERIOD_MS = 1800
    private const val SPIN_MS = 1000
    private const val RING_GROWTH = 1.4f
    private const val RING_ALPHA = 0.55f

    private val main = Handler(Looper.getMainLooper())
    val state = MutableStateFlow<Map<String, Look>>(emptyMap())

    fun start(context: Context, laptop: Laptop) {
        if (state.value[laptop.key] == Look.Looking) return
        state.update { it + (laptop.key to Look.Looking) }
        main.removeCallbacksAndMessages(laptop.key)
        HandlerCompat.postDelayed(main, { notFound(laptop.key) }, laptop.key, Reach.LOOK_MS)
        val app = context.applicationContext
        ThreadHelper.runOnNewThread {
            runCatching { Reach.lookNow(app, laptop) }
                .onFailure { Log.w(TAG, "looking again failed: ${it.javaClass.name}") }
        }
    }

    fun laptopsChanged(laptops: List<Laptop>) {
        val linked = laptops.filter(Laptop::linked).map(Laptop::key).toSet()
        linked.forEach { main.removeCallbacksAndMessages(it) }
        state.update { looks -> looks - linked }
    }

    private fun notFound(key: String) = state.update { looks ->
        if (looks[key] == Look.Looking) looks + (key to Look.NotFound) else looks
    }

    @Composable
    fun Rings(size: Dp, modifier: Modifier = Modifier) {
        val transition = rememberInfiniteTransition(label = "look")
        val phases = List(RING_COUNT) { index ->
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    tween(RING_PERIOD_MS, easing = FastOutSlowInEasing),
                    initialStartOffset = StartOffset(index * RING_PERIOD_MS / RING_COUNT),
                ),
                label = "ring $index",
            )
        }
        val color = link.accent
        Canvas(modifier.size(size)) {
            val stroke = Stroke(1.5.dp.toPx())
            phases.forEach { phase ->
                val grown = phase.value
                drawCircle(
                    color = color.copy(alpha = RING_ALPHA * (1f - grown)),
                    radius = this.size.minDimension / 2 * (1f + RING_GROWTH * grown),
                    style = stroke,
                )
            }
        }
    }

    @Composable
    fun AgainGlyph(tint: Color, size: Dp, spinning: Boolean) {
        val turn = if (spinning) {
            val transition = rememberInfiniteTransition(label = "spin")
            val degrees by transition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(SPIN_MS, easing = LinearEasing)),
                label = "spin",
            )
            degrees
        } else {
            0f
        }
        Glyph(R.drawable.ic_link_again, tint, size, Modifier.rotate(turn))
    }
}

@Composable
fun rememberLooks(): Map<String, Look> {
    val looks by Looks.state.collectAsState()
    return looks
}

@Composable
fun lookText(laptop: Laptop, look: Look?): String = when {
    laptop.linked || look == null -> linkedText(laptop)
    look == Look.Looking -> stringResource(R.string.link_looking)
    else -> stringResource(R.string.link_not_found)
}

@Composable
fun LookableCircle(laptop: Laptop, look: Look?, onLook: () -> Unit) {
    val size = 72.dp
    Box(Modifier.size(size)) {
        if (look == Look.Looking) Looks.Rings(size)
        if (laptop.linked) {
            TonalCircle(R.drawable.ic_link_laptop, size, 34.dp)
            return@Box
        }
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .clickable(
                    onClickLabel = stringResource(R.string.link_look_again, laptop.name),
                    role = Role.Button,
                    onClick = onLook,
                ),
        ) {
            TonalCircle(R.drawable.ic_link_laptop, size, 34.dp)
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(2.dp, 2.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(link.page)
                .padding(3.dp)
                .clip(CircleShape)
                .background(link.accent),
            contentAlignment = Alignment.Center,
        ) {
            Looks.AgainGlyph(link.onAccent, 13.dp, look == Look.Looking)
        }
    }
}

@Composable
fun LookButton(laptop: Laptop, look: Look?, onLook: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(link.tonal)
            .clickable(
                onClickLabel = stringResource(R.string.link_look_again, laptop.name),
                role = Role.Button,
                onClick = onLook,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Looks.AgainGlyph(link.onTonal, 16.dp, look == Look.Looking)
    }
}
