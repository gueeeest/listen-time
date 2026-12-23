@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.marckuku.listentime.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.marckuku.listentime.R
import io.github.marckuku.listentime.book.BookReadAloudController
import io.github.marckuku.listentime.book.SystemTtsVoiceInfo
import io.github.marckuku.listentime.core.book.BookManager
import io.github.marckuku.listentime.core.book.model.HttpTtsSource
import io.github.marckuku.listentime.core.book.model.TtsEngineType
import io.github.marckuku.listentime.core.book.narration.BookCharacter
import io.github.marckuku.listentime.core.book.narration.ExtraVoiceMode
import io.github.marckuku.listentime.core.book.narration.RoleGender
import io.github.marckuku.listentime.core.book.narration.RoleTier
import io.github.marckuku.listentime.core.book.narration.SegmentKind
import io.github.marckuku.listentime.core.book.narration.VoicePoolConfig
import io.github.marckuku.listentime.core.book.narration.VoiceRef
import io.github.marckuku.listentime.ui.components.AiRequiredDialog
import io.github.marckuku.listentime.ui.components.AiRequirementReason
import io.github.marckuku.listentime.ui.components.BrowsePage
import io.github.marckuku.listentime.ui.components.FloatingSheet
import io.github.marckuku.listentime.ui.components.FloatingSheetHeader
import io.github.marckuku.listentime.ui.components.LocalAppSnackbar
import io.github.marckuku.listentime.ui.components.SettingsPillButton
import io.github.marckuku.listentime.ui.components.SettingsRadioDot
import io.github.marckuku.listentime.ui.components.SettingsTone
import io.github.marckuku.listentime.ui.components.SettingsToneBadge
import io.github.marckuku.listentime.ui.components.aiRequirementReason
import io.github.marckuku.listentime.ui.components.SheetDismissButton
import io.github.marckuku.listentime.ui.components.SheetPresets
import io.github.marckuku.listentime.ui.components.SplicedSettingsGroup
import io.github.marckuku.listentime.ui.components.SplicedSettingsRow
import io.github.marckuku.listentime.core.designsystem.XmAlertDialog
import io.github.marckuku.listentime.ui.components.XmSwitch
import io.github.marckuku.listentime.ui.components.XmTextField
import io.github.marckuku.listentime.ui.components.animateUiColor
import io.github.marckuku.listentime.ui.components.quietClickable
import io.github.marckuku.listentime.ui.components.quietSelectable
import io.github.marckuku.listentime.ui.components.quietToggleable
import io.github.marckuku.listentime.ui.components.rememberAnimationsEnabled
import io.github.marckuku.listentime.ui.components.rememberSettingsSplicedPalette
import io.github.marckuku.listentime.ui.components.sheetRaisedSurfaceColor
import io.github.marckuku.listentime.ui.components.softPanelEdges
import io.github.marckuku.listentime.ui.components.splicedItemShape
import io.github.marckuku.listentime.ui.icons.XmIcons
import kotlinx.coroutines.launch

@Composable
internal fun voicePoolSummaryText(pool: VoicePoolConfig): String {
    val count = pool.configuredCount
    val mode = stringResource(
        if (pool.extraVoiceMode == ExtraVoiceMode.Unified) R.string.ai_voice_extra_unified_short
        else R.string.ai_voice_extra_split_short,
    )
    return if (count == 0) {
        stringResource(R.string.ai_voice_pool_empty_summary, mode)
    } else {
        stringResource(R.string.ai_voice_pool_summary, count, mode)
    }
}

private enum class PoolSlot { Narrator, MaleMain, FemaleMain, MaleExtra, FemaleExtra, UnifiedExtra }

private enum class CastFilter { All, Chapter, Main, Extra }

private sealed interface VoiceCategory {
    val id: String

    data object System : VoiceCategory {
        override val id: String = "__system__"
    }

    data class HttpSource(val source: HttpTtsSource) : VoiceCategory {
        override val id: String = "http_src:${source.id}"
    }

    data class HttpStandalone(val sources: List<HttpTtsSource>) : VoiceCategory {
        override val id: String = "__http_standalone__"
    }
}

private data class VoiceOptionItem(
    val ref: VoiceRef,
    val title: String,
    val meta: String? = null,
    val groupName: String? = null,
    val searchText: String = title,
)

private fun voiceRefDisplayLabel(
    ref: VoiceRef,
    systemDefaultLabel: String,
    followDefaultLabel: String,
): String = when {
    ref.label.isNotBlank() -> ref.label
    ref.engineType == TtsEngineType.System && ref.systemVoiceName.isBlank() -> systemDefaultLabel
    ref.engineType == TtsEngineType.System -> ref.systemVoiceName
    else -> followDefaultLabel
}

@Composable
private fun currentSingleVoiceLabel(bookManager: BookManager): String {
    val settings by bookManager.readerSettings.collectAsStateWithLifecycle()
    val httpSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    if (settings.ttsEngineType == TtsEngineType.Http) {
        val src = settings.ttsHttpSourceId?.let { id -> httpSources.firstOrNull { it.id == id } }
        if (src != null) {
            val sp = src.activeSpeaker()
            return if (sp != null) "${src.name} · ${sp.speakerName}" else src.name
        }
    }
    return settings.ttsSystemVoiceName.ifBlank { stringResource(R.string.book_tts_system_default) }
}

/**
 * Full-screen global voice pool page navigated from [AiSettingsPage] or [BookTtsSourcesScreen].
 */
