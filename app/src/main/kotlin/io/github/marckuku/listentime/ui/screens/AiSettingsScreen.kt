package io.github.marckuku.listentime.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.ai.AiConfig
import io.github.marckuku.listentime.core.ai.AiProviderType
import io.github.marckuku.listentime.core.ai.AiSettingsStore
import io.github.marckuku.listentime.core.ai.LlmClient
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.ui.components.BrowsePage
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.SettingsChoiceDialog
import io.github.marckuku.listentime.ui.components.SettingsChoiceOption
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsRadioDot
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SplicedSettingsGroup
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.XmTextField
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.softPanelEdges
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

@StringRes
internal fun AiProviderType.labelRes(): Int = when (this) {
    AiProviderType.OpenAI -> R.string.ai_provider_openai
    AiProviderType.Anthropic -> R.string.ai_provider_anthropic
}

@Composable
internal fun aiSummaryText(config: AiConfig): String = when {
    !config.hasValidConnection -> stringResource(R.string.ai_summary_unconfigured)
    !config.enabled -> stringResource(R.string.ai_summary_disabled)
    else -> "${stringResource(config.provider.labelRes())} · ${config.effectiveModel}"
}

/**
 * 智能服务 settings page following Listen Time v4.0 Spliced M3E layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiSettingsPage(
    store: AiSettingsStore,
    client: LlmClient,
    voicePoolSummary: String,
    onOpenVoicePool: () -> Unit,
    onEnabledChanged: (Boolean) -> Unit = {},
    onBack: () -> Unit,
) {
    val config by store.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current

    var showProviderDialog by rememberSaveable { mutableStateOf(false) }
    var showUrlDialog by rememberSaveable { mutableStateOf(false) }
    var showKeyDialog by rememberSaveable { mutableStateOf(false) }
    var showModelSheet by rememberSaveable { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testError by remember { mutableStateOf<String?>(null) }

    val connSupporting = when {
        !config.hasValidConnection -> stringResource(R.string.ai_status_incomplete)
        testing -> stringResource(R.string.ai_status_testing)
        testError != null -> {
            val detail = testError.orEmpty().trim()
            if (detail.isNotEmpty()) stringResource(R.string.ai_test_failed_detail, detail)
            else stringResource(R.string.ai_status_failed)
        }
        !config.enabled -> stringResource(R.string.ai_status_disabled)
        config.lastTestLatencyMs != null -> stringResource(R.string.ai_status_connected, config.lastTestLatencyMs ?: 0L)
        else -> stringResource(R.string.ai_status_untested)
    }

    fun runConnectionTest() {
        if (testing || !config.hasValidConnection) return
        val snapshot = config
        testing = true
        testError = null
        scope.launch {
            val result = client.testConnection(snapshot)
            val current = store.config.value
            val sameTarget = current.provider == snapshot.provider &&
                current.effectiveBaseUrl == snapshot.effectiveBaseUrl &&
                current.apiKey.trim() == snapshot.apiKey.trim() &&
                current.effectiveModel == snapshot.effectiveModel
            testing = false
            if (!sameTarget) return@launch
            result.onSuccess { latency ->
                testError = null
                store.update { it.copy(lastTestLatencyMs = latency) }
                snackbar?.showSnackbar(resources.getString(R.string.ai_status_connected, latency))
            }.onFailure { err ->
                val detail = err.message?.trim()?.take(80).orEmpty()
                testError = detail
                store.update { it.copy(lastTestLatencyMs = null) }
                snackbar?.showSnackbar(
                    if (detail.isNotBlank()) {
                        resources.getString(R.string.ai_test_failed_detail, detail)
                    } else {
                        resources.getString(R.string.ai_status_failed)
                    },
                )
            }
        }
    }

    BrowsePage(stringResource(R.string.settings_ai_service), onBack) {
        SettingsPage {
            SplicedSettingsGroup(R.string.ai_section_connection) {
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_master_enable_title),
                        icon = XmIcons.Outlined.AutoAwesome,
                        tone = SettingsTone.Listen,
                        supporting = stringResource(R.string.ai_master_enable_hint),
                        checked = config.enabled,
                        onClick = {
                            val next = !config.enabled
                            store.update { it.copy(enabled = next) }
                            onEnabledChanged(next)
                        },
                        trailing = { XmSwitch(checked = config.enabled, onCheckedChange = null) },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_provider_title),
                        icon = XmIcons.Outlined.CloudUpload,
                        tone = SettingsTone.Neutral,
                        supporting = stringResource(config.provider.labelRes()),
                        showDropdownCaret = true,
                        onClick = { showProviderDialog = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_base_url_title),
                        icon = XmIcons.Outlined.Link,
                        tone = SettingsTone.Neutral,
                        supporting = config.effectiveBaseUrl.ifBlank { stringResource(R.string.ai_field_unset) },
                        showChevron = true,
                        onClick = { showUrlDialog = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_api_key_title),
                        icon = XmIcons.Outlined.Key,
                        tone = SettingsTone.Amber,
                        supporting = config.maskedKey().ifBlank {
                            stringResource(
                                if (config.requiresApiKey) R.string.ai_field_unset else R.string.ai_api_key_optional,
                            )
                        },
                        showChevron = true,
                        onClick = { showKeyDialog = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_model_title),
                        icon = XmIcons.Outlined.Tune,
                        tone = SettingsTone.Neutral,
                        supporting = config.effectiveModel.ifBlank { stringResource(R.string.ai_field_unset) },
                        showChevron = true,
                        onClick = { showModelSheet = true },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_thinking_title),
                        icon = XmIcons.Outlined.AutoAwesome,
                        tone = SettingsTone.Book,
                        supporting = stringResource(R.string.ai_thinking_hint),
                        checked = config.thinkingEnabled,
                        onClick = { store.update { it.copy(thinkingEnabled = !it.thinkingEnabled) } },
                        trailing = { XmSwitch(checked = config.thinkingEnabled, onCheckedChange = null) },
                    )
                }
                item { shape ->
                    val statusTone = when {
                        testError != null -> SettingsTone.Danger
                        config.hasValidConnection && config.lastTestLatencyMs != null -> SettingsTone.Listen
                        else -> SettingsTone.Neutral
                    }
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_status_title),
                        icon = if (testError != null) XmIcons.Outlined.ErrorOutline else XmIcons.Outlined.CloudUpload,
                        tone = statusTone,
                        supporting = connSupporting,
                        onClick = if (config.hasValidConnection && !testing) ({ runConnectionTest() }) else null,
                        trailing = {
                            if (testing) {
                                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            } else {
                                SettingsPillButton(
                                    label = stringResource(R.string.ai_action_test),
                                    enabled = config.hasValidConnection,
                                    onClick = ::runConnectionTest,
                                )
                            }
                        },
                    )
                }
            }

            SplicedSettingsGroup(R.string.ai_section_features) {
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_voice_pool_title),
                        icon = XmIcons.Outlined.RecordVoiceOver,
                        tone = SettingsTone.Book,
                        supporting = voicePoolSummary,
                        showChevron = true,
                        onClick = onOpenVoicePool,
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_asr_auto_title),
                        icon = XmIcons.Outlined.Lyrics,
                        tone = SettingsTone.Listen,
                        supporting = stringResource(R.string.ai_asr_auto_hint),
                        checked = config.asrRefineAutoEnabled,
                        onClick = { store.update { it.copy(asrRefineAutoEnabled = !it.asrRefineAutoEnabled) } },
                        trailing = { XmSwitch(checked = config.asrRefineAutoEnabled, onCheckedChange = null) },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_purify_feature_title),
                        icon = XmIcons.Outlined.AutoAwesome,
                        tone = SettingsTone.Amber,
                        supporting = stringResource(R.string.ai_purify_feature_hint),
                        checked = config.smartPurifyEnabled,
                        onClick = { store.update { it.copy(smartPurifyEnabled = !it.smartPurifyEnabled) } },
                        trailing = { XmSwitch(checked = config.smartPurifyEnabled, onCheckedChange = null) },
                    )
                }
            }
        }
    }

    if (showProviderDialog) {
        SettingsChoiceDialog(
            title = stringResource(R.string.ai_provider_title),
            options = AiProviderType.entries.map { type ->
                SettingsChoiceOption(
                    value = type,
                    label = stringResource(type.labelRes()),
                )
            },
            selected = config.provider,
            onSelect = { type ->
                testError = null
                store.update { it.withProvider(type) }
                showProviderDialog = false
            },
            onDismiss = { showProviderDialog = false },
        )
    }

    if (showUrlDialog) {
        AiTextInputDialog(
            title = stringResource(R.string.ai_base_url_title),
            label = stringResource(R.string.ai_base_url_label),
            placeholder = config.provider.exampleBaseUrl,
            initial = config.baseUrl,
            secret = false,
            onDismiss = { showUrlDialog = false },
            onSave = { value ->
                val trimmed = value.trim()
                testError = null
                store.update { cur ->
                    val changed = trimmed != cur.baseUrl.trim()
                    cur.copy(
                        baseUrl = trimmed,
                        cachedModels = if (changed) emptyList() else cur.cachedModels,
                        lastTestLatencyMs = if (changed) null else cur.lastTestLatencyMs,
                    )
                }
                showUrlDialog = false
            },
        )
    }

    if (showKeyDialog) {
        AiTextInputDialog(
            title = stringResource(R.string.ai_api_key_title),
            label = stringResource(config.provider.labelRes()),
            placeholder = stringResource(R.string.ai_api_key_placeholder),
            initial = config.apiKey,
            secret = true,
            onDismiss = { showKeyDialog = false },
            onSave = { value ->
                val trimmed = value.trim()
                testError = null
                store.update { cur ->
                    val changed = trimmed != cur.apiKey.trim()
                    cur.copy(
                        apiKey = trimmed,
                        lastTestLatencyMs = if (changed) null else cur.lastTestLatencyMs,
                    )
                }
                showKeyDialog = false
            },
        )
    }

    if (showModelSheet) {
        AiModelPickerSheet(
            config = config,
            client = client,
            onSaveModels = { models ->
                store.update { it.copy(cachedModels = models) }
            },
            onDismiss = { showModelSheet = false },
            onSelect = { model ->
                val trimmed = model.trim()
                testError = null
                store.update { cur ->
                    val changed = trimmed != cur.model.trim()
                    cur.copy(
                        model = trimmed,
                        lastTestLatencyMs = if (changed) null else cur.lastTestLatencyMs,
                    )
                }
                showModelSheet = false
            },
        )
    }
}

@Composable
private fun AiTextInputDialog(
    title: String,
    label: String,
    placeholder: String,
    initial: String,
    secret: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial) }
    var visible by remember { mutableStateOf(!secret) }

    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            XmTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = label,
                placeholder = placeholder,
                maxLines = 1,
                autoCorrect = false,
                imeAction = ImeAction.Done,
                onImeAction = { onSave(text) },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = if (secret) ({
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            imageVector = if (visible) XmIcons.Outlined.VisibilityOff else XmIcons.Outlined.Visibility,
                            contentDescription = null,
                        )
                    }
                }) else null,
            )
        },
        dismissButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                neutral = true,
                onClick = onDismiss,
            )
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(R.string.purify_save),
                primary = true,
                onClick = { onSave(text) },
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiModelPickerSheet(
    config: AiConfig,
    client: LlmClient,
    onSaveModels: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val colors = MaterialTheme.colorScheme

    var input by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val cachedModels = config.cachedModels

    val visibleModels = remember(cachedModels, input) {
        val q = input.trim()
        if (q.isEmpty()) cachedModels
        else cachedModels.filter { it.contains(q, ignoreCase = true) }
    }

    fun refreshModels() {
        if (loading || config.effectiveBaseUrl.isBlank()) return
        loading = true
        scope.launch {
            val res = client.listModels(config)
            loading = false
            res.onSuccess { list ->
                onSaveModels(list)
                if (list.isEmpty()) {
                    snackbar?.showSnackbar(resources.getString(R.string.ai_models_empty))
                } else {
                    snackbar?.showSnackbar(resources.getString(R.string.ai_models_fetched_count, list.size))
                }
            }.onFailure { err ->
                val detail = err.message?.trim()?.take(80).orEmpty()
                snackbar?.showSnackbar(
                    if (detail.isNotBlank()) {
                        resources.getString(R.string.ai_models_fetch_failed_detail, detail)
                    } else {
                        resources.getString(R.string.ai_models_fetch_failed)
                    },
                )
            }
        }
    }

    FloatingSheet(
        onDismiss = onDismiss,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        FloatingSheetHeader(
            title = stringResource(R.string.ai_model_picker_title),
            onDismiss = dismiss,
            action = {
                if (loading) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                } else {
                    IconButton(
                        enabled = config.effectiveBaseUrl.isNotBlank(),
                        onClick = ::refreshModels,
                    ) {
                        Icon(XmIcons.Outlined.Refresh, contentDescription = stringResource(R.string.ai_action_fetch_models))
                    }
                }
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            XmTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.ai_model_input_placeholder),
                placeholder = config.effectiveModel.ifBlank { config.provider.exampleModel },
                maxLines = 1,
                autoCorrect = false,
                imeAction = ImeAction.Done,
                onImeAction = { if (input.isNotBlank()) onSelect(input) },
            )
            SettingsPillButton(
                label = stringResource(R.string.action_confirm),
                primary = true,
                enabled = input.isNotBlank(),
                onClick = { onSelect(input) },
            )
        }

        if (cachedModels.isEmpty() && config.effectiveBaseUrl.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                SettingsPillButton(
                    label = stringResource(R.string.ai_action_fetch_models),
                    enabled = !loading,
                    onClick = ::refreshModels,
                )
            }
        } else if (visibleModels.isNotEmpty()) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .softPanelEdges(listState),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(visibleModels, key = { it }) { modelId ->
                    val selected = modelId == config.effectiveModel
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .quietClickable(role = Role.RadioButton) { onSelect(modelId) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = modelId,
                                modifier = Modifier.weight(1f),
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            SettingsRadioDot(selected = selected)
                        }
                    }
                }
            }
        }
    }
}
