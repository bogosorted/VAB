package com.aragao.vab.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.SectionRuleConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.vabDataStore by preferencesDataStore(name = "vab_settings")

data class VabSettings(
    val sections: List<SectionRuleConfig> = defaultSections(),
    val personalContext: String = DEFAULT_PERSONAL_CONTEXT,
    val floatingBubbleEnabled: Boolean = false,
    val externalSafTreeUri: String? = null,
    val customSlmModelPath: String? = null,
    val customWhisperModelPath: String? = null,
    val customBuddySeed: Long? = null,
    val useNativeAndroidSpeech: Boolean = true,
    val buddyMemories: List<String> = emptyList(),
    val facePatternName: String = "BLINK_CYCLE",
    val darkBrandIcon: Boolean = false,
    val darkTheme: Boolean = false,
    val silentTaskCreatedNotification: Boolean = false,
    val classroomAutoSyncMinutes: Int = 60,
    val cloudApiProvider: String = "gemini",
    val cloudApiKey: String = "",
    val cloudApiModel: String = "",
    val useCloudAiWhenAvailable: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val preferredReminderDays: Set<Int> = emptySet(),
    val preferredReminderTimes: List<String> = emptyList()
) {
    companion object {
        const val DEFAULT_PERSONAL_CONTEXT =
            "Priorize entregas, provas e compromissos com prazo próximo como P1, tarefas importantes da semana como P2 e lembretes gerais sem urgência como P3."

        val PRESET_PRIORITY_SECTIONS: List<SectionRuleConfig> = listOf(
            SectionRuleConfig(
                name = "Trabalho",
                description = "Demandas profissionais, reuniões, entregas, clientes e projetos do trabalho."
            ),
            SectionRuleConfig(
                name = "Estudo",
                description = "Estudos, cursos, leituras, revisões, prática e preparo para provas."
            ),
            SectionRuleConfig(
                name = "Faculdade",
                description = "Aulas, provas, trabalhos, matérias, entregas acadêmicas e tarefas da faculdade."
            ),
            SectionRuleConfig(
                name = "Exercício",
                description = "Treinos, academia, corrida, esportes, saúde física e rotina de exercícios."
            ),
            SectionRuleConfig(
                name = "Geral",
                description = "Lembretes do dia a dia, compras, casa, compromissos pessoais e tarefas avulsas."
            )
        )

        fun defaultSections(): List<SectionRuleConfig> = PRESET_PRIORITY_SECTIONS
    }
}

class SettingsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val SECTIONS_JSON: Preferences.Key<String> = stringPreferencesKey("sections_json")
        val PERSONAL_CONTEXT: Preferences.Key<String> = stringPreferencesKey("personal_context")
        val BUBBLE_ENABLED: Preferences.Key<Boolean> = booleanPreferencesKey("floating_bubble_enabled")
        val SAF_TREE_URI: Preferences.Key<String> = stringPreferencesKey("external_saf_tree_uri")
        val CUSTOM_SLM_PATH: Preferences.Key<String> = stringPreferencesKey("custom_slm_path")
        val CUSTOM_WHISPER_PATH: Preferences.Key<String> = stringPreferencesKey("custom_whisper_path")
        val CUSTOM_BUDDY_SEED: Preferences.Key<Long> = longPreferencesKey("custom_buddy_seed")
        val USE_NATIVE_SPEECH: Preferences.Key<Boolean> = booleanPreferencesKey("use_native_android_speech")
        val BUDDY_MEMORIES_JSON: Preferences.Key<String> = stringPreferencesKey("buddy_memories_json")
        val FACE_PATTERN: Preferences.Key<String> = stringPreferencesKey("face_pattern_name")
        val DARK_BRAND_ICON: Preferences.Key<Boolean> = booleanPreferencesKey("dark_brand_icon")
        val DARK_THEME: Preferences.Key<Boolean> = booleanPreferencesKey("dark_theme")
        val SILENT_TASK_CREATED_NOTIF: Preferences.Key<Boolean> = booleanPreferencesKey("silent_task_created_notification")
        val CLASSROOM_AUTO_SYNC_MINUTES: Preferences.Key<Int> = intPreferencesKey("classroom_auto_sync_minutes")
        val CLOUD_API_PROVIDER: Preferences.Key<String> = stringPreferencesKey("cloud_api_provider")
        val CLOUD_API_KEY: Preferences.Key<String> = stringPreferencesKey("cloud_api_key")
        val CLOUD_API_MODEL: Preferences.Key<String> = stringPreferencesKey("cloud_api_model")
        val USE_CLOUD_AI: Preferences.Key<Boolean> = booleanPreferencesKey("use_cloud_ai_when_available")
        val ONBOARDING_COMPLETED: Preferences.Key<Boolean> = booleanPreferencesKey("onboarding_completed")
        val PREFERRED_REMINDER_DAYS: Preferences.Key<String> = stringPreferencesKey("preferred_reminder_days")
        val PREFERRED_REMINDER_TIMES: Preferences.Key<String> = stringPreferencesKey("preferred_reminder_times")
    }

    val settingsFlow: Flow<VabSettings> = context.vabDataStore.data.map { prefs ->
        val sections = prefs[Keys.SECTIONS_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<SectionRuleConfig>>(raw) }.getOrNull()
        }?.takeIf { it.isNotEmpty() } ?: VabSettings.defaultSections()

        val memories = (prefs[Keys.BUDDY_MEMORIES_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        } ?: emptyList()).filter { fact ->
            BoardPatchEngine.isDurableProfileMemory(fact) &&
                !fact.equals("Você tem um carro", ignoreCase = true)
        }

        val reminderDays = prefs[Keys.PREFERRED_REMINDER_DAYS]
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } }
            ?.toSet()
            .orEmpty()
        val reminderTimes = prefs[Keys.PREFERRED_REMINDER_TIMES]
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.matches(Regex("""([01]\d|2[0-3]):[0-5]\d""")) }
            ?.distinct()
            ?.sorted()
            .orEmpty()

        VabSettings(
            sections = sections,
            personalContext = prefs[Keys.PERSONAL_CONTEXT] ?: VabSettings.DEFAULT_PERSONAL_CONTEXT,
            floatingBubbleEnabled = prefs[Keys.BUBBLE_ENABLED] ?: false,
            externalSafTreeUri = prefs[Keys.SAF_TREE_URI]?.takeIf { it.isNotBlank() },
            customSlmModelPath = prefs[Keys.CUSTOM_SLM_PATH]?.takeIf { it.isNotBlank() },
            customWhisperModelPath = prefs[Keys.CUSTOM_WHISPER_PATH]?.takeIf { it.isNotBlank() },
            customBuddySeed = prefs[Keys.CUSTOM_BUDDY_SEED],
            useNativeAndroidSpeech = prefs[Keys.USE_NATIVE_SPEECH] ?: true,
            buddyMemories = memories,
            facePatternName = prefs[Keys.FACE_PATTERN] ?: "BLINK_CYCLE",
            darkBrandIcon = prefs[Keys.DARK_BRAND_ICON] ?: false,
            darkTheme = prefs[Keys.DARK_THEME] ?: false,
            silentTaskCreatedNotification = prefs[Keys.SILENT_TASK_CREATED_NOTIF] ?: false,
            classroomAutoSyncMinutes = prefs[Keys.CLASSROOM_AUTO_SYNC_MINUTES] ?: 60,
            cloudApiProvider = prefs[Keys.CLOUD_API_PROVIDER]?.takeIf { it.isNotBlank() } ?: "gemini",
            cloudApiKey = prefs[Keys.CLOUD_API_KEY].orEmpty(),
            cloudApiModel = prefs[Keys.CLOUD_API_MODEL].orEmpty(),
            useCloudAiWhenAvailable = prefs[Keys.USE_CLOUD_AI] ?: true,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            preferredReminderDays = reminderDays,
            preferredReminderTimes = reminderTimes
        )
    }

    suspend fun getSnapshot(): VabSettings = settingsFlow.first()

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun updatePreferredReminderSchedule(days: Set<Int>, times: List<String>) {
        val cleanDays = days.filter { it in 1..7 }.sorted()
        val cleanTimes = times
            .map { it.trim() }
            .filter { it.matches(Regex("""([01]\d|2[0-3]):[0-5]\d""")) }
            .distinct()
            .sorted()
        context.vabDataStore.edit { prefs ->
            prefs[Keys.PREFERRED_REMINDER_DAYS] = cleanDays.joinToString(",")
            prefs[Keys.PREFERRED_REMINDER_TIMES] = cleanTimes.joinToString(",")
        }
    }

    suspend fun updateSections(sections: List<SectionRuleConfig>) {
        val clean = sections
            .map { it.copy(name = it.name.trim(), description = it.description.trim()) }
            .filter { it.name.isNotEmpty() && !it.name.equals("Todos", ignoreCase = true) }
            .distinctBy { it.name.lowercase() }
            .ifEmpty { VabSettings.defaultSections() }

        context.vabDataStore.edit { prefs ->
            prefs[Keys.SECTIONS_JSON] = json.encodeToString(clean)
        }
    }

    suspend fun updatePersonalContext(text: String) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.PERSONAL_CONTEXT] = text
        }
    }

    suspend fun setFloatingBubbleEnabled(enabled: Boolean) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.BUBBLE_ENABLED] = enabled
        }
    }

    suspend fun setExternalSafTreeUri(uriString: String?) {
        context.vabDataStore.edit { prefs ->
            if (uriString.isNullOrBlank()) {
                prefs.remove(Keys.SAF_TREE_URI)
            } else {
                prefs[Keys.SAF_TREE_URI] = uriString
            }
        }
    }

    suspend fun setCustomSlmModelPath(path: String?) {
        context.vabDataStore.edit { prefs ->
            if (path.isNullOrBlank()) {
                prefs.remove(Keys.CUSTOM_SLM_PATH)
            } else {
                prefs[Keys.CUSTOM_SLM_PATH] = path
            }
        }
    }

    suspend fun setCustomWhisperModelPath(path: String?) {
        context.vabDataStore.edit { prefs ->
            if (path.isNullOrBlank()) {
                prefs.remove(Keys.CUSTOM_WHISPER_PATH)
            } else {
                prefs[Keys.CUSTOM_WHISPER_PATH] = path
            }
        }
    }

    suspend fun setCustomBuddySeed(seed: Long?) {
        context.vabDataStore.edit { prefs ->
            if (seed == null) {
                prefs.remove(Keys.CUSTOM_BUDDY_SEED)
            } else {
                prefs[Keys.CUSTOM_BUDDY_SEED] = seed
            }
        }
    }

    suspend fun setUseNativeAndroidSpeech(enabled: Boolean) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.USE_NATIVE_SPEECH] = enabled
        }
    }

    suspend fun updateBuddyMemories(memories: List<String>) {
        val clean = memories.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        context.vabDataStore.edit { prefs ->
            prefs[Keys.BUDDY_MEMORIES_JSON] = json.encodeToString(clean)
        }
    }

    suspend fun setFacePatternName(patternName: String) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.FACE_PATTERN] = patternName
        }
    }

    suspend fun setDarkBrandIcon(dark: Boolean) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.DARK_BRAND_ICON] = dark
        }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.DARK_THEME] = dark
        }
    }

    suspend fun setSilentTaskCreatedNotification(silent: Boolean) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.SILENT_TASK_CREATED_NOTIF] = silent
        }
    }

    suspend fun setClassroomAutoSyncMinutes(minutes: Int) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.CLASSROOM_AUTO_SYNC_MINUTES] = minutes.coerceAtLeast(0)
        }
    }

    suspend fun updateCloudAiConfig(
        provider: String,
        apiKey: String,
        model: String,
        enabled: Boolean
    ) {
        context.vabDataStore.edit { prefs ->
            prefs[Keys.CLOUD_API_PROVIDER] = provider.trim().ifBlank { "gemini" }
            prefs[Keys.CLOUD_API_KEY] = apiKey.trim()
            prefs[Keys.CLOUD_API_MODEL] = model.trim()
            prefs[Keys.USE_CLOUD_AI] = enabled
        }
    }
}
