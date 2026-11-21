package com.aragao.vab.core.buddy

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.os.Build
import com.aragao.vab.MainActivity

object AppIconManager {

    private const val ALIAS_COUNT = 10

    /**
     * Alterna o ícone oficial no Launcher entre Papel Névoa (#E2E6DC -> BuddyIconAlias0)
     * e Petróleo Noite (#1A2E33 -> BuddyIconAlias1) conforme escolha do usuário.
     */
    fun syncBrandLauncherIcon(context: Context, darkIcon: Boolean) {
        val targetIdx = if (darkIcon) 1 else 0
        syncAliasIndex(context, targetIdx)
    }

    /**
     * Sincroniza alias mantendo o novo visual da marca (Névoa padrão ou variantes).
     */
    fun syncLauncherAlias(context: Context, dna: BuddyDna, darkIcon: Boolean = false) {
        val targetIdx = if (darkIcon) 1 else 0
        syncAliasIndex(context, targetIdx)
    }

    private fun syncAliasIndex(context: Context, targetIdx: Int) {
        runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            val safeIdx = targetIdx.coerceIn(0, ALIAS_COUNT - 1)
            val targetComp = ComponentName(pkg, "$pkg.BuddyIconAlias$safeIdx")

            val currentTargetState = pm.getComponentEnabledSetting(targetComp)
            val isTargetEnabled = currentTargetState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                (safeIdx == 0 && currentTargetState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)

            if (!isTargetEnabled) {
                pm.setComponentEnabledSetting(
                    targetComp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }

            for (i in 0 until ALIAS_COUNT) {
                if (i == safeIdx) continue
                val comp = ComponentName(pkg, "$pkg.BuddyIconAlias$i")
                val state = pm.getComponentEnabledSetting(comp)
                val isCurrentlyEnabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (i == 0 && state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                if (isCurrentlyEnabled) {
                    pm.setComponentEnabledSetting(
                        comp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
        }
    }

    /**
     * Renderiza o ícone oficial da nova marca VAB (Ciano #2B7A88 + Outline Branco #FFFFFF
     * sobre fundo Névoa #E2E6DC ou Petróleo #1A2E33) em alta resolução para Recents e Atalhos.
     */
    fun createExactBuddyIconBitmap(
        dna: BuddyDna,
        sizePx: Int = 192,
        darkBg: Boolean = false,
        mode: MonoShapeMode = MonoShapeMode.SPIKY14
    ): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) MonoBuddyEngine.COLOR_PETROL_NIGHT else MonoBuddyEngine.COLOR_MIST_BG
            style = Paint.Style.FILL
        }
        val corner = sizePx * 0.22f
        val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        canvas.drawRoundRect(rect, corner, corner, bgPaint)

        val scale = sizePx / 512f
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val polys = MonoBuddyEngine.polygonVerticesSvg(mode, timeSec = 0f, spikeFactor = 1.0f)

        val path = Path()
        for (poly in polys) {
            if (poly.isEmpty()) continue
            path.moveTo(cx + poly[0].first * scale, cy + poly[0].second * scale)
            for (i in 1 until poly.size) {
                path.lineTo(cx + poly[i].first * scale, cy + poly[i].second * scale)
            }
            path.close()
        }

        val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MonoBuddyEngine.COLOR_CLAY_ORANGE
            style = Paint.Style.STROKE
            strokeWidth = 26.0f * scale
            strokeJoin = Paint.Join.MITER
            strokeMiter = 10f
        }
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MonoBuddyEngine.COLOR_WHITE_OUTLINE
            style = Paint.Style.STROKE
            strokeWidth = 18.0f * scale
            strokeJoin = Paint.Join.MITER
            strokeMiter = 10f
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MonoBuddyEngine.COLOR_DEEP_CYAN
            style = Paint.Style.FILL
        }

        canvas.drawPath(path, hairlinePaint)
        canvas.drawPath(path, outlinePaint)
        canvas.drawPath(path, fillPaint)

        // Olhos vetoriais nítidos "( ⊙_⊙ )" em branco puro dentro do corpo
        val placement = MonoBuddyEngine.placementFor(mode)
        val fx = cx + placement.offsetXSvg * scale
        val fy = cy + placement.offsetYSvg * scale
        val fs = scale * placement.textScale

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MonoBuddyEngine.COLOR_WHITE_OUTLINE
            style = Paint.Style.STROKE
            strokeWidth = 5.2f * fs
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MonoBuddyEngine.COLOR_WHITE_OUTLINE
            style = Paint.Style.FILL
        }

        canvas.drawCircle(fx - 34f * fs, fy - 8f * fs, 14f * fs, strokePaint)
        canvas.drawCircle(fx - 34f * fs, fy - 8f * fs, 5f * fs, dotPaint)
        canvas.drawCircle(fx + 34f * fs, fy - 8f * fs, 14f * fs, strokePaint)
        canvas.drawCircle(fx + 34f * fs, fy - 8f * fs, 5f * fs, dotPaint)
        val mouthRect = RectF(fx - 8f * fs, fy + 13f * fs, fx + 8f * fs, fy + 25f * fs)
        canvas.drawRoundRect(mouthRect, 3f * fs, 3f * fs, strokePaint)

        // Bloco cursor laranja interno estilo terminal
        val innerCursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MonoBuddyEngine.COLOR_CLAY_ORANGE
            style = Paint.Style.FILL
        }
        canvas.drawRect(
            fx + 56f * fs,
            fy - 12f * fs,
            fx + 66f * fs,
            fy + 12f * fs,
            innerCursorPaint
        )

        return out
    }

    @Suppress("DEPRECATION")
    fun updateActivityTaskDescription(activity: Activity, dna: BuddyDna, darkIcon: Boolean = false) {
        runCatching {
            val bmp = createExactBuddyIconBitmap(dna, 128, darkBg = darkIcon)
            val barColor = if (darkIcon) MonoBuddyEngine.COLOR_PETROL_NIGHT else Color.parseColor("#FFF1EFE6")
            activity.setTaskDescription(
                ActivityManager.TaskDescription("VAB", bmp, barColor)
            )
        }
    }

    fun pinExactBuddyShortcut(context: Context, dna: BuddyDna, darkIcon: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return
            val bmp = createExactBuddyIconBitmap(dna, 192, darkBg = darkIcon)
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val info = ShortcutInfo.Builder(context, "vab_buddy_brand_${if (darkIcon) "dark" else "mist"}")
                .setShortLabel("VAB")
                .setLongLabel("VAB Notas (${dna.code})")
                .setIcon(Icon.createWithBitmap(bmp))
                .setIntent(launchIntent)
                .build()
            sm.dynamicShortcuts = listOf(info)
            if (sm.isRequestPinShortcutSupported) {
                sm.requestPinShortcut(info, null)
            }
        }
    }
}
