package com.messaging.presentation.screen.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.messaging.data.datasource.remote.AuthApiService
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class PasswordRecoveryViewModel @Inject constructor(private val api: AuthApiService) : ViewModel() {
    data class State(val busy: Boolean = false, val codeRequested: Boolean = false, val done: Boolean = false, val message: String = "")
    private val state = MutableStateFlow(State())
    val uiState = state.asStateFlow()
    fun clear() { if (!state.value.busy) state.value = State() }
    fun submit(email: String, code: String? = null, password: String? = null) {
        if (state.value.busy) return
        state.value = state.value.copy(busy = true, message = "")
        viewModelScope.launch {
            try {
                val response = if (code == null) api.requestPasswordReset(mapOf("email" to email.trim()))
                    else api.resetPassword(mapOf("email" to email.trim(), "code" to code, "password" to password.orEmpty()))
                val message = if (response.isSuccessful) response.body()?.get("message")
                    else runCatching { org.json.JSONObject(response.errorBody()?.string().orEmpty()).optString("message") }.getOrNull()
                state.value = state.value.copy(busy = false,
                    codeRequested = state.value.codeRequested || response.isSuccessful,
                    done = code != null && response.isSuccessful,
                    message = message?.takeIf { it.isNotBlank() } ?: "Couldn't complete this request. Please try again.")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { state.value = state.value.copy(busy = false, message = "Couldn't reach the server. Please try again.") }
        }
    }
}
