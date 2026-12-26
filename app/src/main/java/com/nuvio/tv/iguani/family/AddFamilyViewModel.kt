package com.nuvio.tv.iguani.family

import android.graphics.Bitmap
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.core.sync.FamilySetupService
import com.nuvio.tv.domain.model.ServerConfiguration
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject

@HiltViewModel
class AddFamilyViewModel @Inject constructor(
    private val authManager: AuthManager,
    private val familySetup: FamilySetupService,
    private val server: ServerConfiguration
) : ViewModel() {

    sealed interface State {
        data object Working : State
        data class Scan(val code: String, val address: String, val qr: Bitmap?) : State
        data class AskReplace(val email: String) : State
        data class Done(val email: String) : State
        data object OwnAccount : State
        data object Failed : State
    }

    private val _state = MutableStateFlow<State>(State.Working)
    val state = _state.asStateFlow()
    private var job: Job? = null
    private var account: AuthManager.OtherAccount? = null

    fun start() {
        close()
        job = viewModelScope.launch {
            _state.value = State.Working
            val nonce = ByteArray(24).also { SecureRandom().nextBytes(it) }
                .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
            val login = authManager.startDeviceLoginSession(
                deviceNonce = nonce,
                deviceName = Build.MODEL,
                deviceType = "tv",
                redirectBaseUrl = server.deviceLoginWebBaseUrl.orEmpty(),
                legacyRedirectBaseUrl = server.tvLoginWebBaseUrl.orEmpty()
            ).getOrNull()?.takeIf { it.deviceCode.isNotBlank() && it.verificationUriComplete.isNotBlank() }
            if (login == null) {
                _state.value = State.Failed
                return@launch
            }
            val qr = withContext(Dispatchers.Default) {
                runCatching { QrCodeGenerator.generate(login.verificationUriComplete, 420, margin = 1) }.getOrNull()
            }
            _state.value = State.Scan(login.userCode, login.verificationUri.substringAfter("://"), qr)

            var misses = 0
            while (true) {
                delay(login.pollIntervalSeconds.coerceAtLeast(2) * 1000L)
                val status = authManager.pollTvLoginSession(login.deviceCode, nonce).getOrNull()?.status?.lowercase()
                misses = if (status == null) misses + 1 else 0
                when {
                    status == "approved" -> break
                    misses >= MAX_MISSES || status in ENDED -> {
                        _state.value = State.Failed
                        return@launch
                    }
                }
            }
            _state.value = State.Working
            account = authManager.exchangeForOtherAccount(login.deviceCode, nonce).getOrNull()
            copy(replace = false)
        }
    }

    fun replace() {
        job = viewModelScope.launch { copy(replace = true) }
    }

    private suspend fun copy(replace: Boolean) {
        val other = account
        if (other == null) {
            _state.value = State.Failed
            return
        }
        _state.value = State.Working
        val outcome = familySetup.copyTo(other, replace).getOrNull()
        _state.value = when (outcome) {
            FamilySetupService.Outcome.COPIED -> State.Done(other.email)
            FamilySetupService.Outcome.OWN_ACCOUNT -> State.OwnAccount
            FamilySetupService.Outcome.ALREADY_SET_UP -> State.AskReplace(other.email)
            null -> State.Failed
        }
        // Never end the owner's own session, which the same account would share.
        if (outcome == FamilySetupService.Outcome.COPIED) endOtherSession()
    }

    fun close() {
        job?.cancel()
        if (_state.value is State.AskReplace) viewModelScope.launch { endOtherSession() }
        _state.value = State.Working
    }

    private suspend fun endOtherSession() {
        val other = account ?: return
        account = null
        authManager.signOutOther(other)
    }

    private companion object {
        const val MAX_MISSES = 5
        val ENDED = setOf("expired", "denied", "cancelled", "canceled", "used", "consumed")
    }
}
