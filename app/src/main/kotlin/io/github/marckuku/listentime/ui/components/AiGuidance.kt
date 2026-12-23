package io.github.marckuku.listentime.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.core.ai.AiConfig
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog

/** Global callback provided by [io.github.marckuku.listentime.ui.XmAppContent] to jump to AI service settings from any screen or sheet. */
internal val LocalOpenAiSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

internal enum class AiRequirementReason {
    Unconfigured,
    Disabled,
    FeatureDisabled,
}

/**
 * Returns `null` when AI (and optional per-feature toggle [featureEnabled]) is ready to run, or the concrete
 * [AiRequirementReason] to present in [AiRequiredDialog].
 */
internal fun aiRequirementReason(
    config: AiConfig?,
    featureEnabled: Boolean = true,
): AiRequirementReason? = when {
    config == null || !config.hasValidConnection -> AiRequirementReason.Unconfigured
    !config.enabled -> AiRequirementReason.Disabled
    !featureEnabled -> AiRequirementReason.FeatureDisabled
    else -> null
}

/**
 * Unified guidance dialog shown when the user taps an AI feature entry while AI is not configured or turned off.
 */
@Composable
internal fun AiRequiredDialog(
    reason: AiRequirementReason,
    featureName: String,
    onDismiss: () -> Unit,
    onBeforeNavigate: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = LocalOpenAiSettings.current,
) {
    val sheetDismiss = LocalFloatingSheetImmediateDismiss.current ?: LocalFloatingSheetDismiss.current
    val titleRes = when (reason) {
        AiRequirementReason.Unconfigured -> R.string.ai_required_title_unconfigured
        AiRequirementReason.Disabled -> R.string.ai_required_title_disabled
        AiRequirementReason.FeatureDisabled -> R.string.ai_required_title_feature_off
    }
    val message = when (reason) {
        AiRequirementReason.Unconfigured -> stringResource(R.string.ai_required_msg_unconfigured, featureName)
        AiRequirementReason.Disabled -> stringResource(R.string.ai_required_msg_disabled, featureName)
        AiRequirementReason.FeatureDisabled -> stringResource(R.string.ai_required_msg_feature_off, featureName)
    }
    val confirmRes = when (reason) {
        AiRequirementReason.Unconfigured -> R.string.ai_required_go_configure
        AiRequirementReason.Disabled, AiRequirementReason.FeatureDisabled -> R.string.ai_required_go_settings
    }
    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = { Text(message) },
        dismissButton = {
            SettingsPillButton(
                label = stringResource(R.string.action_cancel),
                neutral = true,
                onClick = onDismiss,
            )
        },
        confirmButton = {
            SettingsPillButton(
                label = stringResource(confirmRes),
                primary = true,
                enabled = onOpenSettings != null,
                onClick = {
                    onDismiss()
                    if (onBeforeNavigate != null) {
                        onBeforeNavigate()
                    } else {
                        sheetDismiss?.invoke()
                    }
                    onOpenSettings?.invoke()
                },
            )
        },
    )
}
