@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.iguani.firstopen

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DebridDeviceAuthorization
import com.nuvio.tv.core.debrid.DebridDeviceAuthorizationTokenResult
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.DebridSettingsEvent
import com.nuvio.tv.ui.screens.settings.DebridSettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private suspend fun <T> orNull(block: suspend () -> T?): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** iGuani, new people only: connect their own TorBox by phone, or leave it for later. */
@Composable
internal fun FirstOpenTorbox(
    onDone: () -> Unit,
    debrid: DebridSettingsViewModel = hiltViewModel(),
    @Suppress("UNUSED_PARAMETER") defaults: NewPersonViewModel = hiltViewModel()
) {
    var login by remember { mutableStateOf<DebridDeviceAuthorization?>(null) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    val focus = remember { FocusRequester() }
    BackHandler(onBack = onDone)

    LaunchedEffect(Unit) {
        // A code that expires, or can't be fetched, is replaced by a new one until they connect or press "Not now".
        while (true) {
            val session = orNull { debrid.startDeviceAuthorization(DebridProviders.TORBOX_ID) }
            login = session
            qr = session?.let {
                withContext(Dispatchers.Default) {
                    runCatching { QrCodeGenerator.generate(it.friendlyVerificationUrl, 420, margin = 1) }.getOrNull()
                }
            }
            while (session != null) {
                delay(session.intervalSeconds.coerceAtLeast(2) * 1000L)
                val result = orNull { debrid.redeemDeviceAuthorization(DebridProviders.TORBOX_ID, session.deviceCode) }
                if (result is DebridDeviceAuthorizationTokenResult.Authorized) {
                    debrid.saveProviderCredential(DebridProviders.TORBOX_ID, result.accessToken)
                    // A saved account is only used once the service is switched on.
                    debrid.uiState.first { it.hasResolverProvider }
                    debrid.onEvent(DebridSettingsEvent.ToggleEnabled(true))
                    onDone()
                    return@LaunchedEffect
                }
                if (result != null && result != DebridDeviceAuthorizationTokenResult.Pending) break
            }
            delay(5_000)
        }
    }

    SetupPage {
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SetupTitle(stringResource(R.string.iguani_first_torbox_title), stringResource(R.string.iguani_first_torbox_sub))
                login?.let {
                    Text(
                        stringResource(R.string.iguani_first_torbox_code, it.verificationUrl.substringAfter("://").substringBefore('?')),
                        color = Color(0xFFBDBDBD), fontSize = 17.sp
                    )
                    Text(it.userCode, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                }
                SetupChoice(
                    stringResource(R.string.iguani_first_not_now), stringResource(R.string.iguani_first_not_now_sub),
                    onDone, Modifier.focusRequester(focus)
                )
            }
            qr?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(220.dp)) }
        }
    }
    LaunchedEffect(login?.userCode) { focus.requestFocusAfterFrames(frames = 3) }
}
