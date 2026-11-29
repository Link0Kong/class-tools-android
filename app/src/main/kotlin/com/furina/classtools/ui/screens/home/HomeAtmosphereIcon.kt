package com.furina.classtools.ui.screens.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.furina.classtools.features.home.HomeAtmosphere
import com.furina.classtools.features.home.HomeCardSections
import com.furina.classtools.features.home.HomeWeather
import com.furina.classtools.ui.theme.LocalCtDarkTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

private const val PULSE_MS = 460
private const val FEEDBACK_MS = 2200L

internal val HomeAtmosphere.feedback: String
    get() = when (this) {
        HomeAtmosphere.RAIN -> "伞尖落了两滴雨。"
        HomeAtmosphere.SUN -> "一圈暖光。"
        HomeAtmosphere.NIGHT -> "留一盏晚间小灯。"
        HomeAtmosphere.PARTLY_CLOUDY -> "几朵云。"
        HomeAtmosphere.CLOUD -> "几朵云。"
        HomeAtmosphere.OVERCAST -> "一层阴云。"
        HomeAtmosphere.FOG -> "几道雾线。"
        HomeAtmosphere.SNOW -> "一片雪花。"
        HomeAtmosphere.STORM -> "当前有雷雨。"
        HomeAtmosphere.HEAVY_RAIN -> "当前有降水。"
    }

internal class HomeAtmosphereResponse(val active: Boolean) {
    val progress = Animatable(0f)
    var showFeedback by mutableStateOf(false)
        private set
    var tap by mutableIntStateOf(0)
        private set

    fun trigger() {
        if (!active || showFeedback) return
        showFeedback = true
        tap += 1
    }

    suspend fun play(motion: Boolean) {
        progress.snapTo(0f)
        if (tap == 0) return
        if (motion) {
            progress.animateTo(1f, tween(PULSE_MS, easing = LinearEasing))
            progress.snapTo(0f)
        }
        delay(FEEDBACK_MS - if (motion) PULSE_MS else 0)
        showFeedback = false
    }
}

@Composable
internal fun rememberHomeAtmosphereResponse(
    scene: HomeAtmosphere?,
    account: String,
    sessionIssuedAt: Long,
    active: Boolean,
    motion: Boolean,
    regionId: String?,
    weather: HomeWeather?,
    configuration: HomeCardSections?,
    date: java.time.LocalDate,
    dark: Boolean,
): HomeAtmosphereResponse? {
    // Keep the artwork visible as the workbench gives way to another page.
    if (scene == null) return null
    val response = remember(scene, account, sessionIssuedAt, active, motion, regionId, weather, configuration, date, dark) {
        HomeAtmosphereResponse(active)
    }
    LaunchedEffect(response, response.tap) {
        if (active) response.play(motion)
    }
    return response
}

@Composable
internal fun HomeAtmosphereIcon(scene: HomeAtmosphere, response: HomeAtmosphereResponse) {
    val label = when (scene) {
        HomeAtmosphere.RAIN -> "轻点小伞"
        HomeAtmosphere.SUN -> "轻点太阳"
        HomeAtmosphere.NIGHT -> "晚间小灯"
        HomeAtmosphere.PARTLY_CLOUDY -> "晴间云朵"
        HomeAtmosphere.CLOUD -> "云朵"
        HomeAtmosphere.OVERCAST -> "阴天云层"
        HomeAtmosphere.FOG -> "雾线"
        HomeAtmosphere.SNOW -> "雪花"
        HomeAtmosphere.STORM -> "雷雨"
        HomeAtmosphere.HEAVY_RAIN -> "较强降水"
    }
    val colors = MaterialTheme.colorScheme
    val warm = if (LocalCtDarkTheme.current) Color(0xFFFFD580) else Color(0xFF8C5B19)
    val accent = when (scene) {
        HomeAtmosphere.SUN, HomeAtmosphere.NIGHT -> warm
        HomeAtmosphere.RAIN, HomeAtmosphere.HEAVY_RAIN, HomeAtmosphere.SNOW -> colors.primary
        else -> colors.onSurfaceVariant
    }

    Box(
        modifier = Modifier.size(52.dp).testTag("home_context_atmosphere")
            .clickable(enabled = response.active, role = Role.Button, onClick = response::trigger)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(36.dp)) {
            val phase = response.progress.value
            val glow = sin(PI * phase).toFloat().coerceAtLeast(0f)
            scale(size.width / 36f, pivot = Offset.Zero) {
                when (scene) {
                    HomeAtmosphere.RAIN -> drawRain(accent, phase, glow)
                    HomeAtmosphere.SUN -> drawSun(accent, glow)
                    HomeAtmosphere.NIGHT -> drawLamp(accent, glow)
                    HomeAtmosphere.PARTLY_CLOUDY, HomeAtmosphere.CLOUD, HomeAtmosphere.OVERCAST ->
                        drawCloud(accent, warm, scene, glow)
                    HomeAtmosphere.FOG -> drawFog(accent, glow)
                    HomeAtmosphere.SNOW -> drawSnow(accent, glow)
                    HomeAtmosphere.STORM -> drawStorm(accent)
                    HomeAtmosphere.HEAVY_RAIN -> drawRain(accent, 0f, 0f)
                }
            }
        }
    }
}

