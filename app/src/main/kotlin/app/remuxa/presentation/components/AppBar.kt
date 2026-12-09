package app.remuxa.presentation.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.remuxa.R

@Composable
fun AppBar(
    title: String?,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    subtitle: String? = null,
    navigateUp: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    selectionCount: Int = 0,
    onClearSelection: () -> Unit = {},
    selectionActions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    AppBar(
        titleContent = { AppBarTitle(title, subtitle = subtitle) },
        modifier = modifier,
        backgroundColor = backgroundColor,
        navigateUp = navigateUp,
        actions = actions,
        selectionCount = selectionCount,
        onClearSelection = onClearSelection,
        selectionActions = selectionActions,
        scrollBehavior = scrollBehavior,
    )
}

@Composable
fun AppBar(
    titleContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    navigateUp: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    selectionCount: Int = 0,
    onClearSelection: () -> Unit = {},
    selectionActions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val isSelectionMode = selectionCount > 0
    Column(modifier = modifier) {
        TopAppBar(
            navigationIcon = {
                when {
                    isSelectionMode -> {
                        IconButton(onClick = onClearSelection) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.action_cancel),
                            )
                        }
                    }
                    navigateUp != null -> {
                        IconButton(onClick = navigateUp) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.action_navigate_up),
                            )
                        }
                    }
                }
            },
            title = {
                if (isSelectionMode) {
                    AppBarTitle(selectionCount.toString())
                } else {
                    titleContent()
                }
            },
            actions = {
                if (isSelectionMode) {
                    selectionActions()
                } else {
                    actions()
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backgroundColor ?: MaterialTheme.colorScheme.surfaceColorAtElevation(
                    elevation = if (isSelectionMode) 3.dp else 0.dp,
                ),
            ),
            scrollBehavior = scrollBehavior,
        )
    }
}

@Composable
fun AppBarTitle(
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Column(modifier = modifier) {
        title?.let {
            Text(
                text = it,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        subtitle?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.basicMarquee(
                    repeatDelayMillis = 2_000,
                ),
            )
        }
    }
}

@Composable
fun ModifiedAppBarTitle(title: String, isModified: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppBarTitle(title, modifier = Modifier.weight(1f, fill = false))
        if (isModified) ModifiedBadge()
    }
}

data class AppBarAction(
    val title: String,
    @DrawableRes val icon: Int,
    val iconTint: Color? = null,
    val onClick: () -> Unit,
    val isEnabled: Boolean = true,
)

@Composable
fun AppBarActions(actions: List<AppBarAction>) {
    actions.forEach { action ->
        IconButton(onClick = action.onClick, enabled = action.isEnabled) {
            Icon(
                painter = painterResource(action.icon),
                contentDescription = action.title,
                tint = action.iconTint ?: LocalContentColor.current,
            )
        }
    }
}

@Composable
fun SelectionAppBarActions(
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
) {
    AppBarActions(
        listOf(
            AppBarAction(
                title = stringResource(R.string.action_select_all),
                icon = R.drawable.ic_select_all,
                onClick = onSelectAll,
            ),
            AppBarAction(
                title = stringResource(R.string.action_invert_selection),
                icon = R.drawable.ic_flip_to_back,
                onClick = onInvertSelection,
            ),
        ),
    )
}
