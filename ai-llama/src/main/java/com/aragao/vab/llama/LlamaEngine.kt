package com.aragao.vab.llama

import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

internal interface PartialStreamCallback {
    fun onPartialBytes(bytes: ByteArray)
}

internal object LlamaJni {
    init {
        System.loadLibrary("vab_llama")
    }

    external fun nativeLoadModel(modelPath: String): Long
    external fun nativeGenerateConstrainedJson(
        modelPtr: Long,
        systemPrompt: String,
        userPrompt: String,
        grammar: String,
        maxTokens: Int,
        temperature: Float,
        nThreads: Int,
        streamCallback: PartialStreamCallback?
    ): String

    external fun nativeRequestCancel()
    external fun nativeFreeModel(modelPtr: Long)
}

class LlamaEngine {
    private val mutex = Mutex()
    private var modelPtr: Long = 0L
    private var loadedPath: String? = null

    val isLoaded: Boolean
        get() = modelPtr != 0L

    fun requestCancel() {
        LlamaJni.nativeRequestCancel()
    }

    suspend fun ensureLoaded(modelFile: File): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (modelPtr != 0L && loadedPath == modelFile.absolutePath) {
                return@withContext true
            }
            if (modelPtr != 0L) {
                LlamaJni.nativeFreeModel(modelPtr)
                modelPtr = 0L
                loadedPath = null
            }
            if (!modelFile.exists() || modelFile.length() == 0L) {
                return@withContext false
            }
            val prevPrio = runCatching { Process.getThreadPriority(Process.myTid()) }
                .getOrDefault(Process.THREAD_PRIORITY_DEFAULT)
            try {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                modelPtr = LlamaJni.nativeLoadModel(modelFile.absolutePath)
            } finally {
                runCatching { Process.setThreadPriority(prevPrio) }
            }
            if (modelPtr != 0L) {
                loadedPath = modelFile.absolutePath
                true
            } else {
                false
            }
        }
    }

    suspend fun generateConstrainedJson(
        systemPrompt: String,
        userPrompt: String,
        gbnfGrammar: String,
        maxTokens: Int = 512,
        temperature: Float = 0.15f,
        onPartialOutput: ((String) -> Unit)? = null
    ): String = mutex.withLock {
        withContext(Dispatchers.Default) {
            if (modelPtr == 0L) return@withContext ""
            // Executa devagar e suave em 2 threads de baixa prioridade para nunca travar a tela nem outros apps
            val cores = Runtime.getRuntime().availableProcessors()
            val threads = if (cores >= 4) 2 else cores.coerceIn(1, 2)
            val cb = onPartialOutput?.let { listener ->
                object : PartialStreamCallback {
                    override fun onPartialBytes(bytes: ByteArray) {
                        val partial = String(bytes, Charsets.UTF_8)
                        listener(partial)
                    }
                }
            }
            val prevPrio = runCatching { Process.getThreadPriority(Process.myTid()) }
                .getOrDefault(Process.THREAD_PRIORITY_DEFAULT)
            try {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                LlamaJni.nativeGenerateConstrainedJson(
                    modelPtr = modelPtr,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    grammar = gbnfGrammar,
                    maxTokens = maxTokens,
                    temperature = temperature,
                    nThreads = threads,
                    streamCallback = cb
                ).trim()
            } finally {
                runCatching { Process.setThreadPriority(prevPrio) }
            }
        }
    }

    suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (modelPtr != 0L) {
                LlamaJni.nativeFreeModel(modelPtr)
                modelPtr = 0L
                loadedPath = null
            }
        }
    }
}
