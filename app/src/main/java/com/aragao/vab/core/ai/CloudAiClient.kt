package com.aragao.vab.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class CloudAiProvider(
    val id: String,
    val label: String,
    val defaultModel: String,
    val keyHint: String
) {
    GEMINI("gemini", "Gemini", "gemini-2.5-flash", "AIza..."),
    OPENAI("openai", "OpenAI", "gpt-4o-mini", "sk-..."),
    GROQ("groq", "Groq", "llama-3.3-70b-versatile", "gsk_...");

    companion object {
        fun fromId(id: String?): CloudAiProvider {
            return entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: GEMINI
        }

        fun detectFromApiKey(apiKey: String): CloudAiProvider? {
            val k = apiKey.trim()
            return when {
                k.startsWith("AIza") -> GEMINI
                k.startsWith("gsk_") -> GROQ
                k.startsWith("sk-") -> OPENAI
                else -> null
            }
        }
    }
}

object CloudAiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun testConnection(
        provider: CloudAiProvider,
        apiKey: String,
        modelOverride: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Cole uma chave API primeiro."))
        }
        val model = modelOverride.trim().ifBlank { provider.defaultModel }
        val response = callChatJson(
            provider = provider,
            apiKey = cleanKey,
            model = model,
            systemPrompt = "Responda apenas JSON válido: {\"ok\": true}",
            userPrompt = "Ping",
            temperature = 0.0,
            maxTokens = 64
        )
        response.map { "${provider.label} ($model) conectado!" }
    }

    suspend fun decideTasks(
        provider: CloudAiProvider,
        apiKey: String,
        modelOverride: String = "",
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Chave API vazia"))
        }
        val model = modelOverride.trim().ifBlank { provider.defaultModel }
        val strengthenedSystem = buildString {
            append(systemPrompt.trim())
            append("\n\nRETORNE APENAS UM OBJETO JSON VÁLIDO (sem markdown, sem ```json) exatamente com o formato:\n")
            append("""{"validation_status":"VALIDO","invalid_reason":null,"reasoning":"breve explicação","memory_update":null,"operations":[{"op":"create","section":"Geral","priority":"P2","title":"Título curto","deadline":"YYYY-MM-DD ou null","time":"HH:mm ou null","reminder_hours":30,"notes":"breve dica em pt-BR"}]}""")
        }
        callChatJson(
            provider = provider,
            apiKey = cleanKey,
            model = model,
            systemPrompt = strengthenedSystem,
            userPrompt = userPrompt,
            temperature = 0.15,
            maxTokens = 1024
        ).map { extractJsonObject(it) }
    }

    private fun callChatJson(
        provider: CloudAiProvider,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
        maxTokens: Int
    ): Result<String> = runCatching {
        when (provider) {
            CloudAiProvider.GEMINI -> callGemini(apiKey, model, systemPrompt, userPrompt, temperature, maxTokens)
            CloudAiProvider.OPENAI -> callOpenAiCompatible(
                endpoint = "https://api.openai.com/v1/chat/completions",
                apiKey = apiKey,
                model = model,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                temperature = temperature,
                maxTokens = maxTokens
            )
            CloudAiProvider.GROQ -> callOpenAiCompatible(
                endpoint = "https://api.groq.com/openai/v1/chat/completions",
                apiKey = apiKey,
                model = model,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                temperature = temperature,
                maxTokens = maxTokens
            )
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
        maxTokens: Int
    ): String {
        val encodedModel = URLEncoder.encode(model, "UTF-8")
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}")
        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemPrompt) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", temperature)
                put("maxOutputTokens", maxTokens)
                put("responseMimeType", "application/json")
            })
        }
        val body = postJson(url, payload.toString(), headers = emptyMap())
        val root = json.parseToJsonElement(body).jsonObject
        val text = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("")
            .orEmpty()
        require(text.isNotBlank()) { "Resposta vazia da API Gemini." }
        return text
    }

    private fun callOpenAiCompatible(
        endpoint: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
        maxTokens: Int
    ): String {
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", temperature)
            put("max_tokens", maxTokens)
            put("response_format", buildJsonObject { put("type", "json_object") })
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }
        val body = postJson(
            url = URL(endpoint),
            jsonBody = payload.toString(),
            headers = mapOf("Authorization" to "Bearer $apiKey")
        )
        val root = json.parseToJsonElement(body).jsonObject
        val text = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")?.jsonPrimitive?.contentOrNull
            .orEmpty()
        require(text.isNotBlank()) { "Resposta vazia da API." }
        return text
    }

    private fun postJson(url: URL, jsonBody: String, headers: Map<String, String>): String {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            for ((k, v) in headers) {
                setRequestProperty(k, v)
            }
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() } }.orEmpty()
            if (code !in 200..299) {
                val errMsg = extractApiErrorMessage(text) ?: "HTTP $code"
                throw IllegalStateException("Erro da API ($code): $errMsg")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun extractApiErrorMessage(body: String): String? {
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.take(180)
    }

    internal fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }
}
