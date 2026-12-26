package com.nuvio.tv.iguani.firstopen

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.R
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames

/** iGuani: the two questions a new install asks before signing in. The language comes first and changes the rest. */
internal object FirstOpen {
    private const val PREFS = "app_locale"
    private const val LANGUAGE = "locale_tag"

    fun languageChosen(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(LANGUAGE)

    /** Saved like the language in Settings. The caller recreates the Activity. */
    fun chooseLanguage(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(LANGUAGE, tag).commit()
        LocaleCache.localeTag = tag
    }
}

@Composable
internal fun FirstOpenLanguage(onChosen: (String) -> Unit, onBack: () -> Unit) {
    val spanish = remember { SpanishApp.isOn }
    val first = remember { FocusRequester() }
    BackHandler(onBack = onBack)
    SetupPage {
        Image(painterResource(R.drawable.app_logo_mark), contentDescription = null, modifier = Modifier.size(64.dp))
        SetupTitle(stringResource(R.string.iguani_first_welcome))
        // Each language is written in itself.
        SetupChoice(
            "English", "Menus, audio and Home in English", { onChosen("en") },
            if (!spanish) Modifier.focusRequester(first) else Modifier
        )
        SetupChoice(
            "Español", "Menús, audio e Inicio en español", { onChosen("es-419") },
            if (spanish) Modifier.focusRequester(first) else Modifier
        )
    }
    LaunchedEffect(Unit) { first.requestFocusAfterFrames(frames = 3) }
}

@Composable
internal fun FirstOpenAccount(onHaveAccount: () -> Unit, onNew: () -> Unit, onBack: () -> Unit) {
    val first = remember { FocusRequester() }
    BackHandler(onBack = onBack)
    SetupPage {
        SetupTitle(stringResource(R.string.iguani_first_account_title))
        SetupChoice(
            stringResource(R.string.iguani_first_have_account), stringResource(R.string.iguani_first_have_account_sub),
            onHaveAccount, Modifier.focusRequester(first)
        )
        SetupChoice(stringResource(R.string.iguani_first_new), stringResource(R.string.iguani_first_new_sub), onNew)
    }
    LaunchedEffect(Unit) { first.requestFocusAfterFrames(frames = 3) }
}

/** What to do on the sign-in page, by the answer above. */
@Composable
internal fun firstOpenHint(isNew: Boolean): String =
    stringResource(if (isNew) R.string.iguani_first_hint_new else R.string.iguani_first_hint_have)
