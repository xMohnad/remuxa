package app.remuxa.presentation.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.remuxa.R

/**
 * Shared screen scaffold for selectable media collections (tracks, attachments, chapters).
 * Handles selection state, selection-mode AppBar, bottom action bar, and back-button dismissal.
 */
@Composable
fun <T, K> MediaCollectionScaffold(
    title: String,
    isModified: Boolean,
    addActionTitle: String,
    onAdd: () -> Unit,
    items: List<T>,
    key: (T) -> K,
    snackbarHostState: SnackbarHostState,
    bottomActions: @Composable (selectedItems: List<T>, clearSelection: () -> Unit) -> List<BottomAction>,
    content: @Composable (contentPadding: PaddingValues, selection: SelectionState<K>) -> Unit,
) {
    val selection = rememberSelectionState(remember(items) { items.map(key) })

    SelectionEffect(isActive = selection.isActive, onClear = selection::clear)

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                titleContent = { ModifiedAppBarTitle(title, isModified) },
                actions = {
                    AppBarActions(
                        listOf(
                            AppBarAction(
                                title = addActionTitle,
                                icon = R.drawable.ic_add,
                                onClick = onAdd,
                            ),
                        ),
                    )
                },
                selectionCount = selection.count,
                onClearSelection = selection::clear,
                selectionActions = {
                    SelectionAppBarActions(
                        onSelectAll = selection::selectAll,
                        onInvertSelection = selection::invertSelection,
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            val selectedItems = items.filter { key(it) in selection }
            val actions = if (selectedItems.isEmpty()) {
                emptyList()
            } else {
                bottomActions(selectedItems, selection::clear)
            }
            SelectionBottomBar(
                isVisible = selection.isActive,
                actions = actions,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        content(contentPadding, selection)
    }
}

/** Convenience overload of [MediaCollectionScaffold] that renders a [MediaList] directly. */
@Composable
fun <T, K : Any> MediaListScaffold(
    title: String,
    isModified: Boolean,
    addActionTitle: String,
    onAdd: () -> Unit,
    items: List<T>,
    key: (T) -> K,
    @DrawableRes emptyIcon: Int,
    emptyTitle: String,
    snackbarHostState: SnackbarHostState,
    bottomActions: @Composable (selectedItems: List<T>, clearSelection: () -> Unit) -> List<BottomAction>,
    listState: LazyListState = rememberLazyListState(),
    itemContent: @Composable LazyItemScope.(item: T, selection: SelectionState<K>) -> Unit,
) {
    MediaCollectionScaffold(
        title = title,
        isModified = isModified,
        addActionTitle = addActionTitle,
        onAdd = onAdd,
        items = items,
        key = key,
        snackbarHostState = snackbarHostState,
        bottomActions = bottomActions,
    ) { contentPadding, selection ->
        MediaList(
            items = items,
            key = key,
            emptyIcon = emptyIcon,
            emptyTitle = emptyTitle,
            contentPadding = contentPadding,
            listState = listState,
        ) { item ->
            itemContent(item, selection)
        }
    }
}
