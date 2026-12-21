package app.remuxa.presentation.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.remuxa.R
import me.saket.swipe.SwipeAction
import me.saket.swipe.SwipeableActionsBox

private val SWIPE_ACTION_THRESHOLD = 56.dp

/** Wraps [MediaItemCard] with left/right swipe actions and click/long-press selection handling. */
@Composable
fun <K> SwipeableMediaCard(
    @DrawableRes icon: Int,
    title: String,
    itemKey: K,
    selection: SelectionState<K>,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 1,
    monospaceSubtitle: Boolean = false,
    isExcluded: Boolean = false,
    elevation: Dp = 1.dp,
    isSwipeEnabled: Boolean = !selection.isActive,
    startAction: SwipeAction? = null,
    endAction: SwipeAction? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    badges: @Composable () -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val physicalStartAction = if (isRtl) endAction else startAction
    val physicalEndAction = if (isRtl) startAction else endAction

    // me.saket.swipe computes physical coordinates in ActionIconBox and places them
    // with placeRelative(), which mirrors icons off-screen in RTL.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        SwipeableActionsBox(
            modifier = modifier.clip(CardDefaults.elevatedShape),
            startActions = if (isSwipeEnabled && physicalStartAction != null) {
                listOf(physicalStartAction)
            } else {
                emptyList()
            },
            endActions = if (isSwipeEnabled && physicalEndAction != null) {
                listOf(physicalEndAction)
            } else {
                emptyList()
            },
            swipeThreshold = SWIPE_ACTION_THRESHOLD,
            backgroundUntilSwipeThreshold = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                MediaItemCard(
                    icon = icon,
                    title = title,
                    subtitle = subtitle,
                    subtitleMaxLines = subtitleMaxLines,
                    monospaceSubtitle = monospaceSubtitle,
                    isExcluded = isExcluded,
                    isSelected = itemKey in selection,
                    elevation = elevation,
                    onClick = { if (selection.isActive) selection.toggle(itemKey) },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        selection.selectRange(itemKey)
                    },
                    trailing = trailing,
                    badges = badges,
                )
            }
        }
    }
}

@Composable
fun cardSwipeAction(
    @DrawableRes icon: Int,
    contentDescription: String,
    background: Color,
    isUndo: Boolean = false,
    onSwipe: () -> Unit,
): SwipeAction {
    val layoutDirection = LocalLayoutDirection.current
    return SwipeAction(
        icon = {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = contentDescription,
                    tint = contentColorFor(background),
                    modifier = Modifier.padding(16.dp),
                )
            }
        },
        background = background,
        isUndo = isUndo,
        onSwipe = onSwipe,
    )
}

@Composable
fun excludeSwipeAction(
    isExcluded: Boolean,
    onSwipe: () -> Unit,
): SwipeAction = cardSwipeAction(
    icon = if (isExcluded) R.drawable.ic_check else R.drawable.ic_remove_done,
    contentDescription = stringResource(if (isExcluded) R.string.action_include else R.string.action_exclude),
    background = if (isExcluded) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    },
    isUndo = isExcluded,
    onSwipe = onSwipe,
)

@Composable
fun editSwipeAction(onSwipe: () -> Unit): SwipeAction = cardSwipeAction(
    icon = R.drawable.ic_edit,
    contentDescription = stringResource(R.string.action_edit),
    background = MaterialTheme.colorScheme.primaryContainer,
    onSwipe = onSwipe,
)
