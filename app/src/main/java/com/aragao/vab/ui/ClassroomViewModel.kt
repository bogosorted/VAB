package com.aragao.vab.ui

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aragao.vab.VabApplication
import com.aragao.vab.core.classroom.ClassroomTodo
import com.aragao.vab.core.classroom.ClassroomTodoPrompt
import com.aragao.vab.core.classroom.ClassroomWork
import com.aragao.vab.data.classroom.ClassroomApi
import com.aragao.vab.data.classroom.ClassroomHttpException
import com.aragao.vab.data.classroom.ClassroomStorage
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.UUID

internal data class ClassroomUiState(
    val storage: ClassroomStorage = ClassroomStorage(),
    val ready: Boolean = false,
    val syncing: Boolean = false,
    val resolution: PendingIntent? = null,
    val chooseAccountIntent: Intent? = null,
    val error: String? = null,
    val suggestingFor: String? = null,
    val review: ClassroomTodoReview? = null,
    val suggestionMessage: Pair<String, String>? = null
)

internal data class ClassroomTodoReview(val assignmentKey: String, val suggestions: List<String>)

class ClassroomViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VabApplication
    private val repository = app.classroomRepository
    private val api = ClassroomApi()
    private val authorization by lazy { Identity.getAuthorizationClient(app) }
    private val scopes = listOf(
        Scope("https://www.googleapis.com/auth/classroom.courses.readonly"),
        Scope("https://www.googleapis.com/auth/classroom.coursework.me.readonly"),
        Scope("https://www.googleapis.com/auth/classroom.profile.emails")
    )

    private val mutableUi = MutableStateFlow(ClassroomUiState())
    internal val ui = mutableUi.asStateFlow()
    private var pendingAccountEmail: String? = null

    init {
        viewModelScope.launch {
            val migrationPrefs = app.getSharedPreferences("vab_classroom_board_sync", android.content.Context.MODE_PRIVATE)
            repository.data.catch {
                update { copy(error = "Não foi possível ler os dados locais do Classroom.") }
            }.collect { storage ->
                val feed = storage.feed
                if (feed != null && !migrationPrefs.getBoolean("migrated_v1", false)) {
                    migrationPrefs.edit().putBoolean("migrated_v1", true).apply()
                    app.boardRepository.importClassroomFeed(
                        feed = feed,
                        workMap = storage.accounts[feed.account.id].orEmpty()
                    )
                }
                update {
                    if (this.storage.feed?.account?.id == storage.feed?.account?.id) {
                        copy(storage = storage, ready = true)
                    } else {
                        copy(storage = storage, ready = true, review = null, suggestionMessage = null)
                    }
                }
            }
        }
    }

    fun authorize(chooseAccount: Boolean) {
        val current = ui.value
        if (!current.ready || current.syncing) return
        val savedEmail = current.storage.feed?.account?.email?.takeIf { it.contains("@") }
        if (chooseAccount || savedEmail == null) {
            val pickerIntent = AccountManager.newChooseAccountIntent(
                null,
                null,
                arrayOf("com.google"),
                null,
                null,
                null,
                null
            )
            update { copy(syncing = true, error = null, chooseAccountIntent = pickerIntent) }
            return
        }
        authorizeWithEmail(savedEmail)
    }

    fun consumeAccountPicker() {
        update { copy(chooseAccountIntent = null) }
    }

    fun accountPickedResult(data: Intent?) {
        val email = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.takeIf { it.isNotBlank() }
        if (email == null) {
            update { copy(syncing = false, chooseAccountIntent = null) }
            return
        }
        authorizeWithEmail(email)
    }

    private fun authorizeWithEmail(email: String) {
        pendingAccountEmail = email
        update { copy(syncing = true, error = null, chooseAccountIntent = null) }
        viewModelScope.launch {
            try {
                val request = AuthorizationRequest.builder()
                    .setRequestedScopes(scopes)
                    .setAccount(Account(email, "com.google"))
                    .build()
                handleAuthorization(authorization.authorize(request).await())
            } catch (error: Exception) {
                authorizationFailed(error)
            }
        }
    }

    fun consumeResolution() {
        update { copy(resolution = null) }
    }

    fun authorizationResult(data: Intent?) {
        if (data == null) {
            update { copy(syncing = false, resolution = null) }
            return
        }
        update { copy(syncing = true, resolution = null, error = null) }
        viewModelScope.launch {
            try {
                handleAuthorization(authorization.getAuthorizationResultFromIntent(data))
            } catch (error: Exception) {
                authorizationFailed(error)
            }
        }
    }

    internal fun authorizationFailed(error: Exception) {
        if (error is CancellationException) throw error
        val message = when (error) {
            is ApiException -> when (error.statusCode) {
                CommonStatusCodes.CANCELED -> null
                CommonStatusCodes.DEVELOPER_ERROR -> "O Google recusou o cliente Android (código ${error.statusCode}). Confira o pacote e o SHA-1 deste APK no projeto do VAB."
                CommonStatusCodes.NETWORK_ERROR -> "Sem conexão com o Google. Tente novamente."
                else -> "O Google não autorizou o acesso (código ${error.statusCode}). Confira a conta de teste e as permissões da escola."
            }
            is ClassroomHttpException -> when (error.status) {
                401 -> "A sessão do Google expirou. Selecione Atualizar para reconectar."
                403 -> when (error.reason) {
                    ClassroomHttpException.Reason.ACCOUNT_BLOCKED ->
                        "O Classroom está desativado ou bloqueado para esta conta (HTTP 403). Confira a conta ou fale com o administrador da escola."
                    ClassroomHttpException.Reason.INSUFFICIENT_SCOPE ->
                        "O Google conectou a conta sem as permissões necessárias (HTTP 403). Reconecte e autorize as permissões do Classroom."
                    ClassroomHttpException.Reason.API_DISABLED ->
                        "A API do Classroom está desativada no projeto OAuth usado por este APK (HTTP 403)."
                    null -> "A API do Classroom recusou a leitura (HTTP 403). Confira o acesso da conta ao Classroom e a política da escola."
                }
                429 -> "O Classroom recebeu muitas solicitações. Tente novamente em instantes."
                else -> "Não foi possível atualizar o Classroom. Tente novamente."
            }
            is SerializationException -> "O Classroom retornou dados que o VAB não conseguiu ler."
            is IOException -> "Não foi possível atualizar o Classroom. Confira a conexão e tente novamente."
            else -> "Não foi possível conectar ao Google. Confira o Google Play Services e tente novamente."
        }
        update { copy(syncing = false, resolution = null, error = message) }
    }

    private suspend fun clearCachedTokenSafely(token: String?) {
        if (token.isNullOrBlank()) return
        try {
            withContext(Dispatchers.IO) {
                GoogleAuthUtil.clearToken(app, token)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Ignora falha ao limpar cache local do Play Services.
        }
    }

    private suspend fun handleAuthorization(result: AuthorizationResult) {
        if (result.hasResolution()) {
            val pending = checkNotNull(result.pendingIntent)
            update { copy(resolution = pending) }
            return
        }
        val token = result.accessToken
        if (token.isNullOrBlank()) {
            update { copy(syncing = false, error = "Autorize as permissões solicitadas para ler suas atividades.") }
            return
        }

        try {
            val fallbackEmail = pendingAccountEmail ?: ui.value.storage.feed?.account?.email
            val loadedFeed = api.loadFeed(token, fallbackEmail)
            repository.saveFeed(loadedFeed)
            val accountWork = ui.value.storage.accounts[loadedFeed.account.id].orEmpty()
            app.boardRepository.importClassroomFeed(loadedFeed, accountWork)
            app.getSharedPreferences("vab_classroom_board_sync", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("migrated_v1", true).apply()
            app.notificationCenter.scheduleNextAlarmAsync()
            app.classroomAutoSyncManager.scheduleNextAlarmAsync()
            update { copy(syncing = false) }
        } catch (error: ClassroomHttpException) {
            if (error.status == 401 || error.status == 403) {
                clearCachedTokenSafely(token)
            }
            throw error
        }
    }

    fun disconnect() {
        val current = ui.value
        val account = current.storage.feed?.account ?: return
        if (current.syncing || current.suggestingFor != null) return
        update { copy(syncing = true, error = null) }
        viewModelScope.launch {
            try {
                repository.disconnect(account.id)
                val request = RevokeAccessRequest.builder()
                    .setAccount(Account(account.email, "com.google"))
                    .setScopes(scopes)
                    .build()
                try {
                    authorization.revokeAccess(request).await()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    update { copy(error = "Dados removidos do VAB. Para revogar o acesso, use as configurações da sua Conta Google.") }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                update { copy(error = "Não foi possível remover os dados locais. Tente novamente.") }
            } finally {
                update { copy(syncing = false) }
            }
        }
    }

    fun saveNotes(key: String, notes: String) =
        changeWork(key) { copy(notes = notes.take(ClassroomTodoPrompt.MAX_NOTES_LENGTH).trim()) }

    fun addTodo(key: String, text: String) = addTodos(key, listOf(text))

    fun toggleTodo(key: String, id: String, done: Boolean) =
        changeWork(key) { copy(todos = todos.map { if (it.id == id) it.copy(done = done) else it }) }

    fun removeTodo(key: String, id: String) =
        changeWork(key) { copy(todos = todos.filterNot { it.id == id }) }

    fun setPriority(key: String, priority: String) =
        changeWork(key) { copy(priority = priority) }

    fun toggleAssignmentDone(key: String) =
        changeWork(key) { copy(doneLocally = !doneLocally) }

    private fun addTodos(key: String, texts: List<String>) = changeWork(key) {
        val existing = todos.mapTo(mutableSetOf()) { ClassroomTodoPrompt.key(it.text) }
        val new = texts.map { it.trim().take(ClassroomTodoPrompt.MAX_TODO_LENGTH) }
            .filter { it.isNotBlank() && existing.add(ClassroomTodoPrompt.key(it)) }
            .map { ClassroomTodo(UUID.randomUUID().toString(), it) }
        copy(todos = todos + new)
    }

    private fun changeWork(key: String, transform: ClassroomWork.() -> ClassroomWork) {
        val accountId = ui.value.storage.feed?.account?.id ?: return
        viewModelScope.launch {
            try {
                repository.updateWork(accountId, key, transform)
            } catch (_: IOException) {
                update { copy(error = "Não foi possível salvar as alterações neste dispositivo.") }
            }
        }
    }

    fun suggestTodos(key: String, notes: String) {
        val current = ui.value
        val accountId = current.storage.feed?.account?.id ?: return
        if (notes.isBlank() || current.suggestingFor != null) return
        val savedNotes = notes.take(ClassroomTodoPrompt.MAX_NOTES_LENGTH).trim()
        update { copy(suggestingFor = key, review = null, suggestionMessage = null) }
        viewModelScope.launch {
            try {
                repository.updateWork(accountId, key) { it.copy(notes = savedNotes) }
                val suggestions = app.queueOrchestrator.suggestClassroomTodos(savedNotes)
                if (ui.value.storage.feed?.account?.id != accountId) return@launch

                val existing = ui.value.storage.workFor(key).todos.map { ClassroomTodoPrompt.key(it.text) }.toSet()
                val pending = suggestions.filterNot { ClassroomTodoPrompt.key(it) in existing }
                update {
                    if (pending.isEmpty()) {
                        copy(suggestionMessage = key to "Nenhum novo passo pendente encontrado nas notas.")
                    } else {
                        copy(review = ClassroomTodoReview(key, pending))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message?.takeIf { it.startsWith("Modelo de IA") }
                    ?: "O Buddy não conseguiu gerar sugestões. Tente novamente ou adicione um passo manualmente."
                if (ui.value.storage.feed?.account?.id == accountId) {
                    update { copy(suggestionMessage = key to message) }
                }
            } finally {
                update { copy(suggestingFor = null) }
            }
        }
    }

    fun applySuggestions(key: String, suggestions: List<String>) {
        val review = ui.value.review?.takeIf { it.assignmentKey == key } ?: return
        addTodos(key, suggestions.filter { it in review.suggestions })
        update { copy(review = null) }
    }

    fun dismissSuggestions() {
        update { copy(review = null) }
    }

    private fun update(transform: ClassroomUiState.() -> ClassroomUiState) {
        mutableUi.update(transform)
    }
}
