@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.iguani.firstopen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.ui.screens.account.AccountViewModel
import com.nuvio.tv.ui.screens.account.AuthQrSignInScreen
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import kotlinx.coroutines.delay

/**
 * iGuani: scan, or type the short code on any phone, and the TV signs in by itself. A code that runs out or fails is
 * replaced without asking. A custom server that signs in with a password keeps its own page.
 */
@Composable
internal fun FirstOpenSignIn(
    isNew: Boolean,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    viewModel: AccountViewModel = hiltViewModel()
) {
    if (viewModel.usesEmailPasswordLogin) {
        AuthQrSignInScreen(onBackPress = onBack, onContinue = onContinue)
        return
    }
    val state by viewModel.uiState.collectAsState()
    val focus = remember { FocusRequester() }
    BackHandler(onBack = onBack)
    DisposableEffect(Unit) { onDispose(viewModel::clearQrLoginSession) }

    val signedIn = state.authState is AuthState.FullAccount
    LaunchedEffect(signedIn) { if (signedIn) onContinue() }
    val needsCode = !signedIn && state.authState !is AuthState.Loading && !state.isLoading &&
        state.error == null && state.qrLoginCode.isNullOrBlank()
    LaunchedEffect(needsCode) { if (needsCode) viewModel.startQrLogin() }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            delay(RETRY_MS)
            viewModel.startQrLogin()
        }
    }
    LaunchedEffect(state.qrLoginExpiresAtMillis) {
        val expires = state.qrLoginExpiresAtMillis ?: return@LaunchedEffect
        delay((expires - System.currentTimeMillis()).coerceAtLeast(RETRY_MS))
        if (!signedIn) viewModel.startQrLogin()
    }

    SetupPage {
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SetupTitle(
                    stringResource(R.string.iguani_family_scan),
                    stringResource(if (isNew) R.string.iguani_first_hint_new else R.string.iguani_first_hint_have)
                )
                state.qrLoginUserCode?.let { code ->
                    Text(
                        stringResource(
                            R.string.iguani_first_no_camera,
                            state.qrLoginVerificationUri.orEmpty().substringAfter("://").substringBefore('?')
                        ),
                        color = Color(0xFF7ED348), fontSize = 17.sp
                    )
                    Text(code, color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                }
                SetupChoice(
                    stringResource(if (isNew) R.string.iguani_first_no_account else R.string.iguani_first_back), null,
                    onClick = {
                        if (isNew) {
                            viewModel.continueWithoutAccount()
                            onContinue()
                        } else {
                            onBack()
                        }
                    },
                    modifier = Modifier.focusRequester(focus)
                )
            }
            // The same space before the code is there, so nothing moves when it arrives.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(240.dp)) {
                Box(Modifier.size(240.dp).background(Color(0xFF1F1F1F), RoundedCornerShape(12.dp))) {
                    state.qrLoginBitmap?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(240.dp)) }
                }
                Text(
                    stringResource(R.string.auth_qr_terms_prefix) + " " + stringResource(R.string.auth_qr_terms_link) + ": nuvio.tv/terms",
                    color = Color(0xFF8A8A8A), fontSize = 12.sp, lineHeight = 16.sp
                )
            }
        }
    }
    LaunchedEffect(state.qrLoginUserCode) { focus.requestFocusAfterFrames(frames = 3) }
}

private const val RETRY_MS = 5_000L
