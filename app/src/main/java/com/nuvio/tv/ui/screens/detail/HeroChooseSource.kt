package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.nuvioControlSurface

/**
 * iGuani: "Choose source" next to Play. Play starts the best source by itself; this opens the full
 * list of sources for the same movie or episode instead.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ChooseSourceButton(
    onClick: () -> Unit,
    onFocused: () -> Unit = {},
    modifier: Modifier = Modifier,
    text: String = stringResource(R.string.iguani_choose_source),
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Filled.List
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val shape = RoundedCornerShape(if (isV2) 8.dp else NuvioTheme.spacing.xxl)
    Button(
        onClick = onClick,
        modifier = modifier
            .nuvioControlSurface(shape)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .focusProperties { up = FocusRequester.Cancel },
        scale = if (isV2) ButtonDefaults.scale(focusedScale = 1f) else ButtonDefaults.scale(),
        colors = ButtonDefaults.colors(
            containerColor = if (isV2) Color.Transparent else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = if (isV2) {
                NuvioTheme.colors.Secondary.copy(alpha = .24f)
            } else {
                NuvioTheme.colors.Secondary
            },
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = if (isV2) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.OnSecondary
        ),
        shape = ButtonDefaults.shape(shape = shape),
        border = if (isV2) ButtonDefaults.border() else ButtonDefaults.border(
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = shape
            )
        ),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