@Composable
internal fun VoicePoolScreen(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    onBack: () -> Unit,
) {
    val pool by bookManager.multiRoleStore.voicePool.collectAsStateWithLifecycle()
    val systemDefaultLabel = stringResource(R.string.book_tts_system_default)
    val followDefaultLabel = stringResource(R.string.ai_voice_follow_default)
    val singleVoiceName = currentSingleVoiceLabel(bookManager)
    val narratorLabel = pool.narrator?.let { voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel) }
        ?: stringResource(R.string.ai_voice_follow_single_with_name, singleVoiceName)
    var editingSlot by remember { mutableStateOf<PoolSlot?>(null) }

    BrowsePage(stringResource(R.string.ai_voice_pool_title), onBack) {
        SettingsPage {
            SplicedSettingsGroup(R.string.ai_voice_section_main) {
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_voice_slot_narrator),
                        icon = XmIcons.Outlined.GraphicEq,
                        tone = SettingsTone.Listen,
                        supporting = narratorLabel,
                        showChevron = true,
                        onClick = { editingSlot = PoolSlot.Narrator },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_voice_slot_male_main),
                        icon = XmIcons.Outlined.Person,
                        tone = SettingsTone.Book,
                        supporting = if (pool.maleMainVoices.isEmpty()) stringResource(R.string.ai_field_unset)
                        else pool.maleMainVoices.joinToString(" · ") {
                            voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                        },
                        showChevron = true,
                        onClick = { editingSlot = PoolSlot.MaleMain },
                    )
                }
                item { shape ->
                    SplicedSettingsRow(
                        shape = shape,
                        title = stringResource(R.string.ai_voice_slot_female_main),
                        icon = XmIcons.Outlined.Person,
                        tone = SettingsTone.Amber,
                        supporting = if (pool.femaleMainVoices.isEmpty()) stringResource(R.string.ai_field_unset)
                        else pool.femaleMainVoices.joinToString(" · ") {
                            voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                        },
                        showChevron = true,
                        onClick = { editingSlot = PoolSlot.FemaleMain },
                    )
                }
            }

            SplicedSettingsGroup(R.string.ai_voice_extra_section) {
                item { shape ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                        color = rememberSettingsSplicedPalette().cardSurface,
                    ) {
                        Box(Modifier.padding(12.dp)) {
                            SheetPresets(
                                options = listOf(ExtraVoiceMode.SplitByGender, ExtraVoiceMode.Unified),
                                selected = pool.extraVoiceMode,
                                label = { mode ->
                                    stringResource(
                                        if (mode == ExtraVoiceMode.SplitByGender) R.string.ai_voice_extra_split
                                        else R.string.ai_voice_extra_unified,
                                    )
                                },
                                onSelect = { mode ->
                                    bookManager.multiRoleStore.updateVoicePool { it.copy(extraVoiceMode = mode) }
                                    readAloud.refreshMultiRoleBindings(requeue = true)
                                },
                            )
                        }
                    }
                }
                if (pool.extraVoiceMode == ExtraVoiceMode.Unified) {
                    item { shape ->
                        SplicedSettingsRow(
                            shape = shape,
                            title = stringResource(R.string.ai_voice_slot_unified_extra),
                            icon = XmIcons.Outlined.RecordVoiceOver,
                            tone = SettingsTone.Neutral,
                            supporting = pool.unifiedExtraVoice?.let {
                                voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                            } ?: narratorLabel,
                            showChevron = true,
                            onClick = { editingSlot = PoolSlot.UnifiedExtra },
                        )
                    }
                } else {
                    item { shape ->
                        SplicedSettingsRow(
                            shape = shape,
                            title = stringResource(R.string.ai_voice_slot_male_extra),
                            icon = XmIcons.Outlined.Person,
                            tone = SettingsTone.Neutral,
                            supporting = pool.maleExtraVoice?.let {
                                voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                            } ?: narratorLabel,
                            showChevron = true,
                            onClick = { editingSlot = PoolSlot.MaleExtra },
                        )
                    }
                    item { shape ->
                        SplicedSettingsRow(
                            shape = shape,
                            title = stringResource(R.string.ai_voice_slot_female_extra),
                            icon = XmIcons.Outlined.Person,
                            tone = SettingsTone.Neutral,
                            supporting = pool.femaleExtraVoice?.let {
                                voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                            } ?: narratorLabel,
                            showChevron = true,
                            onClick = { editingSlot = PoolSlot.FemaleExtra },
                        )
                    }
                }
            }
        }
    }

    editingSlot?.let { slot ->
        VoiceSlotPickerDialog(
            slot = slot,
            pool = pool,
            bookManager = bookManager,
            readAloud = readAloud,
            onDismiss = { editingSlot = null },
        )
    }
}

private const val CastPreviewLimit = 6

