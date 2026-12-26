@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.iguani.family

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.iguani.firstopen.SetupChoice
import com.nuvio.tv.iguani.firstopen.SetupPage
import com.nuvio.tv.iguani.firstopen.SetupTitle
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames

/** iGuani, Settings > Account > Add family: scan while signed in as them, and their account gets this setup. */
@Composable
internal fun AddFamilyDialog(onClose: () -> Unit, viewModel: AddFamilyViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val focus = remember { FocusRequester() }
    DisposableEffect(Unit) {
        viewModel.start()
        onDispose(viewModel::close)
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        SetupPage {
            when (val now = state) {
                AddFamilyViewModel.State.Working -> SetupTitle(stringResource(R.string.iguani_family_working))
                is AddFamilyViewModel.State.Scan -> Row(
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SetupTitle(stringResource(R.string.iguani_family_scan), stringResource(R.string.iguani_family_scan_sub))
                        Text(stringResource(R.string.iguani_family_or_code, now.address), color = Color(0xFFBDBDBD), fontSize = 17.sp)
                        Text(now.code, color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                        SetupChoice(stringResource(R.string.iguani_family_cancel), null, onClose, Modifier.focusRequester(focus))
                    }
                    now.qr?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(220.dp)) }
                }
                is AddFamilyViewModel.State.AskReplace -> {
                    SetupTitle(stringResource(R.string.iguani_family_replace), stringResource(R.string.iguani_family_replace_sub, now.email))
                    SetupChoice(stringResource(R.string.iguani_family_keep), null, onClose, Modifier.focusRequester(focus))
                    SetupChoice(stringResource(R.string.iguani_family_replace_yes), null, viewModel::replace)
                }
                is AddFamilyViewModel.State.Done -> {
                    SetupTitle(stringResource(R.string.iguani_family_done), stringResource(R.string.iguani_family_done_sub, now.email))
                    SetupChoice(stringResource(R.string.iguani_family_close), null, onClose, Modifier.focusRequester(focus))
                }
                AddFamilyViewModel.State.OwnAccount -> Retry(
                    R.string.iguani_family_own, R.string.iguani_family_own_sub, focus, viewModel::start, onClose
                )
                AddFamilyViewModel.State.Failed -> Retry(
                    R.string.iguani_family_failed, R.string.iguani_family_failed_sub, focus, viewModel::start, onClose
                )
            }
        }
        LaunchedEffect(state::class) {
            if (state !is AddFamilyViewModel.State.Working) runCatching { focus.requestFocusAfterFrames(frames = 3) }
        }
    }
}

@Composable
private fun Retry(title: Int, subtitle: Int, focus: FocusRequester, onRetry: () -> Unit, onClose: () -> Unit) {
    SetupTitle(stringResource(title), stringResource(subtitle))
    SetupChoice(stringResource(R.string.iguani_family_retry), null, onRetry, Modifier.focusRequester(focus))
    SetupChoice(stringResource(R.string.iguani_family_close), null, onClose)
}
