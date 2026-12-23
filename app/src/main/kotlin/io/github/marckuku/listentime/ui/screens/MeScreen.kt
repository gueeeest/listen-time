package io.github.marckuku.listentime.ui.screens

import io.github.marckuku.listentime.settings.ContentModules
import io.github.marckuku.listentime.ui.components.softVerticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.account.AccountViewModel
import io.github.marckuku.listentime.core.account.*
import io.github.marckuku.listentime.core.designsystem.*
import io.github.marckuku.listentime.settings.AppLanguage
import io.github.marckuku.listentime.ui.Destination
import io.github.marckuku.listentime.ui.components.LocalDockHeight
import io.github.marckuku.listentime.ui.components.SettingsChoiceDialog
import io.github.marckuku.listentime.ui.components.SettingsChoiceOption
import io.github.marckuku.listentime.ui.icons.XmIcons

@Composable
fun MeScreen(
    viewModel: AccountViewModel?,
    language: AppLanguage,
    preference: ContentModules,
    onPreference: (ContentModules) -> Unit,
    onLanguage: () -> Unit,
    onAppearance: () -> Unit,
    onDownloads: () -> Unit,
    onAiSettings: () -> Unit = {},
    onListen: () -> Unit,
    onMusic: () -> Unit,
    onBook: () -> Unit = {},
    onBackup: () -> Unit,
    onAbout: () -> Unit,
    musicSummary: String? = null,
    bookSummary: String? = null,
    appearanceSummary: String? = null,
    downloadsSummary: String? = null,
    aiSummary: String? = null,
    versionLabel: String? = null,
    selectedSection: MeSettingSection? = null,
) {
    val state = viewModel?.accounts?.collectAsStateWithLifecycle()?.value ?: AccountsState.Ready(emptyList())
    val primary = (state as? AccountsState.Ready)?.accounts?.firstOrNull { it.primary }
    val listenSummary = when (state) {
        AccountsState.Loading -> stringResource(R.string.settings_me_listen_loading)
        AccountsState.Unavailable -> stringResource(R.string.settings_me_listen_error)
        is AccountsState.Ready -> primary?.let { accountName(it) } ?: stringResource(R.string.settings_me_listen_signed_out)
    }
    TabScaffold(Destination.Me.label) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding),
        ) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = XmLayout.ContentWidth)
                    .fillMaxWidth()
                    .softVerticalScroll()
                    .padding(top = 6.dp, bottom = LocalDockHeight.current + XmLayout.ItemGap),
                verticalArrangement = Arrangement.spacedBy(XmLayout.SectionGap),
            ) {
                SettingsGroups(
                    listenSummary = listenSummary,
                    musicSummary = musicSummary,
                    bookSummary = bookSummary,
                    appearanceSummary = appearanceSummary,
                    downloadsSummary = downloadsSummary,
                    aiSummary = aiSummary,
                    versionEndLabel = versionLabel,
                    language = language,
                    preference = preference,
                    onPreference = onPreference,
                    onLanguage = onLanguage,
                    onDownloads = onDownloads,
                    onAiSettings = onAiSettings,
                    onListen = onListen,
                    onMusic = onMusic,
                    onBook = onBook,
                    onAppearance = onAppearance,
                    onBackup = onBackup,
                    onAbout = onAbout,
                    selectedSection = selectedSection,
                )
            }
        }
    }
}

@Composable
internal fun AccountAvatar(url: String? = null) {
    // The default picture stays underneath, so it shows while the avatar loads and if it cannot be loaded.
    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(XmIcons.Outlined.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        if (url != null) AsyncImage(url, contentDescription = null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun languageLabel(language: AppLanguage): String = stringResource(when (language) {
    AppLanguage.System -> R.string.language_system
    AppLanguage.Chinese -> R.string.language_zh
    AppLanguage.English -> R.string.language_en
})

/** 语言: the three choices in the shared v4.0 single-choice dialog, applied as one is picked. */
@Composable
internal fun LanguageDialog(selected: AppLanguage, onSelect: (AppLanguage) -> Unit, onDismiss: () -> Unit) {
    SettingsChoiceDialog(
        title = stringResource(R.string.setting_language),
        options = AppLanguage.entries.map { option ->
            SettingsChoiceOption(
                value = option,
                label = languageLabel(option),
            )
        },
        selected = selected,
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}

@XmPreviews
@Composable
private fun MeScreenPreview() = XmPreview {
    MeScreen(
        null, language = AppLanguage.System,
        preference = ContentModules(), onPreference = {}, onLanguage = {},
        onAppearance = {}, onDownloads = {}, onListen = {}, onMusic = {}, onBackup = {}, onAbout = {},
    )
}
