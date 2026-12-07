package online.dhiva404.thulirai.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import online.dhiva404.thulirai.automation.Phase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** The microphone: a breathing halo that follows the speaker's voice level. */
@Composable
fun MicOrb(phase: Phase, level: Float, onClick: () -> Unit) {
    val breath by rememberInfiniteTransition(label = "orb").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "breath",
    )
    val loud by animateFloatAsState(if (phase == Phase.LISTENING) level else 0f, label = "level")
    val tint = when (phase) {
        Phase.THINKING -> Amber
        Phase.SPEAKING -> Jade
        else -> Sprout
    }
    Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension / 2
            val r = base * (0.72f + 0.08f * breath + 0.2f * loud)
            drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.35f), Color.Transparent), center, r), r)
            drawCircle(tint.copy(alpha = 0.18f), base * (0.55f + 0.12f * loud))
        }
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(92.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = tint, contentColor = Ink),
        ) {
            Icon(
                if (phase == Phase.IDLE) Icons.Filled.Mic else Icons.Filled.Stop,
                if (phase == Phase.IDLE) "Start talking" else "Stop",
                Modifier.size(40.dp),
            )
        }
    }
}

@Composable
fun Waveform(phase: Phase, level: Float) {
    val shift by rememberInfiniteTransition(label = "wave").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "shift",
    )
    val amplitude = when (phase) {
        Phase.IDLE -> 0.06f
        Phase.LISTENING -> 0.15f + 0.85f * level
        Phase.THINKING -> 0.2f
        Phase.SPEAKING -> 0.65f
    }
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val bars = 41
        val step = size.width / bars
        for (i in 0 until bars) {
            val envelope = 1f - abs(i - bars / 2) / (bars / 2f + 1)
            val h = (size.height * amplitude * envelope * abs(sin(shift + i * 0.55f))).coerceAtLeast(3f)
            val x = step * (i + 0.5f)
            drawLine(Jade, Offset(x, center.y - h / 2), Offset(x, center.y + h / 2), step * 0.4f, StrokeCap.Round)
        }
    }
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Mist)

@Composable
fun Toggle(label: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            hint?.let { Hint(it) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
