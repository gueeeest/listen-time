package io.github.marckuku.listentime.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

/** How far a card shrinks while it is held. */
private const val PressedScale = 0.96f

/**
 * The press effect for cards and tiles: no ripple, the element shrinks a little while held and springs back on release.
 * Without animations it stays still. List rows stay flat without ripple via [quietClickable]. A 48dp touch target is the caller's job.
 */
fun Modifier.pressable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    debounceMs: Long = 0L,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val animated = rememberAnimationsEnabled()
    val guardedClick = if (debounceMs > 0L) rememberSingleClick(debounceMs, onClick) else onClick
    val scale by animateFloatAsState(
        targetValue = if (pressed && animated) PressedScale else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "press",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onLongClick = onLongClick,
            onClick = guardedClick,
        )
}

/**
 * Clickable modifier with no Material ripple, keeping UI chrome and list rows clean.
 */
fun Modifier.quietClickable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onLongClick: (() -> Unit)? = null,
    debounceMs: Long = 0L,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val guardedClick = if (debounceMs > 0L) rememberSingleClick(debounceMs, onClick) else onClick
    if (onLongClick != null) {
        combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onLongClick = onLongClick,
            onClick = guardedClick,
        )
    } else {
        clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onClick = guardedClick,
        )
    }
}

/**
 * Selectable modifier with no Material ripple for tabs, swatches, and tonal choice tiles.
 */
fun Modifier.quietSelectable(
    selected: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = composed {
    selectable(
        selected = selected,
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        enabled = enabled,
        role = role,
        onClick = onClick,
    )
}

/**
 * Toggleable modifier with no Material ripple for rows whose switch or checkbox carries the feedback.
 */
fun Modifier.quietToggleable(
    value: Boolean,
    enabled: Boolean = true,
    role: Role? = Role.Switch,
    onValueChange: (Boolean) -> Unit,
): Modifier = composed {
    toggleable(
        value = value,
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        enabled = enabled,
        role = role,
        onValueChange = onValueChange,
    )
}
