package com.messaging.presentation.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.messaging.data.model.response.UserResponse
import com.messaging.data.model.response.UserSettingsResponse
import com.messaging.domain.repository.AuthRepository
import com.messaging.domain.repository.UserRepository
import com.messaging.util.TokenManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/**
 * SettingsViewModel - Manages user settings retrieval and persistence
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val userRepository: UserRepository,
    private val authRepository: AuthRepository,
    private val tokenManager: TokenManager
) : ViewModel() {

    private val settingMutex = Mutex()

    private val _profile = MutableStateFlow<UserResponse?>(null)
    val profile: StateFlow<UserResponse?> = _profile

    private val _settings = MutableStateFlow<UserSettingsResponse?>(null)
    val settings: StateFlow<UserSettingsResponse?> = _settings

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _isLoggingOut = MutableStateFlow(false)
    val isLoggingOut: StateFlow<Boolean> = _isLoggingOut.asStateFlow()

    private val _isLoggedOut = MutableStateFlow(false)
    val isLoggedOut: StateFlow<Boolean> = _isLoggedOut.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    private val _successMessage = MutableStateFlow<String?>(null)
    val successMessage: StateFlow<String?> = _successMessage

    init {
        loadAll()
    }

    fun loadAll() {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            userRepository.getCurrentUser()
                .onSuccess { _profile.value = it }
                .onFailure { _errorMessage.value = it.message }
            userRepository.getSettings()
                .onSuccess { settingsResponse ->
                    _settings.value = settingsResponse
                    settingsResponse.theme?.let {
                        tokenManager.saveTheme(it)
                    }
                    mirrorNotificationPreferences(settingsResponse)
                }
                .onFailure { _errorMessage.value = it.message }
            _isLoading.value = false
        }
    }

    /**
     * Copies the notification preferences into local storage so MessagingFirebaseService can honour
     * them. Without this the three switches round-tripped to the server and back into the UI while
     * the code that actually posts notifications never saw them, which is why they appeared to do
     * nothing at all. Read receipts and the typing indicator did work, because those two are
     * enforced on the server (ChatWebSocketHandler / ChatController) rather than on the device.
     */
    private suspend fun mirrorNotificationPreferences(settings: UserSettingsResponse) {
        tokenManager.saveNotificationPreferences(
            notificationsEnabled = settings.notificationsEnabled ?: true,
            soundEnabled = settings.soundEnabled ?: true,
            vibrationEnabled = settings.vibrationEnabled ?: true
        )
    }

    fun updateTheme(theme: String) {
        updateSetting(theme = theme)
    }

    fun updateNotificationsEnabled(enabled: Boolean) {
        updateSetting(notificationsEnabled = enabled)
    }

    fun updateSoundEnabled(enabled: Boolean) {
        updateSetting(soundEnabled = enabled)
    }

    fun updateVibrationEnabled(enabled: Boolean) {
        updateSetting(vibrationEnabled = enabled)
    }

    fun updateShowReadReceipts(enabled: Boolean) {
        updateSetting(showReadReceipts = enabled)
    }

    fun updateShowTypingIndicator(enabled: Boolean) {
        updateSetting(showTypingIndicator = enabled)
    }

    private fun updateSetting(
        theme: String? = null,
        notificationsEnabled: Boolean? = null,
        soundEnabled: Boolean? = null,
        vibrationEnabled: Boolean? = null,
        showReadReceipts: Boolean? = null,
        showTypingIndicator: Boolean? = null
    ) {
        viewModelScope.launch { settingMutex.withLock {
            _errorMessage.value = null
            _successMessage.value = null
            userRepository.updateSettings(
                theme = theme,
                notificationsEnabled = notificationsEnabled,
                soundEnabled = soundEnabled,
                vibrationEnabled = vibrationEnabled,
                showReadReceipts = showReadReceipts,
                showTypingIndicator = showTypingIndicator
            )
                .onSuccess {
                    _settings.value = it
                    it.theme?.let { theme -> tokenManager.saveTheme(theme) }
                    mirrorNotificationPreferences(it)
                    _successMessage.value = "Setting updated"
                }
                .onFailure { _errorMessage.value = it.message ?: "Update failed" }
        } }
    }

    fun logout() {
        viewModelScope.launch {
            _isLoggingOut.value = true
            authRepository.logout()
            _isLoggingOut.value = false
            _isLoggedOut.value = true
        }
    }

    fun clearMessages() {
        _errorMessage.value = null
        _successMessage.value = null
    }
}
