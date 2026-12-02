package com.aragao.vab.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aragao.vab.R
import com.aragao.vab.core.ai.ModelDownloadState
import com.aragao.vab.core.ai.ModelDownloadStatus
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.markdown.SectionRuleConfig
import com.aragao.vab.core.markdown.TicketScheduleHelper
import com.aragao.vab.data.settings.VabSettings
import com.aragao.vab.ui.theme.VabFonts
import com.aragao.vab.ui.theme.VabTheme
import kotlin.math.PI
import kotlin.math.sin

object OnboardingProfileBuilder {

    val ROLE_OPTIONS: List<String> = listOf(
        "Universitário",
        "Estudante",
        "Trabalho CLT/PJ",
        "Autônomo / Projetos",
        "Treino / Academia",
        "Casa & Rotina"
    )

    val WEEKDAY_OPTIONS: List<Pair<Int, String>> = listOf(
        1 to "Seg",
        2 to "Ter",
        3 to "Qua",
        4 to "Qui",
        5 to "Sex",
        6 to "Sáb",
        7 to "Dom"
    )

    val PRESET_REMINDER_TIMES: List<String> = listOf(
        "08:00",
        "12:00",
        "14:00",
        "18:00",
        "20:00",
        "21:30"
    )

    fun defaultDescriptionForPriority(name: String): String {
        val preset = VabSettings.PRESET_PRIORITY_SECTIONS.firstOrNull {
            it.name.equals(name.trim(), ignoreCase = true)
        }
        if (preset != null) return preset.description
        return "Tarefas, compromissos, prazos e anotações ligadas a ${name.trim()}."
    }

    fun buildSections(selectedNames: List<String>): List<SectionRuleConfig> {
        val clean = selectedNames
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("Todos", ignoreCase = true) }
            .distinctBy { it.lowercase() }
        val finalNames = if (clean.isEmpty()) listOf("Geral") else clean
        return finalNames.map { name ->
            SectionRuleConfig(
                name = name,
                description = defaultDescriptionForPriority(name)
            )
        }
    }

    fun formatDaysSummary(days: Set<Int>): String {
        val sorted = days.filter { it in 1..7 }.sorted()
        if (sorted.isEmpty()) return ""
        if (sorted == listOf(1, 2, 3, 4, 5, 6, 7)) return "todos os dias"
        if (sorted == listOf(1, 2, 3, 4, 5)) return "Seg a Sex"
        if (sorted == listOf(6, 7)) return "Sáb e Dom"
        val map = WEEKDAY_OPTIONS.toMap()
        return sorted.mapNotNull { map[it] }.joinToString(", ")
    }

    fun buildPersonalContext(
        displayName: String,
        roles: List<String>,
        reminderDays: Set<Int>,
        reminderTimes: List<String>,
        customRoutine: String,
        selectedPriorities: List<String>
    ): String {
        val parts = mutableListOf<String>()
        val cleanName = displayName.trim()
        if (cleanName.isNotEmpty()) {
            parts.add("Usuário: $cleanName.")
        }
        val cleanRoles = roles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanRoles.isNotEmpty()) {
            parts.add("Perfil: ${cleanRoles.joinToString(", ")}.")
        }
        val daysText = formatDaysSummary(reminderDays)
        val cleanTimes = reminderTimes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        when {
            daysText.isNotEmpty() && cleanTimes.isNotEmpty() ->
                parts.add("Melhores momentos livres para lembretes: $daysText às ${cleanTimes.joinToString(", ")}.")
            daysText.isNotEmpty() ->
                parts.add("Dias preferidos para lembretes: $daysText.")
            cleanTimes.isNotEmpty() ->
                parts.add("Melhores horários livres para lembretes: ${cleanTimes.joinToString(", ")}.")
        }
        val cleanTags = selectedPriorities
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("Todos", ignoreCase = true) }
            .distinctBy { it.lowercase() }
        if (cleanTags.isNotEmpty()) {
            parts.add("Abas/tags de organização: ${cleanTags.joinToString(", ")}.")
        }
        val cleanCustom = customRoutine.trim().replace(Regex("\\s+"), " ")
        if (cleanCustom.isNotEmpty()) {
            val ended = if (cleanCustom.endsWith(".")) cleanCustom else "$cleanCustom."
            parts.add("Rotina e foco: $ended")
        }
        parts.add("Priorize entregas, provas e compromissos com prazo próximo como P1, tarefas importantes da semana como P2 e lembretes gerais sem urgência como P3.")
        return parts.joinToString(" ")
    }

    fun buildInitialMemories(displayName: String, roles: List<String>): List<String> {
        val out = mutableListOf<String>()
        val cleanName = displayName.trim()
        if (cleanName.isNotEmpty()) {
            out.add("Seu nome é $cleanName")
        }
        if (roles.any { it.contains("Universit", ignoreCase = true) }) {
            out.add("Você faz faculdade")
        }
        if (roles.any { it.contains("Treino", ignoreCase = true) }) {
            out.add("Você mantém rotina de exercícios")
        }
        return out
    }
}