/**
 * Multi-role mode content embedded inside [BookTtsManagerSheet].
 * Shows the compact cast summary card (tapping slides into [BookCastManagerSheetView]),
 * direct voice-pool slots, and an optional source library entry right below.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MultiRoleSheetTabContent(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    onOpenCastManager: () -> Unit,
    showModeSwitchRow: Boolean = false,
    onOpenSourceLibrary: (() -> Unit)? = null,
) {
    val bookKey = readAloud.currentBookKey
    val readState by readAloud.state.collectAsStateWithLifecycle()
    val httpSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    val aiConfig = bookManager.aiSettings?.config?.collectAsStateWithLifecycle()?.value
    val aiReason = aiRequirementReason(aiConfig)
    val multiRoleEnabled = aiReason == null && aiConfig?.multiRoleEnabled == true
    var promptAiReason by remember { mutableStateOf<AiRequirementReason?>(null) }
    val casts by bookManager.multiRoleStore.casts.collectAsStateWithLifecycle()
    val pool by bookManager.multiRoleStore.voicePool.collectAsStateWithLifecycle()
    val systemDefaultLabel = stringResource(R.string.book_tts_system_default)
    val followDefaultLabel = stringResource(R.string.ai_voice_follow_default)
    val singleVoiceName = currentSingleVoiceLabel(bookManager)
    val narratorLabel = pool.narrator?.let { voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel) }
        ?: stringResource(R.string.ai_voice_follow_single_with_name, singleVoiceName)
    val characters = casts[bookKey]?.characters.orEmpty()
    val chapterSpeakerNames = remember(readState.paragraphSpeakers) {
        readState.paragraphSpeakers.values
            .asSequence()
            .flatten()
            .map { it.speaker }
            .toCollection(LinkedHashSet())
    }
    val previewCharacters = remember(characters, chapterSpeakerNames) {
        characters.sortedWith(
            compareByDescending<BookCharacter> { it.name in chapterSpeakerNames }
                .thenBy { if (it.tier == RoleTier.Main) 0 else 1 },
        ).take(CastPreviewLimit)
    }
    val cardBg = sheetRaisedSurfaceColor()
    val colors = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()

    var editingSlot by remember { mutableStateOf<PoolSlot?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showModeSwitchRow) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .quietToggleable(value = multiRoleEnabled, role = Role.Switch) { checked ->
                            if (checked && aiReason != null) {
                                promptAiReason = aiReason
                            } else {
                                bookManager.aiSettings?.update { it.copy(multiRoleEnabled = checked) }
                                readAloud.refreshMultiRoleBindings(requeue = true)
                            }
                        }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsToneBadge(icon = XmIcons.Outlined.RecordVoiceOver, tone = SettingsTone.Listen)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.ai_multi_role_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                if (multiRoleEnabled) R.string.ai_multi_role_hint else R.string.ai_multi_role_off_hint,
                            ),
                            fontSize = 12.5.sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    XmSwitch(checked = multiRoleEnabled, onCheckedChange = null)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (!showModeSwitchRow || multiRoleEnabled) 1f else 0.62f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Compact cast summary card matching PlayerTranscriptSettingsSheet's glossary summary card.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .quietClickable(role = Role.Button, onClick = onOpenCastManager)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsToneBadge(icon = XmIcons.Outlined.Person, tone = SettingsTone.Book)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.ai_cast_tab_roles),
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (characters.isNotEmpty()) {
                                    Text(
                                        text = characters.size.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.5.sp,
                                            lineHeight = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(palette.softSurface)
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            if (characters.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.ai_cast_empty),
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Icon(
                            imageVector = XmIcons.Outlined.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    }

                    if (previewCharacters.isNotEmpty()) {
                        val chipHeight = 28.dp
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            previewCharacters.forEach { c ->
                                val dotColor = when (c.gender) {
                                    RoleGender.Male -> palette.bookFg
                                    RoleGender.Female -> palette.musicFg
                                    RoleGender.Unknown -> null
                                }
                                Row(
                                    modifier = Modifier
                                        .height(chipHeight)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(palette.softSurface)
                                        .padding(horizontal = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (dotColor != null) {
                                        Box(
                                            Modifier
                                                .size(5.dp)
                                                .clip(CircleShape)
                                                .background(dotColor),
                                        )
                                    }
                                    Text(
                                        text = c.name,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontSize = 12.5.sp,
                                            lineHeight = 16.sp,
                                            fontWeight = FontWeight.Normal,
                                        ),
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .height(chipHeight)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.primaryContainer.copy(alpha = 0.72f))
                                    .padding(start = 9.dp, end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = if (characters.size > CastPreviewLimit) {
                                        stringResource(R.string.transcript_glossary_manage_all, characters.size)
                                    } else {
                                        stringResource(R.string.transcript_glossary_manage)
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 12.5.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = colors.onPrimaryContainer,
                                    maxLines = 1,
                                )
                                Icon(
                                    imageVector = XmIcons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = colors.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
            }

            // Direct voice-pool section right below, no second-level nested tabs.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.ai_voice_pool_short),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                )
                SettingsPillButton(
                    label = stringResource(
                        if (pool.extraVoiceMode == ExtraVoiceMode.Unified) R.string.ai_voice_extra_unified_short
                        else R.string.ai_voice_extra_split_short,
                    ),
                    neutral = true,
                    onClick = {
                        val next = if (pool.extraVoiceMode == ExtraVoiceMode.Unified) {
                            ExtraVoiceMode.SplitByGender
                        } else {
                            ExtraVoiceMode.Unified
                        }
                        bookManager.multiRoleStore.updateVoicePool { it.copy(extraVoiceMode = next) }
                        readAloud.refreshMultiRoleBindings(requeue = true)
                    },
                )
            }

            val totalPoolRows = if (pool.extraVoiceMode == ExtraVoiceMode.Unified) 4 else 5
            Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
                VoiceSlotRow(
                    shape = splicedItemShape(0, totalPoolRows),
                    cardBg = cardBg,
                    icon = XmIcons.Outlined.GraphicEq,
                    tone = SettingsTone.Listen,
                    title = stringResource(R.string.ai_voice_slot_narrator),
                    supporting = narratorLabel,
                    onClick = { editingSlot = PoolSlot.Narrator },
                )
                VoiceSlotRow(
                    shape = splicedItemShape(1, totalPoolRows),
                    cardBg = cardBg,
                    icon = XmIcons.Outlined.Person,
                    tone = SettingsTone.Book,
                    title = stringResource(R.string.ai_voice_slot_male_main),
                    supporting = if (pool.maleMainVoices.isEmpty()) stringResource(R.string.ai_field_unset)
                    else pool.maleMainVoices.joinToString(" · ") {
                        voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                    },
                    onClick = { editingSlot = PoolSlot.MaleMain },
                )
                VoiceSlotRow(
                    shape = splicedItemShape(2, totalPoolRows),
                    cardBg = cardBg,
                    icon = XmIcons.Outlined.Person,
                    tone = SettingsTone.Amber,
                    title = stringResource(R.string.ai_voice_slot_female_main),
                    supporting = if (pool.femaleMainVoices.isEmpty()) stringResource(R.string.ai_field_unset)
                    else pool.femaleMainVoices.joinToString(" · ") {
                        voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                    },
                    onClick = { editingSlot = PoolSlot.FemaleMain },
                )
                if (pool.extraVoiceMode == ExtraVoiceMode.Unified) {
                    VoiceSlotRow(
                        shape = splicedItemShape(3, totalPoolRows),
                        cardBg = cardBg,
                        icon = XmIcons.Outlined.RecordVoiceOver,
                        tone = SettingsTone.Neutral,
                        title = stringResource(R.string.ai_voice_slot_unified_extra),
                        supporting = pool.unifiedExtraVoice?.let {
                            voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                        } ?: narratorLabel,
                        onClick = { editingSlot = PoolSlot.UnifiedExtra },
                    )
                } else {
                    VoiceSlotRow(
                        shape = splicedItemShape(3, totalPoolRows),
                        cardBg = cardBg,
                        icon = XmIcons.Outlined.Person,
                        tone = SettingsTone.Neutral,
                        title = stringResource(R.string.ai_voice_slot_male_extra),
                        supporting = pool.maleExtraVoice?.let {
                            voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                        } ?: narratorLabel,
                        onClick = { editingSlot = PoolSlot.MaleExtra },
                    )
                    VoiceSlotRow(
                        shape = splicedItemShape(4, totalPoolRows),
                        cardBg = cardBg,
                        icon = XmIcons.Outlined.Person,
                        tone = SettingsTone.Neutral,
                        title = stringResource(R.string.ai_voice_slot_female_extra),
                        supporting = pool.femaleExtraVoice?.let {
                            voiceRefDisplayLabel(it, systemDefaultLabel, followDefaultLabel)
                        } ?: narratorLabel,
                        onClick = { editingSlot = PoolSlot.FemaleExtra },
                    )
                }
            }

            if (onOpenSourceLibrary != null) {
                VoiceSlotRow(
                    shape = RoundedCornerShape(18.dp),
                    cardBg = cardBg,
                    icon = XmIcons.Outlined.Tune,
                    tone = SettingsTone.Neutral,
                    title = stringResource(R.string.book_tts_source_library),
                    supporting = if (httpSources.isEmpty()) {
                        stringResource(R.string.book_tts_source_library_empty_summary)
                    } else {
                        stringResource(R.string.book_tts_source_library_summary, httpSources.size)
                    },
                    onClick = onOpenSourceLibrary,
                )
            }
        }
    }

    editingSlot?.let { slot ->
        VoiceSlotPickerDialog(
            slot = slot,
            pool = pool,
            bookManager = bookManager,
            readAloud = readAloud,
            onDismiss = { editingSlot = null },
        )
    }

    promptAiReason?.let { reason ->
        AiRequiredDialog(
            reason = reason,
            featureName = stringResource(R.string.ai_multi_role_title),
            onDismiss = { promptAiReason = null },
        )
    }
}

/**
 * Full-height dedicated character cast view that replaces [BookTtsManagerSheet] in-place with a horizontal slide,
 * giving large casts a spacious scrollable viewport, collapsible search, current-chapter pinning, and a collapsible
 * two-column extras grid.
 */
