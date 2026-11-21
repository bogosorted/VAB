package com.aragao.vab.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.aragao.vab.R
import com.aragao.vab.core.buddy.MonoBuddyEngine
import com.aragao.vab.core.buddy.MonoShapeMode
import kotlin.math.ceil

/**
 * Renderizador nativo unificado do Buddy VAB-Brand-UX:
 * - Geometria idêntica ao `vab_vertex_buddy.agsl` e `generate_brand_assets.py`
 * - Corpo sólido monocromático #2B7A88 + outline branco puro #FFFFFF + hairline sutil de contraste
 * - Zero degradês, zero efeitos holográficos, zero moldura quadrada no overlay
 * - Rosto tipográfico da biblioteca de 40 kaomojis + cursor argila #C87A53 no modo Terminal
 */
class MonoBuddyRenderer(context: Context) {

    private val monoTypeface: Typeface = runCatching {
        ResourcesCompat.getFont(context, R.font.ibm_plex_mono_bold) ?: Typeface.MONOSPACE
    }.getOrElse { Typeface.MONOSPACE }

    private val path = Path()
    private val bgRect = RectF()
    private val cursorRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_PETROL_NIGHT
        style = Paint.Style.FILL
    }

    private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_CLAY_ORANGE // outline laranja externo visível no preto e no claro
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeMiter = 10f
    }

    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_WHITE_OUTLINE
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeMiter = 10f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_DEEP_CYAN
        style = Paint.Style.FILL
    }

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(monoTypeface, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_CLAY_ORANGE
        style = Paint.Style.FILL
    }

    private val orangeAccentStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_CLAY_ORANGE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val orangeAccentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_CLAY_ORANGE
        style = Paint.Style.FILL
    }

    fun draw(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        mode: MonoShapeMode,
        faceIndex: Int,
        isBlinking: Boolean,
        timeSec: Float,
        spikeFactor: Float = 1.0f,
        outlineFactor: Float = 1.0f,
        drawDarkStageBg: Boolean = false,
        stageCornerRadiusPx: Float = 0f,
        isCompactOverlay: Boolean = false
    ) {
        if (widthPx <= 1f || heightPx <= 1f) return

        val dim = minOf(widthPx, heightPx)
        val cx = widthPx / 2f
        val cy = heightPx / 2f
        val s = dim / 512f

        if (drawDarkStageBg) {
            bgRect.set(0f, 0f, widthPx, heightPx)
            if (stageCornerRadiusPx > 0f) {
                canvas.drawRoundRect(bgRect, stageCornerRadiusPx, stageCornerRadiusPx, bgPaint)
            } else {
                canvas.drawRect(bgRect, bgPaint)
            }
        }

        val polys = MonoBuddyEngine.polygonVerticesSvg(mode, timeSec, spikeFactor)
        path.reset()
        for (poly in polys) {
            if (poly.isEmpty()) continue
            path.moveTo(cx + poly[0].first * s, cy + poly[0].second * s)
            for (i in 1 until poly.size) {
                path.lineTo(cx + poly[i].first * s, cy + poly[i].second * s)
            }
            path.close()
        }

        val strokeW = (20.0f * outlineFactor * s).coerceAtLeast(2.2f)
        hairlinePaint.strokeWidth = strokeW * 1.48f
        outlinePaint.strokeWidth = strokeW

        canvas.drawPath(path, hairlinePaint)
        canvas.drawPath(path, outlinePaint)
        canvas.drawPath(path, fillPaint)

        // Rosto Kaomoji ajustado ao polígono ativo
        val placement = MonoBuddyEngine.placementFor(mode)
        val fx = cx + placement.offsetXSvg * s
        val fy = cy + placement.offsetYSvg * s

        val rawFaceText = if (isBlinking && mode != MonoShapeMode.TERMINAL) {
            if (isCompactOverlay) "-_-" else "( -_- )"
        } else {
            MonoBuddyEngine.displayFaceText(faceIndex, mode, isCompactOverlay)
        }

        val availPx = when (mode) {
            MonoShapeMode.CHECKMARK -> 114f * s
            MonoShapeMode.EXCLAIM -> 116f * s
            MonoShapeMode.QUESTION -> 168f * s
            MonoShapeMode.TERMINAL -> 166f * s
            MonoShapeMode.SPIKY14 -> 182f * s
            MonoShapeMode.OCTAGON -> 158f * s
        }
        val charCount = (rawFaceText.length + 1).coerceAtLeast(3)
        val maxFacePx = (44f * s * placement.textScale).coerceAtLeast(8f)
        val minFacePx = 6f.coerceAtMost(maxFacePx)
        val baseSize = (availPx / (charCount * 0.58f)).coerceIn(minFacePx, maxFacePx)
        facePaint.textSize = baseSize

        val fm = facePaint.fontMetrics
        val baselineY = fy - (fm.ascent + fm.descent) / 2f

        val txtW = facePaint.measureText(rawFaceText)
        val cursorW = (baseSize * if (placement.showTerminalCursor) 0.36f else 0.24f).coerceAtLeast(2.4f)
        val cursorH = (baseSize * if (placement.showTerminalCursor) 0.85f else 0.62f).coerceAtLeast(4.5f)
        val gap = (baseSize * 0.14f).coerceAtLeast(1.8f)
        val textCenterX = fx - (cursorW + gap) / 2f
        canvas.drawText(rawFaceText, textCenterX, baselineY, facePaint)

        // Caractere/cursor laranja (#E07A4B) dentro do corpo do Buddy em todos os modos
        val cursorVisible = if (placement.showTerminalCursor) ((timeSec * 2.2f).toInt() % 2 == 0) else true
        if (cursorVisible) {
            val curLeft = textCenterX + txtW / 2f + gap
            val curTop = fy - cursorH / 2f
            cursorRect.set(curLeft, curTop, curLeft + cursorW, curTop + cursorH)
            canvas.drawRect(cursorRect, cursorPaint)
        }
    }
}

/**
 * Extrai contagem segura de pontos sem quebrar pares substitutos UTF-16.
 */
internal fun safeCodePointCount(text: String): Int = ceil(text.codePointCount(0, text.length).toDouble()).toInt()
