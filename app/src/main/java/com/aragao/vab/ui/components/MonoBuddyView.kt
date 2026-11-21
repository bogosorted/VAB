package com.aragao.vab.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.buddy.MonoBuddyEngine
import com.aragao.vab.core.buddy.MonoShapeMode
import com.aragao.vab.overlay.MonoBuddyRenderer
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun MonoBuddyView(
    mode: MonoShapeMode,
    facePattern: FacePattern = FacePattern.BLINK_CYCLE,
    overrideFaceIndex: Int? = null,
    audioAmplitude: Float = 0f,
    drawDarkStageBg: Boolean = true,
    cornerRadiusDp: Float = 8f,
    isCompact: Boolean = false,
    outlineFactor: Float = 1.0f,
    cadenceMs: Long = 1600L,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val renderer = remember(context) { MonoBuddyRenderer(context) }
    val shuffleBag = remember { mutableListOf<Int>() }

    var internalFaceIdx by remember { mutableIntStateOf(MonoBuddyEngine.firstIndexForMode(mode)) }
    var isBlinking by remember { mutableStateOf(false) }
    var animTimeSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(mode) {
        if (overrideFaceIndex == null) {
            internalFaceIdx = MonoBuddyEngine.firstIndexForMode(mode)
        }
    }

    LaunchedEffect(mode, facePattern, cadenceMs, overrideFaceIndex) {
        if (overrideFaceIndex != null) return@LaunchedEffect
        while (isActive) {
            val stepDelay = if (facePattern == FacePattern.ACOUSTIC) {
                maxOf(450L, (cadenceMs * 0.55f).toLong())
            } else {
                cadenceMs
            }
            delay(stepDelay)
            if (facePattern == FacePattern.BLINK_CYCLE && mode != MonoShapeMode.TERMINAL) {
                isBlinking = true
                delay(130L)
                isBlinking = false
            }
            internalFaceIdx = MonoBuddyEngine.stepFaceIndex(
                currentIndex = internalFaceIdx,
                pattern = facePattern,
                mode = mode,
                shuffleHistory = shuffleBag
            )
        }
    }

    LaunchedEffect(mode, facePattern) {
        val startNs = withFrameNanos { it }
        while (isActive) {
            val frameNs = withFrameNanos { it }
            animTimeSec = (frameNs - startNs) / 1_000_000_000f
            if (mode != MonoShapeMode.SPIKY14 && mode != MonoShapeMode.TERMINAL) {
                // Idle leve: reduz taxa de recomposição visual quando não está pulsando
                delay(180L)
            }
        }
    }

    val targetSpike = when {
        mode != MonoShapeMode.SPIKY14 -> 1.0f
        audioAmplitude > 0.05f -> (0.55f + audioAmplitude * 0.65f).coerceIn(0.45f, 1.2f)
        else -> 0.85f + 0.25f * abs(sin(animTimeSec * 2.8f))
    }
    val smoothSpike by animateFloatAsState(
        targetValue = targetSpike,
        animationSpec = tween(durationMillis = 120),
        label = "spike"
    )

    val effectiveFaceIdx = overrideFaceIndex ?: internalFaceIdx

    Canvas(modifier = modifier) {
        val cornerPx = cornerRadiusDp.dp.toPx()
        drawIntoCanvas { canvas ->
            renderer.draw(
                canvas = canvas.nativeCanvas,
                widthPx = size.width,
                heightPx = size.height,
                mode = mode,
                faceIndex = effectiveFaceIdx,
                isBlinking = isBlinking,
                timeSec = animTimeSec,
                spikeFactor = smoothSpike,
                outlineFactor = outlineFactor,
                drawDarkStageBg = drawDarkStageBg,
                stageCornerRadiusPx = cornerPx,
                isCompactOverlay = isCompact
            )
        }
    }
}
