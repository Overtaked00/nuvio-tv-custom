package com.nuvio.tv.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.updater.UpdateViewModel

/** Release builds are numbered 2000 + the build number people see on the releases page. */
internal fun iguaniBuildNumber(versionCode: Long): Long = if (versionCode > 2000L) versionCode - 2000L else versionCode

/** iGuani: everything about updating in one place, for when the Home banner was missed or an install stopped halfway. */
@Composable
internal fun UpdateSettingsContent(initialFocusRequester: FocusRequester?) {
    val viewModel: UpdateViewModel = hiltViewModel(LocalContext.current as ComponentActivity)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        val now = viewModel.uiState.value
        if (now.update == null && !now.isChecking) {
            viewModel.checkForUpdates(force = true, showNoUpdateFeedback = false, quiet = true)
        }
    }
    val update = state.update
    // iGuani: start the download on its own as soon as an update is found, so the APK is ready and the user only has
    // to press Instalar once. prefetchUpdate() ignores the call when a download is already running or finished.
    LaunchedEffect(update?.tag, state.downloadedApkPath) {
        if (update != null && state.downloadedApkPath == null) {
            viewModel.prefetchUpdate()
        }
    }
    val check = { viewModel.checkForUpdates(force = true, showNoUpdateFeedback = true, quiet = true) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.iguani_update_title),
            subtitle = stringResource(R.string.iguani_update_subtitle)
        )
        SettingsGroupCard {
            // One row that is always first and never goes away, so focus stays put while its job changes.
            SettingsActionRow(
                title = when {
                    state.isInstalling -> stringResource(R.string.iguani_update_installing)
                    state.isDownloading -> state.downloadProgress
                        ?.let { stringResource(R.string.update_downloading_progress, (it * 100).toInt()) }
                        ?: stringResource(R.string.iguani_update_downloading)
                    state.isChecking -> stringResource(R.string.update_checking)
                    // Downloaded already (the page fetches it automatically): one clear action left — install.
                    update != null && state.downloadedApkPath != null -> stringResource(R.string.update_install)
                    // The automatic download failed: the reason is under this button, which tries again.
                    update != null && state.errorMessage != null -> stringResource(R.string.iguani_update_download_install)
                    // Brief window before the automatic download starts; the row still reads as "Descargando…".
                    update != null -> stringResource(R.string.iguani_update_downloading)
                    else -> stringResource(R.string.about_check_updates)
                },
                subtitle = when {
                    state.errorMessage != null -> state.errorMessage
                    state.isInstalling -> stringResource(R.string.iguani_update_install_subtitle)
                    state.isDownloading || state.isChecking -> null
                    update != null && state.downloadedApkPath != null -> stringResource(R.string.iguani_update_ready_to_install)
                    update != null -> stringResource(R.string.update_available)
                    else -> stringResource(R.string.iguani_update_check_subtitle)
                },
                value = update?.versionCode?.let { stringResource(R.string.iguani_update_build, iguaniBuildNumber(it)) },
                leadingIcon = Icons.Default.SystemUpdate,
                onClick = {
                    when {
                        state.isInstalling || state.isDownloading || state.isChecking -> Unit
                        update != null && state.downloadedApkPath != null -> viewModel.installUpdateOrRequestPermission()
                        update != null -> viewModel.prefetchUpdate()
                        else -> check()
                    }
                },
                jumpAnchor = false,
                modifier = if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
            )
            SettingsActionRow(
                title = stringResource(R.string.iguani_update_your_version),
                subtitle = null,
                value = stringResource(R.string.iguani_update_build, iguaniBuildNumber(BuildConfig.VERSION_CODE.toLong())),
                trailingIcon = null,
                onClick = {}
            )
            SettingsToggleRow(
                title = stringResource(R.string.iguani_update_tell_me),
                subtitle = stringResource(R.string.iguani_update_tell_me_subtitle),
                checked = state.updateBannerEnabled,
                onToggle = { viewModel.setUpdateBannerEnabled(!state.updateBannerEnabled) }
            )
        }
    }
}
