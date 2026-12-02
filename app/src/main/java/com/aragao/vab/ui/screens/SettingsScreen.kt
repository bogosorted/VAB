package com.aragao.vab.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.aragao.vab.core.ai.CloudAiProvider
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aragao.vab.R
import com.aragao.vab.core.ai.ModelDownloadState
import com.aragao.vab.core.ai.ModelDownloadStatus
import com.aragao.vab.core.ai.ModelRuntimeStatus
import com.aragao.vab.core.buddy.BuddyDna
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.buddy.MonoShapeMode
import com.aragao.vab.core.markdown.SectionRuleConfig
import com.aragao.vab.data.classroom.ClassroomAutoSyncPolicy
import com.aragao.vab.data.settings.VabSettings
import com.aragao.vab.ui.components.MonoBuddyView
import com.aragao.vab.ui.theme.VabTheme

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    buddyDna: BuddyDna,
    settings: VabSettings,
    modelStatus: ModelRuntimeStatus,
    importingModel: Boolean,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onSelectFacePattern: (String) -> Unit,
    onSetDarkTheme: (Boolean) -> Unit,
    onSetDarkBrandIcon: (Boolean) -> Unit,
    onPinBuddyIcon: () -> Unit,
    onToggleFloatingBubble: (Boolean) -> Unit,
    onSetSilentTaskCreatedNotification: (Boolean) -> Unit = {},
    onSetClassroomAutoSyncMinutes: (Int) -> Unit = {},
    onExitAppCompletely: () -> Unit = {},
    onToggleNativeSpeech: (Boolean) -> Unit,
    onRemoveBuddyMemory: (String) -> Unit,
    onClearBuddyMemories: () -> Unit,
    onUpdateSections: (List<SectionRuleConfig>) -> Unit,
    onUpdatePersonalContext: (String) -> Unit,
    onBindExternalFolder: (Uri) -> Unit,
    onUnlinkExternalFolder: () -> Unit,
    onImportCustomGguf: (Uri) -> Unit,
    onResetDefaultGguf: () -> Unit,
    onImportCustomWhisper: (Uri) -> Unit,
    onResetDefaultWhisper: () -> Unit,
    cloudTestMessage: String? = null,
    onUpdateCloudAiConfig: (provider: String, apiKey: String, model: String, enabled: Boolean) -> Unit = { _, _, _, _ -> },
    onTestCloudAiConnection: (provider: String, apiKey: String, model: String) -> Unit = { _, _, _ -> },
    downloadState: ModelDownloadState = ModelDownloadState(),
    onStartModelDownload: () -> Unit = {},
    onCancelModelDownload: () -> Unit = {},
    onReopenOnboarding: () -> Unit = {}
) {
    val colors = VabTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var pendingOverlayAutoActivate by remember { mutableStateOf(false) }

    var showAddSection by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }

    val activePattern = remember(settings.facePatternName) {
        FacePattern.fromName(settings.facePatternName)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowCanOverlay = Settings.canDrawOverlays(context)
                canOverlay = nowCanOverlay
                if (nowCanOverlay && pendingOverlayAutoActivate) {
                    pendingOverlayAutoActivate = false
                    onToggleFloatingBubble(true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var personalCtxDraft by remember(settings.personalContext) { mutableStateOf(settings.personalContext) }
    var newSectionName by remember { mutableStateOf("") }
    var newSectionRule by remember { mutableStateOf("") }
    var cloudProviderDraft by remember(settings.cloudApiProvider) { mutableStateOf(settings.cloudApiProvider) }
    var cloudKeyDraft by remember(settings.cloudApiKey) { mutableStateOf(settings.cloudApiKey) }
    var cloudModelDraft by remember(settings.cloudApiModel) { mutableStateOf(settings.cloudApiModel) }
    var cloudEnabledDraft by remember(settings.useCloudAiWhenAvailable) { mutableStateOf(settings.useCloudAiWhenAvailable) }
    var showCloudKey by remember { mutableStateOf(false) }
    var cloudSavedFeedback by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onBindExternalFolder(uri)
    }

    val ggufPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportCustomGguf(uri)
    }

    val whisperPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportCustomWhisper(uri)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .imePadding(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1) Preferências principais (simples e diretas)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.ruleBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Preferências",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.inkPrimary
                    )

                    if (!canOverlay || !hasMicPermission) {
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    if (!canOverlay) {
                        Button(
                            onClick = {
                                pendingOverlayAutoActivate = true
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Permitir bolha por cima dos apps")
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    if (!hasMicPermission) {
                        OutlinedButton(
                            onClick = onRequestMicPermission,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Permitir microfone", color = colors.inkPrimary)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Modo escuro",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Alterna entre visual escuro e claro",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        Switch(
                            checked = settings.darkTheme,
                            onCheckedChange = { dark ->
                                onSetDarkTheme(dark)
                                onSetDarkBrandIcon(dark)
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Atalho flutuante",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Mostra a bolha do VAB por cima dos outros apps",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        Switch(
                            checked = settings.floatingBubbleEnabled && canOverlay,
                            onCheckedChange = { checked ->
                                if (checked && !Settings.canDrawOverlays(context)) {
                                    pendingOverlayAutoActivate = true
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                } else {
                                    onToggleFloatingBubble(checked)
                                }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Aviso silencioso ao criar tarefa",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Notifica sem som quando terminar (desligue para som normal)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        Switch(
                            checked = settings.silentTaskCreatedNotification,
                            onCheckedChange = onSetSilentTaskCreatedNotification
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Atualizar Classroom automaticamente",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = "Busca novas atividades em segundo plano",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ClassroomAutoSyncPolicy.OPTIONS_MINUTES.forEach { minutes ->
                                val selected = settings.classroomAutoSyncMinutes == minutes
                                androidx.compose.material3.Surface(
                                    color = if (selected) colors.clayOrangeSoft else colors.mutedSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) colors.clayOrange else colors.ruleBorder
                                    ),
                                    modifier = Modifier.clickable { onSetClassroomAutoSyncMinutes(minutes) }
                                ) {
                                    Text(
                                        text = ClassroomAutoSyncPolicy.formatIntervalLabel(minutes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) colors.clayOrangeText else colors.inkPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedButton(
                        onClick = onExitAppCompletely,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.alertCrimson),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Sair do VAB (fechar bolha e encerrar)",
                            color = colors.alertCrimson
                        )
                    }
                }
            }
        }

        // 1.4) IA 100% Offline (Qwen3 1.7B Q4 com thinking + refazer introdução)
        item {
            val installedModelName = modelStatus.slmModelFile?.name
            val hasRecommendedQwen3 = installedModelName?.contains("qwen3", ignoreCase = true) == true ||
                installedModelName?.equals("qwen-default.gguf", ignoreCase = true) == true
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (hasRecommendedQwen3) colors.deepCyan else colors.clayOrangeBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "IA Offline (Qwen3 1.7B • Q4)",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = when {
                            downloadState.isDownloading ->
                                "Baixando em segundo plano: ${downloadState.progressPercent}% (${downloadState.formattedProgress()})"
                            installedModelName != null ->
                                "Modelo pronto: $installedModelName • raciocínio completo em 2 threads de fundo e libera a RAM ao terminar."
                            else ->
                                "Baixe o modelo Qwen3 1.7B (~1,03 GB) em segundo plano para organizar 100% offline sem travar o aparelho."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted
                    )

                    if (downloadState.isDownloading) {
                        LinearProgressIndicator(
                            progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = colors.clayOrange,
                            trackColor = colors.ruleBorder.copy(alpha = 0.45f)
                        )
                    } else if (downloadState.status == ModelDownloadStatus.ERROR && !downloadState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = downloadState.errorMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.alertCrimson
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (downloadState.isDownloading) {
                            OutlinedButton(
                                onClick = onCancelModelDownload,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.alertCrimson)
                            ) {
                                Text("Pausar download", color = colors.alertCrimson)
                            }
                        } else if (!hasRecommendedQwen3) {
                            Button(
                                onClick = onStartModelDownload,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    if (downloadState.status == ModelDownloadStatus.CANCELLED || downloadState.status == ModelDownloadStatus.ERROR)
                                        "Continuar download Qwen3"
                                    else
                                        "Baixar Qwen3 1.7B"
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onReopenOnboarding,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder)
                        ) {
                            Text("Refazer introdução", color = colors.inkPrimary)
                        }
                    }
                }
            }
        }

        // 1.5) IA mais forte (Chave API na nuvem opcional)
        item {
            val activeProvider = remember(cloudProviderDraft) { CloudAiProvider.fromId(cloudProviderDraft) }
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (settings.cloudApiKey.isNotBlank()) colors.deepCyan else colors.ruleBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "IA mais forte (Chave API)",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Opcional: usa Gemini, OpenAI ou Groq para organizar tarefas na nuvem.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        Switch(
                            checked = cloudEnabledDraft,
                            onCheckedChange = { enabled ->
                                cloudEnabledDraft = enabled
                                onUpdateCloudAiConfig(cloudProviderDraft, cloudKeyDraft, cloudModelDraft, enabled)
                            }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CloudAiProvider.entries.forEach { provider ->
                            val selected = cloudProviderDraft.equals(provider.id, ignoreCase = true)
                            androidx.compose.material3.Surface(
                                color = if (selected) colors.deepCyan else colors.mutedSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (selected) colors.deepCyan else colors.ruleBorder),
                                modifier = Modifier.clickable {
                                    cloudProviderDraft = provider.id
                                    cloudSavedFeedback = false
                                }
                            ) {
                                Text(
                                    text = provider.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) androidx.compose.ui.graphics.Color.White else colors.inkPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = cloudKeyDraft,
                        onValueChange = { typed ->
                            cloudKeyDraft = typed
                            cloudSavedFeedback = false
                            CloudAiProvider.detectFromApiKey(typed)?.let { detected ->
                                cloudProviderDraft = detected.id
                            }
                        },
                        label = { Text("Chave API (${activeProvider.label})") },
                        placeholder = { Text(activeProvider.keyHint) },
                        singleLine = true,
                        visualTransformation = if (showCloudKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showCloudKey = !showCloudKey }) {
                                Icon(
                                    imageVector = if (showCloudKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showCloudKey) "Ocultar chave" else "Mostrar chave"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp)
                    )

                    OutlinedTextField(
                        value = cloudModelDraft,
                        onValueChange = {
                            cloudModelDraft = it
                            cloudSavedFeedback = false
                        },
                        label = { Text("Modelo (opcional)") },
                        placeholder = { Text("Padrão: ${activeProvider.defaultModel}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp)
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onUpdateCloudAiConfig(cloudProviderDraft, cloudKeyDraft, cloudModelDraft, cloudEnabledDraft)
                                cloudSavedFeedback = true
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Salvar chave")
                        }
                        OutlinedButton(
                            onClick = {
                                onUpdateCloudAiConfig(cloudProviderDraft, cloudKeyDraft, cloudModelDraft, cloudEnabledDraft)
                                onTestCloudAiConnection(cloudProviderDraft, cloudKeyDraft, cloudModelDraft)
                            },
                            enabled = cloudKeyDraft.isNotBlank(),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Testar")
                        }
                    }

                    if (!cloudTestMessage.isNullOrBlank()) {
                        Text(
                            text = cloudTestMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (cloudTestMessage.contains("conectado", ignoreCase = true)) {
                                colors.deepCyanText
                            } else {
                                colors.clayOrangeText
                            }
                        )
                    } else if (cloudSavedFeedback) {
                        Text(
                            text = "Chave API salva!",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.deepCyanText
                        )
                    }
                }
            }
        }

        // 2) Memória Local de Perfil
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.ruleBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "O que o VAB sabe sobre você",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Fatos salvos para organizar melhor suas tarefas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        if (settings.buddyMemories.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onClearBuddyMemories,
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Limpar", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    if (settings.buddyMemories.isEmpty()) {
                        Text(
                            text = "(Nenhuma memória salva ainda)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted
                        )
                    } else {
                        settings.buddyMemories.forEach { fact ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "- $fact",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onRemoveBuddyMemory(fact) },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Apagar memória",
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3) Abas de Organização
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.ruleBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Abas",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Listas onde suas tarefas ficam separadas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        OutlinedButton(
                            onClick = { showAddSection = !showAddSection },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.ruleBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (showAddSection) "Fechar" else "Nova aba", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary)
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    settings.sections.forEachIndexed { idx, sec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = sec.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.deepCyanText
                                )
                                Text(
                                    text = sec.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkMuted
                                )
                            }
                            if (settings.sections.size > 1) {
                                IconButton(
                                    onClick = {
                                        onUpdateSections(settings.sections.filterIndexed { i, _ -> i != idx })
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remover aba", tint = colors.inkMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    if (showAddSection) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = newSectionName,
                            onValueChange = { newSectionName = it },
                            label = { Text("Nome da aba (ex: Trabalho)") },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = newSectionRule,
                            onValueChange = { newSectionRule = it },
                            label = { Text("O que entra nessa aba?") },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (newSectionName.isNotBlank()) {
                                    val updated = settings.sections + SectionRuleConfig(
                                        name = newSectionName.trim(),
                                        description = newSectionRule.trim().ifEmpty { "Assuntos de ${newSectionName.trim()}" }
                                    )
                                    onUpdateSections(updated)
                                    newSectionName = ""
                                    newSectionRule = ""
                                    showAddSection = false
                                }
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Salvar aba")
                        }
                    }
                }
            }
        }

        // 4) Avançado (Recolhido por padrão para evitar sobrecarga visual)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.ruleBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvanced = !showAdvanced },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Opções avançadas",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Contexto pessoal, cofre Obsidian e modelo .gguf",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        Icon(
                            imageVector = if (showAdvanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = colors.clayOrangeText
                        )
                    }

                    if (showAdvanced) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Reconhecimento de voz do celular",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "Usa o ditado nativo do Android (mais rápido)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkMuted
                                )
                            }
                            Switch(
                                checked = settings.useNativeAndroidSpeech,
                                onCheckedChange = onToggleNativeSpeech
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Regras de prioridade da IA (P1 / P2 / P3)",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = personalCtxDraft,
                            onValueChange = { personalCtxDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            shape = RoundedCornerShape(8.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { onUpdatePersonalContext(personalCtxDraft) },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Salvar Contexto")
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_obsidian_sync),
                                contentDescription = null,
                                colorFilter = colors.iconTint?.let { ColorFilter.tint(it) },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Pasta Obsidian (.md)",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkPrimary
                            )
                        }
                        Text(
                            text = settings.externalSafTreeUri ?: "Nenhuma pasta externa vinculada.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { folderPicker.launch(null) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.ruleBorder)
                            ) {
                                Text("Escolher Pasta", color = colors.inkPrimary)
                            }
                            if (settings.externalSafTreeUri != null) {
                                OutlinedButton(
                                    onClick = onUnlinkExternalFolder,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, colors.ruleBorder)
                                ) {
                                    Text("Desvincular", color = colors.inkPrimary)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Modelo Local: ${modelStatus.slmModelFile?.name ?: "Nenhum (.gguf)"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                enabled = !importingModel,
                                onClick = { ggufPicker.launch(arrayOf("*/*")) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.ruleBorder)
                            ) {
                                Text(if (importingModel) "Importando..." else "Importar .gguf", color = colors.inkPrimary)
                            }
                            if (settings.customSlmModelPath != null) {
                                OutlinedButton(
                                    onClick = onResetDefaultGguf,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, colors.ruleBorder)
                                ) {
                                    Text("Qwen3 Padrão", color = colors.inkPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