@Composable
internal fun BookCastManagerSheetView(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val bookKey = readAloud.currentBookKey
    val bookName = readAloud.currentBook?.name.orEmpty()
    val readState by readAloud.state.collectAsStateWithLifecycle()
    val casts by bookManager.multiRoleStore.casts.collectAsStateWithLifecycle()
    val pool by bookManager.multiRoleStore.voicePool.collectAsStateWithLifecycle()
    val characters = casts[bookKey]?.characters.orEmpty()
    val chapterSpeakerNames = remember(readState.paragraphSpeakers) {
        readState.paragraphSpeakers.values
            .asSequence()
            .flatten()
            .map { it.speaker }
            .toCollection(LinkedHashSet())
    }
    val cardBg = sheetRaisedSurfaceColor()
    val colors = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()
    val animated = rememberAnimationsEnabled()

    var searchOpen by remember(bookKey) { mutableStateOf(false) }
    var searchQuery by remember(bookKey) { mutableStateOf("") }
    var filter by remember(bookKey) { mutableStateOf(CastFilter.All) }
    var extrasExpanded by remember(bookKey) { mutableStateOf(false) }
    var pickingCharName by remember { mutableStateOf<String?>(null) }
    var testingCastKey by remember { mutableStateOf<String?>(null) }

    val mains = remember(characters) { characters.filter { it.tier == RoleTier.Main } }
    val extras = remember(characters) { characters.filter { it.tier == RoleTier.Extra } }
    val inChapterChars = remember(characters, chapterSpeakerNames) {
        if (chapterSpeakerNames.isEmpty()) emptyList()
        else characters.filter { it.name in chapterSpeakerNames }
    }
    val otherMains = remember(mains, chapterSpeakerNames) {
        if (chapterSpeakerNames.isEmpty()) mains else mains.filterNot { it.name in chapterSpeakerNames }
    }
    val otherExtras = remember(extras, chapterSpeakerNames) {
        if (chapterSpeakerNames.isEmpty()) extras else extras.filterNot { it.name in chapterSpeakerNames }
    }
    val showSearchAndFilters = characters.size >= 6
    LaunchedEffect(characters.size) {
        if (characters.size < 6) {
            searchOpen = false
            searchQuery = ""
            filter = CastFilter.All
        }
    }
    LaunchedEffect(chapterSpeakerNames.isEmpty()) {
        if (chapterSpeakerNames.isEmpty() && filter == CastFilter.Chapter) {
            filter = CastFilter.All
        }
    }

    val filteredChars = remember(characters, searchQuery, filter, chapterSpeakerNames) {
        val q = searchQuery.trim()
        val base = when (filter) {
            CastFilter.All -> characters
            CastFilter.Chapter -> characters.filter { it.name in chapterSpeakerNames }
            CastFilter.Main -> characters.filter { it.tier == RoleTier.Main }
            CastFilter.Extra -> characters.filter { it.tier == RoleTier.Extra }
        }
        val matched = if (q.isEmpty()) {
            base
        } else {
            base.filter { c ->
                c.name.contains(q, ignoreCase = true) || c.aliases.any { it.contains(q, ignoreCase = true) }
            }
        }
        matched.sortedWith(
            compareByDescending<BookCharacter> { it.name in chapterSpeakerNames }
                .thenBy { if (it.tier == RoleTier.Main) 0 else 1 },
        )
    }

    DisposableEffect(Unit) {
        onDispose { readAloud.stopPreview() }
    }

    fun previewCharacter(character: BookCharacter, resolved: VoiceRef) {
        val previewKey = "cast:${character.name}"
        scope.launch {
            testingCastKey = previewKey
            val sample = resources.getString(R.string.book_tts_preview_sample)
            val res = previewVoiceRef(bookManager, readAloud, resolved, sample)
            testingCastKey = null
            if (res.isFailure) {
                snackbar?.showSnackbar(resources.getString(R.string.book_tts_preview_failed))
            }
        }
    }

    val castListState = rememberLazyListState()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Pinned compact top bar: back + title/count + collapsible search button + dismiss.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.softSurface)
                    .quietClickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = XmIcons.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    modifier = Modifier.size(18.dp),
                    tint = colors.onSurface,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ai_cast_tab_roles),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (characters.isNotEmpty()) {
                        Text(
                            text = characters.size.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = colors.onSurfaceVariant,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.softSurface)
                                .padding(horizontal = 7.dp, vertical = 1.dp),
                        )
                    }
                }
                if (bookName.isNotBlank()) {
                    Text(
                        text = bookName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showSearchAndFilters) {
                val searchActive = searchOpen || searchQuery.isNotBlank()
                val searchLabel = stringResource(R.string.ai_cast_search_placeholder)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (searchActive) colors.primaryContainer else palette.softSurface)
                        .quietClickable(role = Role.Button) {
                            if (searchOpen) {
                                searchOpen = false
                                searchQuery = ""
                            } else {
                                searchOpen = true
                            }
                        }
                        .semantics { contentDescription = searchLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (searchOpen) XmIcons.Outlined.Close else XmIcons.Outlined.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (searchActive) colors.onPrimaryContainer else colors.onSurface,
                    )
                }
            }
            SheetDismissButton(onClick = onDismiss)
        }

        AnimatedVisibility(
            visible = showSearchAndFilters && searchOpen,
            enter = if (animated) expandVertically() + fadeIn() else fadeIn(),
            exit = if (animated) shrinkVertically() + fadeOut() else fadeOut(),
        ) {
            XmTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = stringResource(R.string.ai_cast_search_placeholder),
                leadingIcon = XmIcons.Outlined.Search,
                imeAction = ImeAction.Search,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (showSearchAndFilters) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CastFilterPill(
                    label = "${stringResource(R.string.ai_cast_filter_all)} ${characters.size}",
                    selected = filter == CastFilter.All,
                    onClick = { filter = CastFilter.All },
                )
                if (inChapterChars.isNotEmpty()) {
                    CastFilterPill(
                        label = "${stringResource(R.string.ai_cast_filter_chapter)} ${inChapterChars.size}",
                        selected = filter == CastFilter.Chapter,
                        onClick = { filter = CastFilter.Chapter },
                    )
                }
                if (mains.isNotEmpty()) {
                    CastFilterPill(
                        label = "${stringResource(R.string.ai_cast_filter_main)} ${mains.size}",
                        selected = filter == CastFilter.Main,
                        onClick = { filter = CastFilter.Main },
                    )
                }
                if (extras.isNotEmpty()) {
                    CastFilterPill(
                        label = "${stringResource(R.string.ai_cast_filter_extra)} ${extras.size}",
                        selected = filter == CastFilter.Extra,
                        onClick = { filter = CastFilter.Extra },
                    )
                }
            }
        }

        val listModifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .softPanelEdges(castListState)

        if (characters.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = cardBg,
            ) {
                Text(
                    text = stringResource(R.string.ai_cast_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else if (searchQuery.isNotBlank() || filter != CastFilter.All) {
            if (filteredChars.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = cardBg,
                ) {
                    Text(
                        text = stringResource(R.string.ai_cast_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else if (filter == CastFilter.Extra && searchQuery.isBlank()) {
                val extraPairs = remember(filteredChars) { filteredChars.chunked(2) }
                LazyColumn(
                    state = castListState,
                    modifier = listModifier,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    items(
                        items = extraPairs,
                        key = { pair -> "ext:" + pair.joinToString("\u0000") { it.name } },
                    ) { pair ->
                        ExtraCharacterGridRow(
                            pair = pair,
                            cardBg = cardBg,
                            onSelect = { pickingCharName = it.name },
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = castListState,
                    modifier = listModifier,
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    itemsIndexed(
                        items = filteredChars,
                        key = { _, c -> "f:${c.name}" },
                    ) { idx, c ->
                        val resolved = resolveCastCharacterVoice(bookManager, bookKey, pool, c)
                        CastCharacterRow(
                            shape = splicedItemShape(idx, filteredChars.size),
                            cardBg = cardBg,
                            character = c,
                            supporting = castVoiceSubtitle(c, resolved),
                            canPreview = resolved != null,
                            testing = testingCastKey == "cast:${c.name}",
                            testingBusy = testingCastKey != null,
                            onPreview = { if (resolved != null) previewCharacter(c, resolved) },
                            onClick = { pickingCharName = c.name },
                            modifier = Modifier.padding(bottom = if (idx < filteredChars.lastIndex) 2.5.dp else 0.dp),
                        )
                    }
                }
            }
        } else {
            val extraPairs = remember(otherExtras) { otherExtras.chunked(2) }
            LazyColumn(
                state = castListState,
                modifier = listModifier,
                contentPadding = PaddingValues(bottom = 4.dp),
            ) {
                if (inChapterChars.isNotEmpty()) {
                    item(key = "hdr_chapter") {
                        Text(
                            text = stringResource(R.string.ai_cast_chapter_section, inChapterChars.size),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
                        )
                    }
                    itemsIndexed(
                        items = inChapterChars,
                        key = { _, c -> "ch:${c.name}" },
                    ) { idx, c ->
                        val resolved = resolveCastCharacterVoice(bookManager, bookKey, pool, c)
                        CastCharacterRow(
                            shape = splicedItemShape(idx, inChapterChars.size),
                            cardBg = cardBg,
                            character = c,
                            supporting = castVoiceSubtitle(c, resolved),
                            canPreview = resolved != null,
                            testing = testingCastKey == "cast:${c.name}",
                            testingBusy = testingCastKey != null,
                            onPreview = { if (resolved != null) previewCharacter(c, resolved) },
                            onClick = { pickingCharName = c.name },
                            modifier = Modifier.padding(bottom = if (idx < inChapterChars.lastIndex) 2.5.dp else 10.dp),
                        )
                    }
                }

                if (otherMains.isNotEmpty()) {
                    item(key = "hdr_main") {
                        Text(
                            text = stringResource(
                                if (inChapterChars.isNotEmpty()) R.string.ai_cast_other_main_section
                                else R.string.ai_cast_main_section,
                                otherMains.size,
                            ),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
                        )
                    }
                    itemsIndexed(
                        items = otherMains,
                        key = { _, c -> "m:${c.name}" },
                    ) { idx, c ->
                        val resolved = resolveCastCharacterVoice(bookManager, bookKey, pool, c)
                        CastCharacterRow(
                            shape = splicedItemShape(idx, otherMains.size),
                            cardBg = cardBg,
                            character = c,
                            supporting = castVoiceSubtitle(c, resolved),
                            canPreview = resolved != null,
                            testing = testingCastKey == "cast:${c.name}",
                            testingBusy = testingCastKey != null,
                            onPreview = { if (resolved != null) previewCharacter(c, resolved) },
                            onClick = { pickingCharName = c.name },
                            modifier = Modifier.padding(bottom = if (idx < otherMains.lastIndex) 2.5.dp else 10.dp),
                        )
                    }
                }

                if (otherExtras.isNotEmpty()) {
                    item(key = "extras_toggle") {
                        val extraHeaderSuffix = stringResource(
                            if (pool.extraVoiceMode == ExtraVoiceMode.Unified) R.string.ai_voice_extra_unified_short
                            else R.string.ai_voice_extra_split_short,
                        )
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = if (extrasExpanded) 8.dp else 0.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .quietClickable(role = Role.Button) { extrasExpanded = !extrasExpanded }
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.ai_cast_extra_section, otherExtras.size, extraHeaderSuffix),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = if (extrasExpanded) XmIcons.Filled.KeyboardArrowUp else XmIcons.Filled.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                    if (extrasExpanded) {
                        items(
                            items = extraPairs,
                            key = { pair -> "grid:" + pair.joinToString("\u0000") { it.name } },
                        ) { pair ->
                            ExtraCharacterGridRow(
                                pair = pair,
                                cardBg = cardBg,
                                onSelect = { pickingCharName = it.name },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    pickingCharName?.let { charName ->
        val targetChar = characters.firstOrNull { it.name == charName }
        if (targetChar != null) {
            val isExtra = targetChar.tier == RoleTier.Extra
            val pinned = targetChar.pinnedVoice?.takeUnless { it.isForcedSystemDefault }
            val isSystemFallback = targetChar.isForcedSystemFallback
            val initialPicked = when {
                pinned != null -> listOf(pinned)
                isSystemFallback -> listOf(VoiceRef.systemDefault())
                else -> emptyList()
            }
            VoicePickerDialog(
                title = targetChar.name,
                bookManager = bookManager,
                readAloud = readAloud,
                multiSelect = false,
                selectedVoices = initialPicked,
                allowClear = pinned != null || isSystemFallback,
                headerContent = {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = palette.cardSurface,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .quietToggleable(value = isExtra, role = Role.Switch) { checked ->
                                    val nextTier = if (checked) RoleTier.Extra else RoleTier.Main
                                    bookManager.multiRoleStore.setCharacterTier(bookKey, bookName, targetChar.name, nextTier)
                                    readAloud.refreshMultiRoleBindings(requeue = true)
                                    if (checked) pickingCharName = null
                                }
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.ai_cast_mark_extra),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            XmSwitch(checked = isExtra, onCheckedChange = null)
                        }
                    }
                },
                onConfirm = { picked ->
                    bookManager.multiRoleStore.pinCharacterVoice(bookKey, bookName, targetChar.name, picked.firstOrNull())
                    readAloud.refreshMultiRoleBindings(requeue = true)
                    pickingCharName = null
                },
                onDismiss = { pickingCharName = null },
            )
        }
    }
}

@Composable
private fun VoiceSlotPickerDialog(
    slot: PoolSlot,
    pool: VoicePoolConfig,
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    onDismiss: () -> Unit,
) {
    val (titleRes, multi, initialVoices) = when (slot) {
        PoolSlot.Narrator -> Triple(R.string.ai_voice_slot_narrator, false, listOfNotNull(pool.narrator))
        PoolSlot.MaleMain -> Triple(R.string.ai_voice_slot_male_main, true, pool.maleMainVoices)
        PoolSlot.FemaleMain -> Triple(R.string.ai_voice_slot_female_main, true, pool.femaleMainVoices)
        PoolSlot.MaleExtra -> Triple(R.string.ai_voice_slot_male_extra, false, listOfNotNull(pool.maleExtraVoice))
        PoolSlot.FemaleExtra -> Triple(R.string.ai_voice_slot_female_extra, false, listOfNotNull(pool.femaleExtraVoice))
        PoolSlot.UnifiedExtra -> Triple(R.string.ai_voice_slot_unified_extra, false, listOfNotNull(pool.unifiedExtraVoice))
    }
    VoicePickerDialog(
        title = stringResource(titleRes),
        bookManager = bookManager,
        readAloud = readAloud,
        multiSelect = multi,
        selectedVoices = initialVoices,
        allowClear = initialVoices.isNotEmpty(),
        onConfirm = { picked ->
            val syncGender = when (slot) {
                PoolSlot.MaleMain -> RoleGender.Male
                PoolSlot.FemaleMain -> RoleGender.Female
                else -> null
            }
            bookManager.multiRoleStore.updateVoicePool(syncGenderHint = syncGender) { cur ->
                when (slot) {
                    PoolSlot.Narrator -> cur.copy(narrator = picked.firstOrNull())
                    PoolSlot.MaleMain -> cur.copy(maleMainVoices = picked)
                    PoolSlot.FemaleMain -> cur.copy(femaleMainVoices = picked)
                    PoolSlot.MaleExtra -> cur.copy(maleExtraVoice = picked.firstOrNull())
                    PoolSlot.FemaleExtra -> cur.copy(femaleExtraVoice = picked.firstOrNull())
                    PoolSlot.UnifiedExtra -> cur.copy(unifiedExtraVoice = picked.firstOrNull())
                }
            }
            readAloud.refreshMultiRoleBindings(requeue = true)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/**
 * Reassigns the speaker of a single dialogue utterance tapped in [NarrationText].
 * The top input both filters the existing cast (current-chapter speakers pinned first) and creates a new speaker name.
 */
@Composable
internal fun ReassignSpeakerSheet(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    utteranceIndex: Int,
    currentSpeaker: String,
    onDismiss: () -> Unit,
) {
    val bookKey = readAloud.currentBookKey
    val readState by readAloud.state.collectAsStateWithLifecycle()
    val casts by bookManager.multiRoleStore.casts.collectAsStateWithLifecycle()
    val pool by bookManager.multiRoleStore.voicePool.collectAsStateWithLifecycle()
    val characters = casts[bookKey]?.characters.orEmpty()
    val chapterSpeakerNames = remember(readState.paragraphSpeakers) {
        readState.paragraphSpeakers.values
            .asSequence()
            .flatten()
            .map { it.speaker }
            .toCollection(LinkedHashSet())
    }
    val cardBg = sheetRaisedSurfaceColor()
    val colors = MaterialTheme.colorScheme
    var newName by remember { mutableStateOf("") }
    val filteredCharacters = remember(characters, newName, chapterSpeakerNames) {
        val q = newName.trim()
        val matched = if (q.isEmpty()) {
            characters
        } else {
            characters.filter { c ->
                c.name.contains(q, ignoreCase = true) || c.aliases.any { it.contains(q, ignoreCase = true) }
            }
        }
        matched.sortedWith(
            compareByDescending<BookCharacter> { it.name == currentSpeaker }
                .thenByDescending { it.name in chapterSpeakerNames }
                .thenBy { if (it.tier == RoleTier.Main) 0 else 1 },
        )
    }
    val listState = rememberLazyListState()

    FloatingSheet(
        onDismiss = onDismiss,
        scrollable = false,
        verticalSpacing = 12.dp,
    ) { dismiss ->
        FloatingSheetHeader(
            title = stringResource(R.string.ai_cast_reassign_title),
            onDismiss = dismiss,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            XmTextField(
                value = newName,
                onValueChange = { newName = it },
                modifier = Modifier.weight(1f),
                placeholder = stringResource(R.string.ai_cast_reassign_placeholder),
                leadingIcon = XmIcons.Outlined.Search,
                maxLines = 1,
                imeAction = ImeAction.Done,
                onImeAction = {
                    val trimmed = newName.trim()
                    if (trimmed.isNotEmpty()) {
                        readAloud.reassignUtteranceSpeaker(utteranceIndex, trimmed)
                        dismiss()
                    }
                },
            )
            SettingsPillButton(
                label = stringResource(R.string.action_confirm),
                primary = true,
                enabled = newName.isNotBlank(),
                onClick = {
                    val trimmed = newName.trim()
                    if (trimmed.isNotEmpty()) {
                        readAloud.reassignUtteranceSpeaker(utteranceIndex, trimmed)
                        dismiss()
                    }
                },
            )
        }

        if (filteredCharacters.isNotEmpty()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .softPanelEdges(listState),
            ) {
                itemsIndexed(
                    items = filteredCharacters,
                    key = { _, c -> c.name },
                ) { idx, c ->
                    val selected = c.name == currentSpeaker
                    val resolved = resolveCastCharacterVoice(bookManager, bookKey, pool, c)
                    val sysDefaultLabel = stringResource(R.string.book_tts_system_default)
                    val followDefaultLabel = stringResource(R.string.ai_voice_follow_default)
                    val voiceLabel = resolved?.let { voiceRefDisplayLabel(it, sysDefaultLabel, followDefaultLabel) }
                        ?: followDefaultLabel
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = if (idx < filteredCharacters.lastIndex) 2.5.dp else 0.dp),
                        shape = splicedItemShape(idx, filteredCharacters.size),
                        color = cardBg,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .quietClickable {
                                    readAloud.reassignUtteranceSpeaker(utteranceIndex, c.name)
                                    dismiss()
                                }
                                .heightIn(min = 52.dp)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = c.name,
                                        fontSize = 14.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) colors.primary else colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    CastGenderTag(gender = c.gender, isExtra = c.tier == RoleTier.Extra)
                                }
                                Text(
                                    text = voiceLabel,
                                    fontSize = 12.sp,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = XmIcons.Outlined.Check,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceSlotRow(
    shape: androidx.compose.ui.graphics.Shape,
    cardBg: androidx.compose.ui.graphics.Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tone: SettingsTone,
    title: String,
    supporting: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = cardBg,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(onClick = onClick)
                .heightIn(min = 58.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsToneBadge(icon = icon, tone = tone)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = supporting,
                    fontSize = 12.5.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = XmIcons.Outlined.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun resolveCastCharacterVoice(
    bookManager: BookManager,
    bookKey: String,
    pool: VoicePoolConfig,
    c: BookCharacter,
): VoiceRef? = if (c.tier == RoleTier.Extra && c.pinnedVoice == null) {
    bookManager.multiRoleStore.resolveExtraVoice(c.gender, pool)
} else {
    bookManager.multiRoleStore.resolveVoiceForSegment(
        kind = SegmentKind.Dialogue,
        speakerName = c.name,
        bookKey = bookKey,
        pool = pool,
    )
}

@Composable
private fun castVoiceSubtitle(c: BookCharacter, resolved: VoiceRef?): String {
    val sysDefaultLabel = stringResource(R.string.book_tts_system_default)
    val followDefaultLabel = stringResource(R.string.ai_voice_follow_default)
    val voiceLabel = resolved?.let { voiceRefDisplayLabel(it, sysDefaultLabel, followDefaultLabel) }
        ?: followDefaultLabel
    val pinned = c.pinnedVoice
    return if (pinned != null && !pinned.isForcedSystemDefault) {
        stringResource(R.string.ai_cast_voice_locked, voiceLabel)
    } else {
        voiceLabel
    }
}

@Composable
private fun CastFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(if (selected) scheme.primary else palette.softSurface)
            .quietSelectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun CastGenderTag(
    gender: RoleGender,
    isExtra: Boolean,
) {
    val palette = rememberSettingsSplicedPalette()
    if (isExtra) {
        Text(
            text = stringResource(R.string.ai_cast_filter_extra),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
            fontWeight = FontWeight.Medium,
            color = palette.neutralFg,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(palette.neutralBg)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
    when (gender) {
        RoleGender.Male -> Text(
            text = stringResource(R.string.ai_cast_gender_male_short),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
            fontWeight = FontWeight.SemiBold,
            color = palette.bookFg,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(palette.bookBg)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
        RoleGender.Female -> Text(
            text = stringResource(R.string.ai_cast_gender_female_short),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
            fontWeight = FontWeight.SemiBold,
            color = palette.musicFg,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(palette.musicBg)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
        RoleGender.Unknown -> Unit
    }
}

@Composable
private fun ExtraCharacterGridRow(
    pair: List<BookCharacter>,
    cardBg: androidx.compose.ui.graphics.Color,
    onSelect: (BookCharacter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pair.forEach { character ->
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(12.dp),
                color = cardBg,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .quietClickable(role = Role.Button) { onSelect(character) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = character.name,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CastGenderTag(gender = character.gender, isExtra = false)
                }
            }
        }
        if (pair.size == 1) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CastCharacterRow(
    shape: androidx.compose.ui.graphics.Shape,
    cardBg: androidx.compose.ui.graphics.Color,
    character: BookCharacter,
    supporting: String,
    canPreview: Boolean,
    testing: Boolean,
    testingBusy: Boolean,
    onPreview: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = cardBg,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .quietClickable(onClick = onClick)
                .heightIn(min = 52.dp)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = character.name,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    CastGenderTag(gender = character.gender, isExtra = character.tier == RoleTier.Extra)
                }
                Text(
                    text = supporting,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canPreview) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(palette.softSurface)
                        .quietClickable(enabled = !testingBusy, role = Role.Button, onClick = onPreview),
                    contentAlignment = Alignment.Center,
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                    } else {
                        Icon(
                            imageVector = XmIcons.Outlined.PlayArrow,
                            contentDescription = stringResource(R.string.book_tts_preview),
                            modifier = Modifier.size(16.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            Icon(
                imageVector = XmIcons.Outlined.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private suspend fun previewVoiceRef(
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    ref: VoiceRef,
    sample: String,
): Result<Unit> = if (ref.engineType == TtsEngineType.Http) {
    val src = ref.httpSourceId?.let { bookManager.httpTtsStore.get(it) }
    val sp = src?.speakers?.firstOrNull { it.toneID == ref.httpToneId }
    if (src != null) readAloud.previewHttpTts(src, sample, sp)
    else Result.failure(IllegalStateException("Missing TTS source"))
} else {
    readAloud.previewSystemTts(sample, ref.systemEnginePkg, ref.systemVoiceName)
}

/**
 * Source-categorized voice picker dialog modeled after [HttpTtsSpeakerPickerDialog] & [SystemVoicePickerDialog]:
 * groups voices by `System` + each multi-speaker HTTP TTS source + standalone HTTP TTS sources, with subgroup chips,
 * search, left radio/check indicators, and 32dp circular live-preview buttons.
 */
@Composable
private fun VoicePickerDialog(
    title: String,
    bookManager: BookManager,
    readAloud: BookReadAloudController,
    multiSelect: Boolean,
    selectedVoices: List<VoiceRef>,
    allowClear: Boolean,
    headerContent: (@Composable () -> Unit)? = null,
    onConfirm: (List<VoiceRef>) -> Unit,
    onDismiss: () -> Unit,
) {
    val httpSources by bookManager.httpTtsSources.collectAsStateWithLifecycle()
    val readerSettings by bookManager.readerSettings.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()

    var systemVoices by remember { mutableStateOf<List<SystemTtsVoiceInfo>>(emptyList()) }
    var chosenMap by remember(selectedVoices) {
        mutableStateOf(
            linkedMapOf<String, VoiceRef>().apply {
                selectedVoices.forEach { put(it.storageKey, it) }
            },
        )
    }
    var testingKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(readerSettings.ttsSystemEnginePkg) {
        systemVoices = readAloud.querySystemVoices(readerSettings.ttsSystemEnginePkg)
    }
    DisposableEffect(Unit) {
        onDispose { readAloud.stopPreview() }
    }

    val multiSpeakerSources = remember(httpSources) { httpSources.filter { it.hasSpeakers() } }
    val standaloneSources = remember(httpSources) { httpSources.filter { !it.hasSpeakers() } }
    val categories = remember(multiSpeakerSources, standaloneSources) {
        buildList<VoiceCategory> {
            add(VoiceCategory.System)
            multiSpeakerSources.forEach { add(VoiceCategory.HttpSource(it)) }
            if (standaloneSources.isNotEmpty()) {
                add(VoiceCategory.HttpStandalone(standaloneSources))
            }
        }
    }

    val initialCategoryId = remember(selectedVoices, categories) {
        val firstSelected = selectedVoices.firstOrNull()
        val matched = when {
            firstSelected == null -> null
            firstSelected.engineType == TtsEngineType.System -> VoiceCategory.System.id
            else -> {
                val srcId = firstSelected.httpSourceId
                categories.firstOrNull { cat ->
                    when (cat) {
                        is VoiceCategory.HttpSource -> cat.source.id == srcId
                        is VoiceCategory.HttpStandalone -> cat.sources.any { it.id == srcId }
                        VoiceCategory.System -> false
                    }
                }?.id
            }
        }
        matched ?: categories.firstOrNull { it !is VoiceCategory.System }?.id ?: VoiceCategory.System.id
    }

    var activeCategoryId by remember(initialCategoryId) { mutableStateOf(initialCategoryId) }
    val activeCategory = categories.firstOrNull { it.id == activeCategoryId } ?: VoiceCategory.System
    var selectedGroup by remember(activeCategory.id) { mutableStateOf<String?>(null) }
    var query by remember(activeCategory.id) { mutableStateOf("") }

    val defaultSystemLabel = stringResource(R.string.book_tts_system_voice_default)
    val categoryOptions = remember(activeCategory, systemVoices, readerSettings.ttsSystemEnginePkg, defaultSystemLabel) {
        when (activeCategory) {
            VoiceCategory.System -> {
                if (systemVoices.isEmpty()) {
                    listOf(
                        VoiceOptionItem(
                            ref = VoiceRef(
                                engineType = TtsEngineType.System,
                                systemEnginePkg = readerSettings.ttsSystemEnginePkg,
                                systemVoiceName = "",
                                label = defaultSystemLabel,
                            ),
                            title = defaultSystemLabel,
                        ),
                    )
                } else {
                    systemVoices.map { sv ->
                        VoiceOptionItem(
                            ref = VoiceRef(
                                engineType = TtsEngineType.System,
                                systemEnginePkg = readerSettings.ttsSystemEnginePkg,
                                systemVoiceName = sv.name,
                                label = sv.displayName,
                            ),
                            title = sv.displayName,
                            meta = sv.localeTag.takeIf { it.isNotBlank() },
                            searchText = "${sv.displayName} ${sv.localeTag} ${sv.name}",
                        )
                    }
                }
            }
            is VoiceCategory.HttpSource -> {
                val src = activeCategory.source
                src.speakers.map { sp ->
                    val meta = buildList {
                        sp.groupName?.takeIf { it.isNotBlank() }?.let(::add)
                        addAll(sp.tags)
                    }.distinct().joinToString(" · ").takeIf { it.isNotBlank() }
                    VoiceOptionItem(
                        ref = VoiceRef(
                            engineType = TtsEngineType.Http,
                            httpSourceId = src.id,
                            httpToneId = sp.toneID,
                            label = "${src.name} · ${sp.speakerName}",
                        ),
                        title = sp.speakerName,
                        meta = meta,
                        groupName = sp.groupName?.takeIf { it.isNotBlank() },
                        searchText = buildString {
                            append(sp.speakerName)
                            append(' ')
                            append(sp.toneID)
                            if (!sp.groupName.isNullOrBlank()) {
                                append(' ')
                                append(sp.groupName)
                            }
                            if (sp.tags.isNotEmpty()) {
                                append(' ')
                                append(sp.tags.joinToString(" "))
                            }
                        },
                    )
                }
            }
            is VoiceCategory.HttpStandalone -> {
                activeCategory.sources.map { src ->
                    VoiceOptionItem(
                        ref = VoiceRef(
                            engineType = TtsEngineType.Http,
                            httpSourceId = src.id,
                            label = src.name,
                        ),
                        title = src.name,
                        meta = src.url.substringAfter("://").substringBefore("/").takeIf { it.isNotBlank() },
                        searchText = src.name,
                    )
                }
            }
        }
    }

    val subGroups = remember(categoryOptions) {
        categoryOptions.mapNotNull { it.groupName }.distinct()
    }

    val filteredOptions = remember(categoryOptions, selectedGroup, query) {
        val q = query.trim()
        categoryOptions.filter { item ->
            val groupMatch = selectedGroup == null || item.groupName == selectedGroup
            val textMatch = q.isEmpty() || item.searchText.contains(q, ignoreCase = true)
            groupMatch && textMatch
        }
    }

    fun selectedCountInCategory(cat: VoiceCategory): Int = chosenMap.values.count { ref ->
        when (cat) {
            VoiceCategory.System -> ref.engineType == TtsEngineType.System
            is VoiceCategory.HttpSource -> ref.engineType == TtsEngineType.Http && ref.httpSourceId == cat.source.id
            is VoiceCategory.HttpStandalone -> ref.engineType == TtsEngineType.Http && cat.sources.any { it.id == ref.httpSourceId }
        }
    }

    XmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                headerContent?.invoke()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categories.forEach { cat ->
                        val baseLabel = when (cat) {
                            VoiceCategory.System -> stringResource(R.string.ai_voice_category_system)
                            is VoiceCategory.HttpSource -> cat.source.name
                            is VoiceCategory.HttpStandalone -> when {
                                cat.sources.size == 1 && multiSpeakerSources.isNotEmpty() -> cat.sources.first().name
                                multiSpeakerSources.isNotEmpty() -> stringResource(R.string.ai_voice_category_http_other)
                                else -> stringResource(R.string.ai_voice_category_http)
                            }
                        }
                        val count = if (multiSelect) selectedCountInCategory(cat) else 0
                        val chipLabel = if (count > 0) {
                            stringResource(R.string.ai_voice_category_selected_count, baseLabel, count)
                        } else {
                            baseLabel
                        }
                        VoiceCategoryChip(
                            label = chipLabel,
                            selected = activeCategory.id == cat.id,
                            onClick = { activeCategoryId = cat.id },
                        )
                    }
                }

                if (categoryOptions.size > 6) {
                    XmTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = stringResource(
                            if (activeCategory is VoiceCategory.System) R.string.book_tts_search_voice
                            else R.string.book_tts_http_search,
                        ),
                        leadingIcon = XmIcons.Outlined.Search,
                        imeAction = ImeAction.Search,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (subGroups.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        VoiceCategoryChip(
                            label = stringResource(R.string.book_tts_http_speaker_all),
                            selected = selectedGroup == null,
                            onClick = { selectedGroup = null },
                        )
                        subGroups.forEach { grp ->
                            VoiceCategoryChip(
                                label = grp,
                                selected = selectedGroup == grp,
                                onClick = { selectedGroup = grp },
                            )
                        }
                    }
                }

                val listState = rememberLazyListState()
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .softPanelEdges(listState),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    if (filteredOptions.isEmpty()) {
                        item(key = "__voice_empty__") {
                            Text(
                                text = stringResource(
                                    if (query.isNotBlank()) R.string.book_tts_http_search_empty
                                    else R.string.ai_voice_picker_empty,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = filteredOptions,
                            key = { idx, item -> "v:$idx:${item.ref.storageKey}" },
                        ) { _, item ->
                            val ref = item.ref
                            val isSelected = ref.storageKey in chosenMap
                            val isTesting = testingKey == ref.storageKey
                            val rowBg = animateUiColor(
                                if (isSelected) scheme.primaryContainer.copy(alpha = 0.55f) else palette.cardSurface,
                                "voicePickerRowBg",
                            )
                            val previewBg = animateUiColor(
                                if (isSelected) scheme.primaryContainer else palette.softSurface,
                                "voicePickerPreviewBg",
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(rowBg)
                                    .quietSelectable(
                                        selected = isSelected,
                                        role = if (multiSelect) Role.Checkbox else Role.RadioButton,
                                        onClick = {
                                            if (multiSelect) {
                                                chosenMap = LinkedHashMap(chosenMap).apply {
                                                    if (isSelected) remove(ref.storageKey) else put(ref.storageKey, ref)
                                                }
                                            } else {
                                                onConfirm(listOf(ref))
                                            }
                                        },
                                    )
                                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (multiSelect) {
                                    VoiceCheckDot(selected = isSelected)
                                } else {
                                    SettingsRadioDot(selected = isSelected)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = item.title,
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) scheme.primary else scheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!item.meta.isNullOrBlank()) {
                                        Text(
                                            text = item.meta,
                                            fontSize = 12.sp,
                                            color = scheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(previewBg)
                                        .quietClickable(enabled = testingKey == null, role = Role.Button) {
                                            scope.launch {
                                                testingKey = ref.storageKey
                                                val sample = resources.getString(R.string.book_tts_preview_sample)
                                                val res = previewVoiceRef(bookManager, readAloud, ref, sample)
                                                testingKey = null
                                                if (res.isFailure) {
                                                    snackbar?.showSnackbar(resources.getString(R.string.book_tts_preview_failed))
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isTesting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = scheme.primary,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = XmIcons.Outlined.PlayArrow,
                                            contentDescription = stringResource(R.string.book_tts_preview),
                                            modifier = Modifier.size(17.dp),
                                            tint = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (multiSelect) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (chosenMap.isNotEmpty()) {
                        SettingsPillButton(
                            label = stringResource(R.string.ai_voice_clear_slot),
                            neutral = true,
                            onClick = { chosenMap = linkedMapOf() },
                        )
                    }
                    SettingsPillButton(
                        label = stringResource(R.string.action_cancel),
                        neutral = true,
                        onClick = onDismiss,
                    )
                }
            } else if (allowClear) {
                SettingsPillButton(
                    label = stringResource(R.string.ai_voice_clear_slot),
                    neutral = true,
                    onClick = { onConfirm(emptyList()) },
                )
            }
        },
        confirmButton = {
            if (multiSelect) {
                SettingsPillButton(
                    label = if (chosenMap.isNotEmpty()) {
                        stringResource(R.string.ai_voice_confirm_count, chosenMap.size)
                    } else {
                        stringResource(R.string.action_confirm)
                    },
                    primary = true,
                    onClick = { onConfirm(chosenMap.values.toList()) },
                )
            } else {
                SettingsPillButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                )
            }
        },
    )
}

@Composable
private fun VoiceCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val palette = rememberSettingsSplicedPalette()
    Surface(
        shape = CircleShape,
        color = if (selected) scheme.primary else palette.cardSurface,
        contentColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
        modifier = Modifier.quietSelectable(selected = selected, role = Role.Tab, onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun VoiceCheckDot(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val borderColor = animateUiColor(if (selected) scheme.primary else scheme.outline, "checkDotBorder")
    val fillColor = animateUiColor(if (selected) scheme.primary else androidx.compose.ui.graphics.Color.Transparent, "checkDotFill")
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(fillColor)
            .border(width = 2.dp, color = borderColor, shape = RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = XmIcons.Outlined.Check,
                contentDescription = null,
                tint = scheme.onPrimary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}
