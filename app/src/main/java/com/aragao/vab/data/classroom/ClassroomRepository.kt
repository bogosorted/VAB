package com.aragao.vab.data.classroom

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import com.aragao.vab.core.classroom.ClassroomFeed
import com.aragao.vab.core.classroom.ClassroomWork
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@Serializable
internal data class ClassroomStorage(
    val feed: ClassroomFeed? = null,
    val accounts: Map<String, Map<String, ClassroomWork>> = emptyMap()
) {
    fun workFor(assignmentKey: String): ClassroomWork =
        accounts[feed?.account?.id]?.get(assignmentKey) ?: ClassroomWork()
}

internal class ClassroomRepository(context: Context) {
    private val store = DataStoreFactory.create(ClassroomSerializer) {
        File(context.noBackupFilesDir, "classroom.json")
    }
    val data = store.data

    suspend fun saveFeed(feed: ClassroomFeed) {
        store.updateData { it.copy(feed = feed) }
    }

    suspend fun updateWork(
        accountId: String,
        assignmentKey: String,
        transform: (ClassroomWork) -> ClassroomWork
    ) {
        store.updateData { state ->
            if (state.feed?.account?.id != accountId) return@updateData state
            val work = state.accounts[accountId].orEmpty()
            val next = transform(work[assignmentKey] ?: ClassroomWork())
            val updated = if (next == ClassroomWork()) work - assignmentKey else work + (assignmentKey to next)
            state.copy(accounts = state.accounts + (accountId to updated))
        }
    }

    suspend fun disconnect(accountId: String) {
        store.updateData { state ->
            if (state.feed?.account?.id != accountId) return@updateData state
            state.copy(feed = null, accounts = state.accounts - accountId)
        }
    }

    private object ClassroomSerializer : Serializer<ClassroomStorage> {
        private val json = Json { ignoreUnknownKeys = true }
        override val defaultValue = ClassroomStorage()

        override suspend fun readFrom(input: InputStream): ClassroomStorage = try {
            json.decodeFromString<ClassroomStorage>(input.reader(Charsets.UTF_8).readText())
        } catch (error: SerializationException) {
            throw CorruptionException("Dados do Classroom inválidos", error)
        }

        override suspend fun writeTo(t: ClassroomStorage, output: OutputStream) {
            output.write(json.encodeToString(t).toByteArray(Charsets.UTF_8))
        }
    }
}