private data class AmbientParticle(
    val xFraction: Float,
    val yOffset: Float,
    val radiusDp: Float,
    val speedFactor: Float,
    val swayAmplitudeDp: Float,
    val phaseRad: Float,
    val isAccent: Boolean,
    val alpha: Float
)

@Composable
private fun AmbientParticlesBackground(modifier: Modifier = Modifier) {
    val colors = VabTheme.colors
    val particles = remember {
        List(28) { idx ->
            val seed = (idx * 37 + 13) % 100
            AmbientParticle(
                xFraction = ((idx * 29 + 11) % 96 + 2) / 100f,
                yOffset = (idx * 0.137f) % 1f,
                radiusDp = 2.2f + (seed % 5) * 1.15f,
                speedFactor = 0.65f + (idx % 4) * 0.22f,
                swayAmplitudeDp = 8f + (idx % 5) * 5f,
                phaseRad = (idx * 0.9f),
                isAccent = idx % 3 == 0,
                alpha = if (colors.isDark) {
                    0.18f + (idx % 4) * 0.08f
                } else {
                    0.14f + (idx % 4) * 0.07f
                }
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "vab_onboarding_particles")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "particle_drift"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val orange = colors.clayOrange
        val cyan = if (colors.isDark) Color(0xFF38BDF8) else colors.deepCyan

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    orange.copy(alpha = if (colors.isDark) 0.12f else 0.10f),
                    Color.Transparent
                ),
                center = Offset(w * 0.5f, h * 0.20f),
                radius = w * 0.62f
            ),
            radius = w * 0.62f,
            center = Offset(w * 0.5f, h * 0.20f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    cyan.copy(alpha = if (colors.isDark) 0.10f else 0.09f),
                    Color.Transparent
                ),
                center = Offset(w * 0.85f, h * 0.78f),
                radius = w * 0.55f
            ),
            radius = w * 0.55f,
            center = Offset(w * 0.85f, h * 0.78f)
        )

        particles.forEach { p ->
            val yFrac = (1f - ((p.yOffset + progress * p.speedFactor) % 1f))
            val sway = sin((progress * 2.0 * PI + p.phaseRad)).toFloat() * p.swayAmplitudeDp.dp.toPx()
            val x = (p.xFraction * w + sway).coerceIn(0f, w)
            val y = yFrac * h
            val edgeFade = (sin(yFrac * PI)).toFloat().coerceIn(0f, 1f)
            val baseColor = if (p.isAccent) orange else cyan
            val r = p.radiusDp.dp.toPx()

            drawCircle(
                color = baseColor.copy(alpha = p.alpha * edgeFade * 0.35f),
                radius = r * 2.6f,
                center = Offset(x, y)
            )
            drawCircle(
                color = baseColor.copy(alpha = p.alpha * edgeFade),
                radius = r,
                center = Offset(x, y)
            )
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    facePattern: FacePattern,
    downloadState: ModelDownloadState,
    isModelInstalled: Boolean,
    initialSections: List<SectionRuleConfig>,
    isFloatingBubbleEnabled: Boolean = false,
    onToggleFloatingBubble: (Boolean) -> Unit = {},
    onStartModelDownload: () -> Unit,
    onCancelModelDownload: () -> Unit,
    onComplete: (
        sections: List<SectionRuleConfig>,
        personalContext: String,
        initialMemories: List<String>,
        preferredReminderDays: Set<Int>,
        preferredReminderTimes: List<String>
    ) -> Unit
) {
    val colors = VabTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var step by rememberSaveable { mutableIntStateOf(0) } // 0=Boas-vindas | 1=Prioridades | 2=Perfil+Lembretes | 3=Sobreposição
    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var pendingOverlayEnable by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val allowed = Settings.canDrawOverlays(context)
                canDrawOverlays = allowed
                if (allowed && pendingOverlayEnable) {
                    pendingOverlayEnable = false
                    onToggleFloatingBubble(true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val presetNames = remember { VabSettings.PRESET_PRIORITY_SECTIONS.map { it.name } }
    val allAvailableTags = remember {
        mutableStateListOf<String>().apply {
            addAll(presetNames)
        }
    }
    // Começa vazio para o usuário escolher conscientemente pelo menos 1 prioridade
    val selectedTags = remember { mutableStateListOf<String>() }
    var customTagInput by rememberSaveable { mutableStateOf("") }

    var displayName by rememberSaveable { mutableStateOf("") }
    val selectedRoles = remember { mutableStateListOf<String>() }
    val selectedReminderDays = remember { mutableStateListOf<Int>() }
    val availableReminderTimes = remember {
        mutableStateListOf<String>().apply { addAll(OnboardingProfileBuilder.PRESET_REMINDER_TIMES) }
    }
    val selectedReminderTimes = remember { mutableStateListOf<String>() }
    var customTimeInput by rememberSaveable { mutableStateOf("") }
    var customTimeError by remember { mutableStateOf(false) }
    var customRoutine by rememberSaveable { mutableStateOf("") }

    fun addCustomPriority() {
        val clean = customTagInput.trim()
        if (clean.isEmpty() || clean.equals("Todos", ignoreCase = true)) {
            customTagInput = ""
            return
        }
        val existingMatch = allAvailableTags.firstOrNull { it.equals(clean, ignoreCase = true) }
        val targetName = existingMatch ?: clean
        if (existingMatch == null) {
            allAvailableTags.add(targetName)
        }
        if (selectedTags.none { it.equals(targetName, ignoreCase = true) }) {
            selectedTags.add(targetName)
        }
        customTagInput = ""
    }

    fun addCustomReminderTime() {
        val normalized = TicketScheduleHelper.normalizeTypedTime(customTimeInput)
        if (normalized == null) {
            customTimeError = true
            return
        }
        customTimeError = false
        if (normalized !in availableReminderTimes) {
            availableReminderTimes.add(normalized)
            availableReminderTimes.sort()
        }
        if (normalized !in selectedReminderTimes) {
            selectedReminderTimes.add(normalized)
            selectedReminderTimes.sort()
        }
        customTimeInput = ""
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
    ) {
        AmbientParticlesBackground(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Topo: marca + indicador de passos
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "VAB",
                    fontFamily = VabFonts.Syne,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    letterSpacing = 1.4.sp,
                    color = colors.clayOrange
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(4) { idx ->
                        val active = idx == step
                        val done = idx < step
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(if (active) 28.dp else 10.dp)
                                .background(
                                    when {
                                        active -> colors.clayOrange
                                        done -> colors.deepCyan
                                        else -> colors.ruleBorder
                                    },
                                    RoundedCornerShape(3.dp)
                                )
                        )
                    }
                }
            }

            if (downloadState.isDownloading) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = colors.deepCyanSoft.copy(alpha = 0.94f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.deepCyan.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Baixando Qwen3 1.7B em segundo plano • ${downloadState.progressPercent}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.deepCyanText
                                )
                                val speed = downloadState.formattedSpeed().takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                                Text(
                                    text = "${downloadState.formattedProgress()}$speed • você pode continuar normalmente",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkMuted
                                )
                            }
                            TextButton(
                                onClick = onCancelModelDownload,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("Pausar", style = MaterialTheme.typography.labelSmall, color = colors.alertCrimson)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp),
                            color = colors.clayOrange,
                            trackColor = colors.ruleBorder.copy(alpha = 0.45f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            when (step) {
                0 -> {
                    Surface(
                        color = colors.cardSurface.copy(alpha = if (colors.isDark) 0.86f else 0.90f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            1.2.dp,
                            if (isModelInstalled) colors.deepCyan else colors.ruleBorder.copy(alpha = 0.85f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.vab_icon_fg_idle),
                                contentDescription = "Logo VAB",
                                modifier = Modifier.size(124.dp)
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "Bem-vindo ao VAB",
                                fontFamily = VabFonts.Syne,
                                fontWeight = FontWeight.Bold,
                                fontSize = 28.sp,
                                lineHeight = 34.sp,
                                textAlign = TextAlign.Center,
                                color = colors.inkPrimary
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Surface(
                                color = if (isModelInstalled) colors.deepCyanSoft else colors.clayOrangeSoft,
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isModelInstalled) colors.deepCyan.copy(alpha = 0.45f) else colors.clayOrangeBorder
                                )
                            ) {
                                Text(
                                    text = if (isModelInstalled) {
                                        "IA OFFLINE PRONTA • QWEN3 1.7B"
                                    } else {
                                        "IA 100% OFFLINE • QWEN3 1.7B (Q4)"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isModelInstalled) colors.deepCyanText else colors.clayOrangeText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(18.dp))

                            Text(
                                text = "O VAB organiza suas tarefas, prazos e prioridades direto no seu celular, 100% offline. Para manter o app leve, o modelo Qwen3 1.7B (~1,03 GB) é baixado por dentro com raciocínio completo e roda em segundo plano usando pouca memória, sem travar nem fechar seus outros apps.",
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 15.5.sp,
                                    lineHeight = 23.sp
                                ),
                                textAlign = TextAlign.Center,
                                color = colors.inkPrimary.copy(alpha = 0.88f)
                            )

                            Spacer(modifier = Modifier.height(18.dp))

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = colors.ruleBorder.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth(0.75f)
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "Você não precisa esperar: o download acompanha a porcentagem pela notificação enquanto você configura suas abas e já começa a usar o app.",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                ),
                                textAlign = TextAlign.Center,
                                color = colors.inkMuted
                            )

                            if (downloadState.status == ModelDownloadStatus.ERROR && !downloadState.errorMessage.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Aviso: ${downloadState.errorMessage}",
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.alertCrimson
                                )
                            }
                        }
                    }
                }

                1 -> {
                    Surface(
                        color = colors.cardSurface.copy(alpha = if (colors.isDark) 0.86f else 0.90f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, colors.ruleBorder.copy(alpha = 0.85f)),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 22.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(
                                text = "Quais são suas principais prioridades de tarefas da vida?",
                                fontFamily = VabFonts.Syne,
                                fontWeight = FontWeight.Bold,
                                fontSize = 23.sp,
                                lineHeight = 29.sp,
                                textAlign = TextAlign.Center,
                                color = colors.inkPrimary
                            )

                            Text(
                                text = "Para que serve: cada prioridade escolhida vira uma aba e funciona como tag para a IA separar suas tarefas automaticamente. A aba Todos sempre reúne tudo junto.",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp
                                ),
                                textAlign = TextAlign.Center,
                                color = colors.inkMuted
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                allAvailableTags.forEach { tag ->
                                    val isSelected = selectedTags.any { it.equals(tag, ignoreCase = true) }
                                    val isCustom = presetNames.none { it.equals(tag, ignoreCase = true) }
                                    Surface(
                                        color = if (isSelected) colors.deepCyan else colors.mutedSurface,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(
                                            if (isSelected) 1.5.dp else 1.dp,
                                            if (isSelected) colors.clayOrange else colors.ruleBorder
                                        ),
                                        modifier = Modifier.clickable {
                                            if (isSelected) {
                                                selectedTags.removeAll { it.equals(tag, ignoreCase = true) }
                                            } else {
                                                selectedTags.add(tag)
                                            }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            Text(
                                                text = tag,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = if (isSelected) Color.White else colors.inkPrimary
                                            )
                                            if (isCustom) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Remover",
                                                    tint = if (isSelected) Color.White.copy(alpha = 0.8f) else colors.inkMuted,
                                                    modifier = Modifier
                                                        .size(15.dp)
                                                        .clickable {
                                                            allAvailableTags.removeAll { it.equals(tag, ignoreCase = true) }
                                                            selectedTags.removeAll { it.equals(tag, ignoreCase = true) }
                                                        }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = customTagInput,
                                    onValueChange = { customTagInput = it },
                                    label = { Text("Criar outra prioridade (ex: Casa, Finanças)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { addCustomPriority() }),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = { addCustomPriority() },
                                    enabled = customTagInput.isNotBlank(),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Adicionar", modifier = Modifier.size(20.dp))
                                }
                            }

                            Surface(
                                color = if (selectedTags.isEmpty()) colors.clayOrangeSoft.copy(alpha = 0.55f) else colors.mutedSurface.copy(alpha = 0.78f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selectedTags.isEmpty()) colors.clayOrangeBorder else colors.ruleBorder
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    if (selectedTags.isEmpty()) {
                                        Text(
                                            text = "Escolha pelo menos 1 prioridade acima para continuar",
                                            style = MaterialTheme.typography.labelMedium,
                                            textAlign = TextAlign.Center,
                                            color = colors.clayOrangeText
                                        )
                                    } else {
                                        Text(
                                            text = "Suas abas ficarão assim:",
                                            style = MaterialTheme.typography.labelSmall,
                                            textAlign = TextAlign.Center,
                                            color = colors.inkMuted
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = (listOf("Todos") + selectedTags).joinToString("  •  "),
                                            style = MaterialTheme.typography.titleSmall,
                                            textAlign = TextAlign.Center,
                                            color = colors.inkPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    Surface(
                        color = colors.cardSurface.copy(alpha = if (colors.isDark) 0.86f else 0.90f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, colors.ruleBorder.copy(alpha = 0.85f)),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "Seu perfil e horários livres",
                                fontFamily = VabFonts.Syne,
                                fontWeight = FontWeight.Bold,
                                fontSize = 23.sp,
                                lineHeight = 29.sp,
                                textAlign = TextAlign.Center,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Essas informações montam o contexto inicial da IA para ela priorizar tarefas (P1, P2, P3) do seu jeito e te avisar só nos melhores momentos.",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                ),
                                textAlign = TextAlign.Center,
                                color = colors.inkMuted
                            )

                            OutlinedTextField(
                                value = displayName,
                                onValueChange = { displayName = it },
                                label = { Text("Como prefere ser chamado? (opcional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "O que faz parte da sua rotina?",
                                    style = MaterialTheme.typography.titleSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "Ajuda a IA a entender o peso de cada tarefa na sua vida.",
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkMuted
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OnboardingProfileBuilder.ROLE_OPTIONS.forEach { role ->
                                        val selected = role in selectedRoles
                                        Surface(
                                            color = if (selected) colors.clayOrangeSoft else colors.mutedSurface,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) colors.clayOrange else colors.ruleBorder
                                            ),
                                            modifier = Modifier.clickable {
                                                if (selected) selectedRoles.remove(role) else selectedRoles.add(role)
                                            }
                                        ) {
                                            Text(
                                                text = role,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) colors.clayOrangeText else colors.inkPrimary,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = colors.ruleBorder.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth(0.8f)
                            )

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Quando você está mais livre para lembretes?",
                                    style = MaterialTheme.typography.titleSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "Usado para disparar avisos de tarefas sem horário fixo nos dias e horas em que você consegue agir, e para a IA sugerir horários compatíveis.",
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkMuted
                                )

                                // Dias da semana centralizados
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OnboardingProfileBuilder.WEEKDAY_OPTIONS.forEach { (dayNum, label) ->
                                        val selected = dayNum in selectedReminderDays
                                        Surface(
                                            color = if (selected) colors.deepCyan else colors.mutedSurface,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) colors.clayOrange else colors.ruleBorder
                                            ),
                                            modifier = Modifier.clickable {
                                                if (selected) selectedReminderDays.remove(dayNum)
                                                else selectedReminderDays.add(dayNum)
                                            }
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (selected) Color.White else colors.inkPrimary,
                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }

                                // Melhores horários livres
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    availableReminderTimes.forEach { timeStr ->
                                        val selected = timeStr in selectedReminderTimes
                                        Surface(
                                            color = if (selected) colors.clayOrangeSoft else colors.mutedSurface,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) colors.clayOrange else colors.ruleBorder
                                            ),
                                            modifier = Modifier.clickable {
                                                if (selected) selectedReminderTimes.remove(timeStr)
                                                else {
                                                    selectedReminderTimes.add(timeStr)
                                                    selectedReminderTimes.sort()
                                                }
                                            }
                                        ) {
                                            Text(
                                                text = timeStr,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) colors.clayOrangeText else colors.inkPrimary,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = customTimeInput,
                                        onValueChange = {
                                            customTimeInput = it
                                            customTimeError = false
                                        },
                                        label = { Text("Outro horário livre (ex: 19:30)") },
                                        isError = customTimeError,
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { addCustomReminderTime() }),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = { addCustomReminderTime() },
                                        enabled = customTimeInput.isNotBlank(),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "Adicionar horário", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = colors.ruleBorder.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth(0.8f)
                            )

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Algo extra sobre sua rotina? (opcional)",
                                    style = MaterialTheme.typography.titleSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "Vai direto para o contexto inicial da IA para refinar urgências e tags.",
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkMuted
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = customRoutine,
                                    onValueChange = { customRoutine = it },
                                    placeholder = { Text("Ex.: faço faculdade de manhã, trabalho à tarde e treino às 19h.") },
                                    minLines = 2,
                                    maxLines = 4,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                else -> {
                    // Passo 4/4: Ativar sobreposição (atalho flutuante por cima dos apps)
                    val bubbleActive = canDrawOverlays && isFloatingBubbleEnabled
                    Surface(
                        color = colors.cardSurface.copy(alpha = if (colors.isDark) 0.86f else 0.90f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            1.2.dp,
                            if (bubbleActive) colors.deepCyan else colors.ruleBorder.copy(alpha = 0.85f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.vab_icon_fg_idle),
                                contentDescription = "Atalho flutuante VAB",
                                modifier = Modifier.size(96.dp)
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "Atalho flutuante por cima dos apps",
                                fontFamily = VabFonts.Syne,
                                fontWeight = FontWeight.Bold,
                                fontSize = 24.sp,
                                lineHeight = 30.sp,
                                textAlign = TextAlign.Center,
                                color = colors.inkPrimary
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Surface(
                                color = if (bubbleActive) colors.deepCyanSoft else colors.clayOrangeSoft,
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (bubbleActive) colors.deepCyan.copy(alpha = 0.45f) else colors.clayOrangeBorder
                                )
                            ) {
                                Text(
                                    text = when {
                                        bubbleActive -> "SOBREPOSIÇÃO ATIVADA"
                                        canDrawOverlays -> "PERMISSÃO LIBERADA"
                                        else -> "OPCIONAL • CAPTURA RÁPIDA"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (bubbleActive) colors.deepCyanText else colors.clayOrangeText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "Para que serve: permite exibir uma bolha discreta do VAB por cima de qualquer aplicativo (WhatsApp, navegador, aula ou trabalho) para anotar tarefas em 1 toque sem sair da tela em que você está.",
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp
                                ),
                                textAlign = TextAlign.Center,
                                color = colors.inkPrimary.copy(alpha = 0.88f)
                            )

                            Spacer(modifier = Modifier.height(20.dp))

                            if (canDrawOverlays) {
                                Surface(
                                    color = colors.mutedSurface.copy(alpha = 0.78f),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, colors.ruleBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Manter bolha flutuante ativa",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.inkPrimary
                                            )
                                            Text(
                                                text = "Você pode ligar ou desligar quando quiser nos Ajustes.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.inkMuted
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Switch(
                                            checked = isFloatingBubbleEnabled,
                                            onCheckedChange = { onToggleFloatingBubble(it) }
                                        )
                                    }
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        pendingOverlayEnable = true
                                        runCatching {
                                            context.startActivity(
                                                Intent(
                                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:${context.packageName}")
                                                )
                                            )
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.3.dp, colors.clayOrange),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Text(
                                        text = "Permitir sobreposição agora",
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.clayOrangeText
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Ao ativar nas configurações do Android e voltar, a bolha já liga automaticamente. Você também pode ativar depois nos Ajustes.",
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center,
                                    color = colors.inkMuted
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            fun finishOnboardingNow() {
                val builtSections = OnboardingProfileBuilder.buildSections(selectedTags.toList())
                val reminderDaysSet = selectedReminderDays.toSet()
                val reminderTimesList = selectedReminderTimes.toList().sorted()
                val builtContext = OnboardingProfileBuilder.buildPersonalContext(
                    displayName = displayName,
                    roles = selectedRoles.toList(),
                    reminderDays = reminderDaysSet,
                    reminderTimes = reminderTimesList,
                    customRoutine = customRoutine,
                    selectedPriorities = selectedTags.toList()
                )
                val initialMemories = OnboardingProfileBuilder.buildInitialMemories(
                    displayName = displayName,
                    roles = selectedRoles.toList()
                )
                onComplete(
                    builtSections,
                    builtContext,
                    initialMemories,
                    reminderDaysSet,
                    reminderTimesList
                )
            }

            // Rodapé de navegação
            when (step) {
                0 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                if (!isModelInstalled && !downloadState.isDownloading) {
                                    onStartModelDownload()
                                }
                                step = 1
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.clayOrange,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        ) {
                            Text(
                                text = when {
                                    isModelInstalled -> "Continuar"
                                    downloadState.isDownloading -> "Continuar enquanto baixa (${downloadState.progressPercent}%)"
                                    else -> "Baixar Qwen3 1.7B e continuar"
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!isModelInstalled && !downloadState.isDownloading) {
                            TextButton(
                                onClick = { step = 1 },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Pular download por enquanto", color = colors.inkMuted)
                            }
                        }
                    }
                }

                1 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { step = 0 },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Text("Voltar", color = colors.inkPrimary)
                        }
                        Button(
                            onClick = { step = 2 },
                            enabled = selectedTags.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.clayOrange,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(2f)
                                .height(50.dp)
                        ) {
                            Text(
                                text = if (selectedTags.isEmpty()) "Escolha ao menos 1" else "Próximo (${selectedTags.size})",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                2 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { step = 1 },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Text("Voltar", color = colors.inkPrimary)
                        }
                        Button(
                            onClick = { step = 3 },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.clayOrange,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(2f)
                                .height(50.dp)
                        ) {
                            Text("Próximo", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { step = 2 },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Text("Voltar", color = colors.inkPrimary)
                        }
                        Button(
                            onClick = { finishOnboardingNow() },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.clayOrange,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(2f)
                                .height(50.dp)
                        ) {
                            Text(
                                text = if (canDrawOverlays && isFloatingBubbleEnabled) "Começar no VAB" else "Começar no VAB",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
