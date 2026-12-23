package io.github.marckuku.listentime.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val FloatingSheetMaxWidth = 480.dp
private val FloatingSheetShape = RoundedCornerShape(28.dp)

/**
 * A modal bottom sheet whose text follows the size picked in 设置.
 *
 * When [floating] is true, the sheet renders as a static Liquid Glass inset card (8 dp horizontal margin, rounded on
 * all four corners, soft diffused shadow, 1 px specular top rim, sitting cleanly above the bottom safe area) without
 * a redundant drag handle bar while keeping [ModalBottomSheet]'s scrim, swipe-to-dismiss, and predictive back gestures.
 */
@Composable
@ExperimentalMaterial3Api
fun XmSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    sheetGesturesEnabled: Boolean = true,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.modalWindowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    floating: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val resolvedMaxWidth = if (floating && sheetMaxWidth == BottomSheetDefaults.SheetMaxWidth) {
        FloatingSheetMaxWidth
    } else {
        sheetMaxWidth
    }
    XmSheetWindow {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            sheetState = sheetState,
            sheetMaxWidth = resolvedMaxWidth,
            sheetGesturesEnabled = sheetGesturesEnabled,
            shape = if (floating) RectangleShape else shape,
            containerColor = if (floating) Color.Transparent else containerColor,
            contentColor = contentColor,
            tonalElevation = if (floating) 0.dp else tonalElevation,
            scrimColor = scrimColor,
            dragHandle = if (floating) null else dragHandle,
            contentWindowInsets = if (floating) ({ WindowInsets(0, 0, 0, 0) }) else contentWindowInsets,
            properties = properties,
        ) {
            XmSheetTextScale {
                if (floating) {
                    val scheme = MaterialTheme.colorScheme
                    val isDark = scheme.surface.luminance() < 0.5f
                    val topRim = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.94f)
                    val borderStroke = BorderStroke(
                        0.5.dp,
                        if (isDark) Color.Black.copy(alpha = 0.45f) else scheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                contentWindowInsets().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Vertical),
                            )
                            .padding(horizontal = 8.dp)
                            .padding(top = 8.dp, bottom = 10.dp),
                        shape = FloatingSheetShape,
                        color = containerColor,
                        contentColor = contentColor,
                        tonalElevation = tonalElevation,
                        shadowElevation = 16.dp,
                        border = borderStroke,
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .drawWithContent {
                                    drawContent()
                                    val inset = 24.dp.toPx().coerceAtMost(size.width / 4f)
                                    val y = 0.75.dp.toPx()
                                    drawLine(
                                        color = topRim,
                                        start = Offset(inset, y),
                                        end = Offset(size.width - inset, y),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                },
                        ) {
                            content()
                        }
                    }
                } else {
                    content()
                }
            }
        }
    }
}

/**
 * Right-anchored floating glass side sheet for large-screen list/queue panels (`400dp` wide, 28dp rounded corners,
 * specular top rim, scrim dismissal, and full text-scale alignment).
 */
@Composable
fun XmSideSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 400.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = contentColorFor(containerColor),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val topRim = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.94f)
    val borderStroke = BorderStroke(
        0.5.dp,
        if (isDark) Color.Black.copy(alpha = 0.45f) else scheme.outlineVariant.copy(alpha = 0.45f),
    )
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        XmSheetTextScale {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissRequest,
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    modifier = modifier
                        .width(width)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                    shape = FloatingSheetShape,
                    color = containerColor,
                    contentColor = contentColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 18.dp,
                    border = borderStroke,
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                drawContent()
                                val inset = 24.dp.toPx().coerceAtMost(size.width / 4f)
                                val y = 0.75.dp.toPx()
                                drawLine(
                                    color = topRim,
                                    start = Offset(inset, y),
                                    end = Offset(size.width - inset, y),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            },
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * Unified v4.0 floating glass dialog card (`28.dp` rounded neutral surface, hairline border, specular top rim,
 * crisp typography) whose text follows the size picked in 设置.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XmAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.4f
    val defaultShape = AlertDialogDefaults.shape
    val defaultContainer = AlertDialogDefaults.containerColor
    val resolvedShape = if (shape == defaultShape) FloatingSheetShape else shape
    val resolvedContainer = if (containerColor == defaultContainer) {
        if (isDark) Color(0xFF1C1F26) else Color.White
    } else {
        containerColor
    }
    val topRim = if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.94f)
    val borderStroke = BorderStroke(
        0.5.dp,
        if (isDark) Color.White.copy(alpha = 0.08f) else scheme.outlineVariant.copy(alpha = 0.45f),
    )

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            securePolicy = properties.securePolicy,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = properties.decorFitsSystemWindows,
        ),
    ) {
        XmSheetTextScale {
            Surface(
                modifier = modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(min = 280.dp, max = 380.dp)
                    .fillMaxWidth(),
                shape = resolvedShape,
                color = resolvedContainer,
                contentColor = contentColorFor(resolvedContainer),
                tonalElevation = if (containerColor == defaultContainer) 0.dp else tonalElevation,
                shadowElevation = 16.dp,
                border = borderStroke,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawWithContent {
                            drawContent()
                            val inset = 24.dp.toPx().coerceAtMost(size.width / 4f)
                            val y = 0.75.dp.toPx()
                            drawLine(
                                color = topRim,
                                start = Offset(inset, y),
                                end = Offset(size.width - inset, y),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (icon != null) {
                        Box(
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                            contentAlignment = Alignment.Center,
                        ) {
                            CompositionLocalProvider(LocalContentColor provides iconContentColor) {
                                icon()
                            }
                        }
                    }
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                            ProvideTextStyle(
                                MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 17.sp,
                                    lineHeight = 23.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(if (icon != null) Alignment.CenterHorizontally else Alignment.Start),
                                ) {
                                    title()
                                }
                            }
                        }
                    }
                    if (text != null) {
                        CompositionLocalProvider(LocalContentColor provides textContentColor) {
                            ProvideTextStyle(
                                MaterialTheme.typography.bodyMedium.copy(
                                    lineHeight = 20.sp,
                                ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f, fill = false),
                                ) {
                                    text()
                                }
                            }
                        }
                    }
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
