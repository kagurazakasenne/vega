package com.vega.media

import android.content.Context
import com.vega.media.core.ApiException
import com.vega.media.core.AppPrefs
import com.vega.media.core.NetworkException
import com.vega.media.core.SecureStore
import com.vega.media.core.TlsPinException
import com.vega.media.core.User
import com.vega.media.core.VegaApi
import com.vega.media.player.AudioController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SessionState {
    data object Loading : SessionState
    /** Not signed in. [api] is set when a trusted server is already configured. */
    data class LoggedOut(val api: VegaApi? = null, val notice: String? = null) : SessionState
    data class LoggedIn(val api: VegaApi, val user: User, val audio: AudioController) : SessionState
}

/**
 * Application-wide singletons and session state. Everything here is created
 * once per process; screens observe the flows and call the methods.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    val prefs = AppPrefs(appContext)
    val secure = SecureStore(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _session = MutableStateFlow<SessionState>(SessionState.Loading)
    val session: StateFlow<SessionState> = _session.asStateFlow()

    /** Incremented whenever playback progress changed (home / browse should refresh). */
    private val _dataVersion = MutableStateFlow(0)
    val dataVersion: StateFlow<Int> = _dataVersion.asStateFlow()

    private val _themeMode = MutableStateFlow(prefs.themeMode)
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val currentAudio: AudioController?
        get() = (_session.value as? SessionState.LoggedIn)?.audio

    private var bootstrapped = false
    private var audioInstance: AudioController? = null

    @Volatile
    private var activeApi: VegaApi? = null

    fun toast(message: String) {
        _messages.tryEmit(message)
    }

    fun bumpData() {
        _dataVersion.update { it + 1 }
    }

    fun setThemeMode(mode: Int) {
        prefs.themeMode = mode
        _themeMode.value = mode
    }

    /** Restores a saved session on cold start. */
    fun bootstrap() {
        if (bootstrapped) return
        bootstrapped = true
        val cfg = prefs.server()
        if (cfg == null) {
            _session.value = SessionState.LoggedOut()
            return
        }
        scope.launch {
            val api = VegaApi(cfg, secure)
            api.onUnauthorized = { scope.launch { sessionExpired(api) } }
            try {
                val st = api.authStatus()
                val user = st.user
                if (st.authenticated && user != null) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) { onLoggedIn(api, user) }
                } else {
                    _session.value = SessionState.LoggedOut(api)
                }
            } catch (e: TlsPinException) {
                _session.value = SessionState.LoggedOut(null, "服务器证书指纹已变更，请重新登录并核对指纹")
            } catch (e: Exception) {
                // Server unreachable right now: keep the saved server so the login screen can retry.
                _session.value = SessionState.LoggedOut(api)
            }
        }
    }

    /** Called after a successful login on a pinned API client. */
    fun onLoggedIn(api: VegaApi, user: User) {
        activeApi = api
        // One ExoPlayer for the whole process: reused across logout/login so the
        // MediaSessionService never holds a released player.
        val audio = audioInstance ?: AudioController(appContext, { activeApi }, prefs).also { audioInstance = it }
        (appContext as? VegaApp)?.installImageLoader(api)
        _session.value = SessionState.LoggedIn(api, user, audio)
        bumpData()
    }

    fun logout() {
        val cur = _session.value
        if (cur is SessionState.LoggedIn) {
            cur.audio.stop()
            scope.launch {
                try {
                    cur.api.logout()
                } catch (_: Exception) {
                    cur.api.cookieJar.clear()
                }
            }
            activeApi = null
            _session.value = SessionState.LoggedOut(cur.api)
        }
    }

    /** Forget the server address and pinned certificate, then return to first-run setup. */
    fun forgetServer() {
        logout()
        prefs.clearServer()
        _session.value = SessionState.LoggedOut(null)
    }

    private fun sessionExpired(api: VegaApi) {
        val cur = _session.value
        if (cur is SessionState.LoggedIn && cur.api === api) {
            cur.audio.pause()
            activeApi = null
            _session.value = SessionState.LoggedOut(api, "登录状态已失效，请重新登录")
        }
    }

    companion object {
        fun describeError(e: Throwable): String = when (e) {
            is ApiException -> e.message ?: "请求失败"
            is NetworkException -> e.message ?: "网络连接失败"
            is TlsPinException -> e.message ?: "服务器证书校验失败"
            else -> e.message ?: "操作失败"
        }
    }
}