private fun DrawScope.drawRain(accent: Color, phase: Float, glow: Float) {
    val tilt = -8f * sin(2 * PI * phase).toFloat()
    rotate(tilt, pivot = Offset(17f, 19f)) {
        val canopy = Path().apply {
            moveTo(5f, 20f)
            cubicTo(7f, 8f, 27f, 8f, 29f, 20f)
            quadraticTo(26f, 17f, 23f, 20f)
            quadraticTo(20f, 17f, 17f, 20f)
            quadraticTo(14f, 17f, 11f, 20f)
            quadraticTo(8f, 17f, 5f, 20f)
            close()
        }
        drawPath(canopy, accent.copy(alpha = 0.14f))
        drawPath(canopy, accent, style = Stroke(1.65f, join = StrokeJoin.Round))
        val handle = Path().apply {
            moveTo(17f, 20f)
            lineTo(17f, 28f)
            cubicTo(17f, 33f, 24f, 33f, 24f, 28f)
        }
        drawPath(handle, accent, style = Stroke(1.65f, cap = StrokeCap.Round))
    }
    drawLine(accent.copy(alpha = 0.65f + 0.30f * glow), Offset(25f, 4f + glow), Offset(23f, 7f + glow),
        strokeWidth = 1.6f, cap = StrokeCap.Round)
    drawLine(accent.copy(alpha = 0.72f + 0.23f * glow), Offset(32f, 8f + 2f * glow), Offset(30f, 11f + 2f * glow),
        strokeWidth = 1.6f, cap = StrokeCap.Round)
}

private fun DrawScope.drawSun(accent: Color, glow: Float) {
    val center = Offset(18f, 18f)
    drawCircle(accent.copy(alpha = 0.045f + 0.12f * glow), 14f + 3f * glow, center)
    drawCircle(accent.copy(alpha = 0.18f + 0.20f * glow), 6.4f, center)
    drawCircle(accent, 6.4f, center, style = Stroke(1.7f))
    for (ray in 0..7) {
        val angle = PI * ray / 4
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        drawLine(accent, center + direction * 10f, center + direction * (13.6f + 2f * glow),
            strokeWidth = 1.65f, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawLamp(accent: Color, glow: Float) {
    drawCircle(accent.copy(alpha = 0.06f + 0.19f * glow), 9f + 5f * glow, Offset(18f, 19f))
    val shade = Path().apply {
        moveTo(13.6f, 8.5f)
        lineTo(22.4f, 8.5f)
        lineTo(27f, 19f)
        lineTo(9f, 19f)
        close()
    }
    drawPath(shade, accent.copy(alpha = 0.14f + 0.29f * glow))
    drawPath(shade, accent, style = Stroke(1.7f, join = StrokeJoin.Round))
    drawLine(accent, Offset(18f, 19.8f), Offset(18f, 28f), strokeWidth = 1.7f, cap = StrokeCap.Round)
    drawCircle(accent, 0.9f, Offset(28f, 8f))
    drawLine(accent, Offset(12.7f, 28f), Offset(23.3f, 28f), strokeWidth = 1.7f, cap = StrokeCap.Round)
}

private fun DrawScope.drawCloud(accent: Color, warm: Color, scene: HomeAtmosphere, pulse: Float) {
    if (scene == HomeAtmosphere.PARTLY_CLOUDY) {
        drawArc(warm, 190f, 170f, false, Offset(17f, 7f), Size(12f, 12f),
            style = Stroke(1.7f, cap = StrokeCap.Round))
    }
    translate(left = 2.5f * pulse) {
        val cloud = Path().apply {
            moveTo(10f, 25f)
            cubicTo(3f, 25f, 4f, 16f, 11f, 17f)
            cubicTo(13f, 11f, 22f, 11f, 24f, 18f)
            cubicTo(31f, 16f, 33f, 25f, 26f, 25f)
            close()
        }
        drawPath(cloud, accent.copy(alpha = 0.13f))
        drawPath(cloud, accent, style = Stroke(1.7f, join = StrokeJoin.Round))
    }
    if (scene == HomeAtmosphere.OVERCAST) {
        drawLine(accent, Offset(10f - pulse, 29f), Offset(26f - pulse, 29f), 1.7f, StrokeCap.Round)
    }
}

private fun DrawScope.drawFog(accent: Color, pulse: Float) {
    for (row in 0..2) {
        val shift = if (row == 1) -2f * pulse else 2f * pulse
        val y = 12f + 6f * row
        drawLine(accent, Offset(7f + shift, y), Offset(29f + shift, y), 1.7f, StrokeCap.Round)
    }
}

private fun DrawScope.drawSnow(accent: Color, pulse: Float) {
    val center = Offset(18f, 17f + 2f * pulse)
    for (arm in 0..5) {
        val angle = PI * arm / 3
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        val side = Offset(-direction.y, direction.x)
        drawLine(accent, center, center + direction * 11f, 1.7f, StrokeCap.Round)
        for (branch in -1..1 step 2) {
            drawLine(accent, center + direction * 7f,
                center + direction * 9.5f + side * (3f * branch), 1.7f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawStorm(accent: Color) {
    val bolt = Path().apply {
        moveTo(20f, 6f)
        lineTo(11f, 20f)
        lineTo(18f, 20f)
        lineTo(16f, 30f)
        lineTo(25f, 16f)
        lineTo(18f, 16f)
        close()
    }
    drawPath(bolt, accent.copy(alpha = 0.14f))
    drawPath(bolt, accent, style = Stroke(1.7f, join = StrokeJoin.Round))
}
