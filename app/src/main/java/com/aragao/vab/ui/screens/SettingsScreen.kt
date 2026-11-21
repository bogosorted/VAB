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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.aragao.vab.core.ai.ModelRuntimeStatus
import com.aragao.vab.core.buddy.BuddyDna
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.buddy.MonoShapeMode
import com.aragao.vab.core.markdown.SectionRuleConfig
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
    onResetDefaultWhisper: () -> Unit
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
        // 1) Essenciais: Tema, Bolha Flutuante, Voz e Permissões pendentes
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.clayOrangeBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(54.dp)) {
                            MonoBuddyView(
                                mode = MonoShapeMode.SPIKY14,
                                facePattern = activePattern,
                                drawDarkStageBg = true,
                                cornerRadiusDp = 8f,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Configurações do Buddy",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = modelStatus.slmModelFile?.name ?: "Qwen3 local pronto",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.clayOrangeText
                            )
                        }
                    }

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
                            Text("Liberar sobreposição (Buddy flutuante)")
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    if (!hasMicPermission) {
                        OutlinedButton(
                            onClick = onRequestMicPermission,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.clayOrangeBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Liberar microfone", color = colors.inkPrimary)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Modo Escuro (Obsidian)",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Desmarque para tema claro Papel Névoa",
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
                                text = "Buddy Flutuante",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Bolha por cima dos apps para ditar e organizar",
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
                                text = "Ditado Google (SpeechRecognizer)",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Reconhecimento nativo do sistema",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        }
                        Switch(
                            checked = settings.useNativeAndroidSpeech,
                            onCheckedChange = onToggleNativeSpeech
                        )
                    }
                }
            }
        }

        // 2) Memória Local de Perfil
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.clayOrangeBorder),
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
                                text = "Memórias sobre você",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Fatos duradouros (estudos, hobbies, projetos) usados pela IA.",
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
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.clayOrangeBorder),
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
                                text = "Abas do quadro",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Onde o Buddy classifica suas tarefas.",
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
                        Text(
                            text = "Contexto Pessoal (regras P1 / P2 / P3)",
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
