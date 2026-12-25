package io.github.nekomizus.mytube

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.nekomizus.mytube.data.Api
import io.github.nekomizus.mytube.data.ApiError
import io.github.nekomizus.mytube.data.Instance
import io.github.nekomizus.mytube.data.Login
import io.github.nekomizus.mytube.data.Server
import io.github.nekomizus.mytube.data.SessionStore
import io.github.nekomizus.mytube.data.Viewer
import io.github.nekomizus.mytube.ui.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface SessionState {
    data object Starting : SessionState
    data class Setup(
        val address: String, val notice: String? = null, val busy: Boolean = false, val recent: List<String>,
    ) : SessionState
    data class SignIn(val server: Server, val notice: String? = null, val busy: Boolean = false) : SessionState
    data class Disconnected(val address: String, val error: String) : SessionState
    class Online(val server: Server, val viewer: Viewer, val api: Api, val notice: String?,
                 scope: kotlinx.coroutines.CoroutineScope) : SessionState {
        internal val downloads = ServerDownloads(server, viewer, api, scope)
        val sleep = io.github.nekomizus.mytube.player.SleepTimer()
    }
}

class SessionModel(private val app: Application) : AndroidViewModel(app) {
    private val store = SessionStore(app)
    private val mutable = MutableStateFlow<SessionState>(SessionState.Starting)
    val state = mutable.asStateFlow()
    private var login: Login? = null

    init { restore() }

    fun restore() {
        mutable.value = SessionState.Starting
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    store.load()
                } catch (_: Exception) {
                    // Device keys can be lost after a restore. Never fall back to a plaintext token.
                    store.clear()
                    null
                }
            }
            login = saved
            if (saved == null) {
                mutable.value = SessionState.Setup(store.recent.firstOrNull().orEmpty(), recent = store.recent)
                return@launch
            }
            try {
                val server = Api(saved.instance).info()
                enter(server, saved, persist = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiError && e.status == 401) {
                    forget()
                    mutable.value = SessionState.Setup(saved.instance.address, app.message(e), recent = store.recent)
                } else {
                    mutable.value = SessionState.Disconnected(saved.instance.address, app.message(e))
                }
            }
        }
    }

    fun connect(instance: Instance) {
        val previous = mutable.value as? SessionState.Setup ?: return
        if (previous.busy) return
        mutable.value = previous.copy(busy = true, notice = null)
        viewModelScope.launch {
            try {
                val server = Api(instance).info()
                store.rememberAddress(instance.address)
                mutable.value = SessionState.SignIn(server)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = previous.copy(notice = app.message(e, probing = true))
            }
        }
    }

    fun forgetAddress(address: String) {
        val previous = mutable.value as? SessionState.Setup ?: return
        if (previous.busy) return
        store.forgetAddress(address)
        mutable.value = previous.copy(address = previous.address.takeUnless { it == address }.orEmpty(), recent = store.recent)
    }

    fun changeAddress() {
        val previous = mutable.value as? SessionState.SignIn ?: return
        if (!previous.busy) mutable.value = SessionState.Setup(previous.server.instance.address, recent = store.recent)
    }

    fun signIn(
        username: String = "", password: String = "", token: String? = null,
        mode: String? = null, confirm: String = "", invite: String = "",
    ) {
        val previous = mutable.value as? SessionState.SignIn ?: return
        if (previous.busy) return
        mutable.value = previous.copy(busy = true, notice = null)
        viewModelScope.launch {
            val server = previous.server
            var issued: Login? = null
            try {
                val result = if (token == null) {
                    Api(server.instance).authenticate(username, password, mode, confirm, invite)
                } else null
                val secret = token ?: result?.token
                if (secret == null) {
                    mutable.value = previous.copy(notice = app.getString(R.string.approval_pending))
                    return@launch
                }
                val candidate = Login(server.instance, secret)
                if (result != null) issued = candidate
                enter(server, candidate, persist = true, restored = result?.restored == true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Avoid creating abandoned device sessions if /me fails after login.
                issued?.let { revoke(it) }
                val error = if (e is ApiError && e.status == 401) {
                    app.getString(if (token == null) R.string.error_credentials else R.string.error_token)
                } else app.message(e)
                mutable.value = previous.copy(notice = error)
            }
        }
    }

    private suspend fun enter(server: Server, candidate: Login, persist: Boolean, restored: Boolean = false) {
        val api = Api(server.instance, candidate.token) {
            viewModelScope.launch {
                // A late response from an old server cannot log out the new account.
                if (login !== candidate || mutable.value !is SessionState.Online) return@launch
                (mutable.value as SessionState.Online).downloads.close()
                mutable.value = SessionState.Starting
                forget()
                mutable.value = SessionState.SignIn(server, app.getString(R.string.error_expired))
            }
        }
        val viewer = api.me()
        val remembered = !persist || withContext(Dispatchers.IO) {
            try {
                store.save(candidate)
                true
            } catch (_: Exception) {
                store.clear()
                false
            }
        }
        login = candidate
        val notice = when {
            !remembered -> app.getString(R.string.error_storage)
            restored -> app.getString(R.string.account_restored)
            else -> null
        }
        mutable.value = SessionState.Online(server, viewer, api, notice, viewModelScope)
    }

    private suspend fun forget() {
        login = null
        withContext(Dispatchers.IO) { store.clear() }
    }

    private suspend fun revoke(saved: Login): Boolean = withTimeoutOrNull(5000) {
        try {
            Api(saved.instance, saved.token).logout()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e is ApiError && e.status == 401
        }
    } ?: false

    fun signOut(changeInstance: Boolean) {
        val previous = mutable.value
        val saved = login ?: return
        if (previous !is SessionState.Online && previous !is SessionState.Disconnected) return
        (previous as? SessionState.Online)?.downloads?.close()
        mutable.value = SessionState.Starting
        viewModelScope.launch {
            forget()
            val revoked = !saved.token.startsWith("ms_") || revoke(saved)
            val notice = if (revoked) null else app.getString(R.string.error_logout)
            mutable.value = if (changeInstance || previous !is SessionState.Online) {
                SessionState.Setup(saved.instance.address, notice, recent = store.recent)
            } else SessionState.SignIn(previous.server, notice)
        }
    }
}
