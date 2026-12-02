package com.aragao.vab.overlay

import com.aragao.vab.data.queue.QueueItemEntity
import com.aragao.vab.data.queue.QueueStatus

enum class OverlayPillMode {
    RECORDING,
    ACTIVE_JOB,
    IDLE
}

/**
 * Calculador puro e determinístico de limites de tela e estado contextual para o Buddy Flutuante (SPEC-09, SPEC-17).
 * Recalcula dinamicamente as bordas em modo Retrato (Portrait) e Paisagem (Landscape)
 * sem congelar as dimensões iniciais do `onCreate`.
 */
object OverlayBoundsCalculator {

    const val EDGE_TUCK_FRACTION = 0.22f

    fun safeMinY(statusBarHeightPx: Int, topMarginPx: Int): Int {
        return (statusBarHeightPx + topMarginPx).coerceAtLeast(0)
    }

    fun safeMaxY(
        screenHeightPx: Int,
        statusBarHeightPx: Int,
        navBarHeightPx: Int,
        viewHeightPx: Int,
        topMarginPx: Int,
        bottomMarginPx: Int
    ): Int {
        val min = safeMinY(statusBarHeightPx, topMarginPx)
        return (screenHeightPx - navBarHeightPx - viewHeightPx - bottomMarginPx)
            .coerceAtLeast(min)
    }

    fun clampY(
        y: Int,
        screenHeightPx: Int,
        statusBarHeightPx: Int,
        navBarHeightPx: Int,
        viewHeightPx: Int,
        topMarginPx: Int,
        bottomMarginPx: Int
    ): Int {
        val min = safeMinY(statusBarHeightPx, topMarginPx)
        val max = safeMaxY(screenHeightPx, statusBarHeightPx, navBarHeightPx, viewHeightPx, topMarginPx, bottomMarginPx)
        return y.coerceIn(min, max)
    }

    fun clampDragX(x: Int, screenWidthPx: Int, bubbleSizePx: Int): Int {
        val overhang = (bubbleSizePx * 0.15f).toInt()
        val minX = -overhang
        val maxX = (screenWidthPx - bubbleSizePx + overhang).coerceAtLeast(minX)
        return x.coerceIn(minX, maxX)
    }

    fun isDockedOnRight(x: Int, screenWidthPx: Int, bubbleSizePx: Int): Boolean {
        return (x + bubbleSizePx / 2) >= (screenWidthPx / 2)
    }

    fun targetStealthX(screenWidthPx: Int, bubbleSizePx: Int, onRight: Boolean): Int {
        val tucked = (bubbleSizePx * EDGE_TUCK_FRACTION).toInt()
        return if (onRight) screenWidthPx - bubbleSizePx + tucked else -tucked
    }

    fun targetExpandedX(screenWidthPx: Int, bubbleSizePx: Int, marginPx: Int, onRight: Boolean): Int {
        return if (onRight) {
            (screenWidthPx - bubbleSizePx - marginPx).coerceAtLeast(marginPx)
        } else {
            marginPx
        }
    }

    fun targetAssistiveRestX(screenWidthPx: Int, bubbleSizePx: Int, edgeMarginPx: Int, onRight: Boolean): Int {
        return if (onRight) {
            (screenWidthPx - bubbleSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        } else {
            edgeMarginPx
        }
    }

    /**
     * Posição vertical inicial no quadrante superior esquerdo, um pouco mais perto do meio do que do topo (~36%).
     */
    fun initialAssistiveRestingY(
        screenHeightPx: Int,
        statusBarHeightPx: Int,
        navBarHeightPx: Int,
        viewHeightPx: Int,
        topMarginPx: Int,
        bottomMarginPx: Int
    ): Int {
        val target = (screenHeightPx * 0.36f).toInt()
        return clampY(
            y = target,
            screenHeightPx = screenHeightPx,
            statusBarHeightPx = statusBarHeightPx,
            navBarHeightPx = navBarHeightPx,
            viewHeightPx = viewHeightPx,
            topMarginPx = topMarginPx,
            bottomMarginPx = bottomMarginPx
        )
    }

    fun resolvePillMode(isRecording: Boolean, activeJobCount: Int): OverlayPillMode = when {
        isRecording -> OverlayPillMode.RECORDING
        activeJobCount > 0 -> OverlayPillMode.ACTIVE_JOB
        else -> OverlayPillMode.IDLE
    }

    fun filterActiveJobs(items: List<QueueItemEntity>): List<QueueItemEntity> {
        val activeStatuses = setOf(
            QueueStatus.DECIDING,
            QueueStatus.TRANSCRIBING,
            QueueStatus.PENDING,
            QueueStatus.WAITING_EDITOR
        )
        return items.filter { it.status in activeStatuses }
    }
}
