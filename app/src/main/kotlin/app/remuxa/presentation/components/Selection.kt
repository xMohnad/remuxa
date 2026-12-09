package app.remuxa.presentation.components

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.result.LocalResultEventBus
import app.remuxa.R
import app.remuxa.presentation.theme.LocalIsDarkTheme
import app.remuxa.ui.home.BottomNavVisibilityEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** Manages multi-selection and inclusive range selection over an ordered list of item keys. */
@Stable
class SelectionState<K>(initialKeys: List<K>) {

    private var orderedKeys: List<K> = initialKeys
    private var anchorKey: K? = null

    var selectedKeys: Set<K> by mutableStateOf(emptySet())
        private set

    val isActive: Boolean get() = selectedKeys.isNotEmpty()
    val count: Int get() = selectedKeys.size

    operator fun contains(key: K): Boolean = key in selectedKeys

    internal fun updateKeys(keys: List<K>) {
        orderedKeys = keys
        if (selectedKeys.isNotEmpty()) {
            val validKeys = keys.toSet()
            val prunedKeys = selectedKeys.filterTo(LinkedHashSet()) { it in validKeys }
            if (prunedKeys.size != selectedKeys.size) {
                selectedKeys = prunedKeys
            }
            if (anchorKey != null && anchorKey !in prunedKeys) {
                anchorKey = orderedKeys.lastOrNull { it in prunedKeys }
            }
        }
    }

    fun toggle(key: K) {
        if (key !in orderedKeys) return
        val updatedKeys = selectedKeys.toMutableSet()
        if (updatedKeys.remove(key)) {
            if (anchorKey == key) {
                anchorKey = orderedKeys.lastOrNull { it in updatedKeys }
            }
        } else {
            updatedKeys.add(key)
            anchorKey = key
        }
        selectedKeys = updatedKeys
    }

    fun selectRange(key: K) {
        val targetIndex = orderedKeys.indexOf(key)
        if (targetIndex < 0) return

        val effectiveAnchor = anchorKey?.takeIf { it in selectedKeys }
            ?: orderedKeys.lastOrNull { it in selectedKeys }
        val anchorIndex = effectiveAnchor?.let { orderedKeys.indexOf(it) } ?: -1

        selectedKeys = if (anchorIndex >= 0) {
            val range = minOf(anchorIndex, targetIndex)..maxOf(anchorIndex, targetIndex)
            selectedKeys + orderedKeys.slice(range)
        } else {
            selectedKeys + key
        }
        anchorKey = key
    }

    fun selectAll() {
        selectedKeys = orderedKeys.toSet()
        anchorKey = null
    }

    fun invertSelection() {
        val currentKeys = selectedKeys
        selectedKeys = orderedKeys.filterNotTo(LinkedHashSet()) { it in currentKeys }
        anchorKey = null
    }

    fun clear() {
        selectedKeys = emptySet()
        anchorKey = null
    }
}

@Composable
fun <K> rememberSelectionState(orderedKeys: List<K>): SelectionState<K> {
    val selectionState = remember { SelectionState(orderedKeys) }
    LaunchedEffect(orderedKeys) {
        selectionState.updateKeys(orderedKeys)
    }
    return selectionState
}

/** Handles system back press and hides the phone bottom navigation bar while selection is active. */
@Composable
fun SelectionEffect(
    isActive: Boolean,
    onClear: () -> Unit,
) {
    val resultEventBus = LocalResultEventBus.current

    BackHandler(enabled = isActive, onBack = onClear)

    LaunchedEffect(isActive) {
        resultEventBus.sendResult(BottomNavVisibilityEvent(isVisible = !isActive))
    }

    DisposableEffect(Unit) {
        onDispose { resultEventBus.sendResult(BottomNavVisibilityEvent(isVisible = true)) }
    }
}

@Composable
fun Modifier.selectedBackground(isSelected: Boolean): Modifier {
    if (!isSelected) return this
    val alpha = if (LocalIsDarkTheme.current) 0.16f else 0.22f
    val color = MaterialTheme.colorScheme.secondary.copy(alpha = alpha)
    return drawBehind { drawRect(color) }
}

@Immutable
data class BottomAction(
    val title: String,
    @DrawableRes val icon: Int,
    val tint: Color? = null,
    val onClick: () -> Unit,
)

@Composable
fun invertExcludeBottomAction(
    allExcluded: Boolean,
    onClick: () -> Unit,
): BottomAction = BottomAction(
    title = stringResource(R.string.action_toggle_exclude),
    icon = if (allExcluded) R.drawable.ic_done_all else R.drawable.ic_remove_done,
    onClick = onClick,
)

@Composable
fun editBottomAction(onClick: () -> Unit): BottomAction = BottomAction(
    title = stringResource(R.string.action_edit),
    icon = R.drawable.ic_edit,
    onClick = onClick,
)

@Composable
fun extractBottomAction(onClick: () -> Unit): BottomAction = BottomAction(
    title = stringResource(R.string.action_extract),
    icon = R.drawable.ic_extract,
    onClick = onClick,
)

@Composable
fun SelectionBottomBar(
    isVisible: Boolean,
    actions: List<BottomAction>,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = isVisible && actions.isNotEmpty(),
        enter = expandVertically(expandFrom = Alignment.Bottom),
        exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
    ) {
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        var confirmingIndex by remember(actions.size) { mutableStateOf<Int?>(null) }
        var resetJob by remember { mutableStateOf<Job?>(null) }

        val onLongClickItem: (Int) -> Unit = { index ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            confirmingIndex = index
            resetJob?.cancel()
            resetJob = scope.launch {
                delay(1.seconds)
                if (isActive) confirmingIndex = null
            }
        }

        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large.copy(bottomEnd = ZeroCornerSize, bottomStart = ZeroCornerSize),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier
                    .padding(
                        WindowInsets.navigationBars
                            .only(WindowInsetsSides.Bottom)
                            .asPaddingValues(),
                    )
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            ) {
                actions.forEachIndexed { index, action ->
                    BottomActionButton(
                        action = action,
                        isConfirming = confirmingIndex == index,
                        onLongClick = { onLongClickItem(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.BottomActionButton(
    action: BottomAction,
    isConfirming: Boolean,
    onLongClick: () -> Unit,
) {
    val animatedWeight by animateFloatAsState(
        targetValue = if (isConfirming) 2f else 1f,
        label = "bottomActionWeight",
    )
    Box(
        modifier = Modifier
            .size(48.dp)
            .weight(animatedWeight)
            .combinedClickable(
                interactionSource = null,
                indication = ripple(bounded = false),
                onLongClick = onLongClick,
                onClick = action.onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(action.icon),
                contentDescription = action.title,
                tint = action.tint ?: LocalContentColor.current,
            )
            AnimatedVisibility(
                visible = isConfirming,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Text(
                    text = action.title,
                    overflow = TextOverflow.Visible,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
