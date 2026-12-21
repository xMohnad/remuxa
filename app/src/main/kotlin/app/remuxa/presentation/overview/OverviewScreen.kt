package app.remuxa.presentation.overview

import android.content.ClipData
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.remuxa.R
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.mkmedia.MediaInfo
import app.remuxa.presentation.components.AppBar
import app.remuxa.presentation.components.AppBarAction
import app.remuxa.presentation.components.AppBarActions
import app.remuxa.presentation.components.FormDialog
import app.remuxa.presentation.components.FormField
import app.remuxa.presentation.components.ModifiedAppBarTitle
import app.remuxa.presentation.components.Scaffold
import app.remuxa.presentation.components.SectionCard
import app.remuxa.presentation.components.SmallIconAction
import app.remuxa.presentation.components.formatTimecode
import app.remuxa.presentation.util.plus
import kotlinx.coroutines.launch

@Composable
fun OverviewScreen(
    info: MediaInfo,
    trackCount: Int,
    chapterCount: Int,
    attachmentCount: Int,
    dumpText: String,
    isModified: Boolean,
    snackbarHostState: SnackbarHostState,
    onUpdateTitle: (title: String) -> Unit,
    onOpenFile: () -> Unit,
    onSaveCopy: () -> Unit,
    onOpenSettings: () -> Unit,
    onCopied: () -> Unit,
) {
    var isEditingTitle by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                titleContent = { ModifiedAppBarTitle(stringResource(R.string.tab_overview), isModified) },
                actions = {
                    AppBarActions(
                        listOf(
                            AppBarAction(
                                title = stringResource(R.string.action_open_file),
                                icon = R.drawable.ic_open_file,
                                onClick = onOpenFile,
                            ),
                            AppBarAction(
                                title = stringResource(R.string.action_save_copy),
                                icon = R.drawable.ic_save,
                                onClick = onSaveCopy,
                            ),
                            AppBarAction(
                                title = stringResource(R.string.action_settings),
                                icon = R.drawable.ic_settings,
                                onClick = onOpenSettings,
                            ),
                        ),
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        OverviewContent(
            info = info,
            trackCount = trackCount,
            chapterCount = chapterCount,
            attachmentCount = attachmentCount,
            dumpText = dumpText,
            contentPadding = contentPadding,
            onClickEditTitle = { isEditingTitle = true },
            onCopied = onCopied,
        )
    }

    if (isEditingTitle) {
        var title by rememberSaveable { mutableStateOf(info.title) }
        FormDialog(
            title = stringResource(R.string.title_label),
            onDismiss = { isEditingTitle = false },
            onConfirm = {
                onUpdateTitle(title.trim())
                isEditingTitle = false
            },
        ) {
            FormField(title, { title = it }, stringResource(R.string.title_label))
        }
    }
}

@Composable
private fun OverviewContent(
    info: MediaInfo,
    trackCount: Int,
    chapterCount: Int,
    attachmentCount: Int,
    dumpText: String,
    contentPadding: PaddingValues,
    onClickEditTitle: () -> Unit,
    onCopied: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding + PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard(contentSpacing = 12.dp) {
                Text(
                    text = info.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.title_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = info.title.ifBlank { stringResource(R.string.untitled) },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    SmallIconAction(
                        icon = R.drawable.ic_edit,
                        contentDescription = stringResource(R.string.action_edit),
                        onClick = onClickEditTitle,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(modifier = Modifier.fillMaxWidth()) {
                    OverviewStatItem(
                        value = if (info.durationMs > 0L) {
                            formatTimecode(info.durationMs, includeMillis = false)
                        } else {
                            "-"
                        },
                        label = stringResource(R.string.duration_label),
                        modifier = Modifier.weight(1f),
                    )
                    OverviewStatItem(
                        trackCount.toString(),
                        stringResource(R.string.tab_tracks),
                        Modifier.weight(1f),
                    )
                    OverviewStatItem(
                        attachmentCount.toString(),
                        stringResource(R.string.tab_attachments),
                        Modifier.weight(1f),
                    )
                    OverviewStatItem(
                        chapterCount.toString(),
                        stringResource(R.string.tab_chapters),
                        Modifier.weight(1f),
                    )
                }
            }
        }

        item { TechnicalDetailsCard(dumpText, onCopied) }
    }
}

@Composable
private fun OverviewStatItem(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TechnicalDetailsCard(dumpText: String, onCopied: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val preferences = LocalAppPreferences.current
    val defaultWrapDetails by preferences.defaultWrapDetails.state.collectAsState()
    var appliedDefaultWrap by rememberSaveable { mutableStateOf(defaultWrapDetails) }
    var isWrapEnabled by rememberSaveable { mutableStateOf(defaultWrapDetails) }
    if (appliedDefaultWrap != defaultWrapDetails) {
        appliedDefaultWrap = defaultWrapDetails
        isWrapEnabled = defaultWrapDetails
    }

    SectionCard(contentSpacing = 10.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.details_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconToggleButton(
                    checked = isWrapEnabled,
                    onCheckedChange = { isWrapEnabled = it },
                    modifier = Modifier.size(36.dp),
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_wrap_text),
                        contentDescription = stringResource(R.string.action_wrap_lines),
                        modifier = Modifier.size(20.dp),
                    )
                }
                SmallIconAction(
                    icon = R.drawable.ic_copy,
                    contentDescription = stringResource(R.string.action_copy),
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, dumpText)))
                        }
                        onCopied()
                    },
                )
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SelectionContainer {
                    Text(
                        text = dumpText.ifBlank { "-" },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            textDirection = TextDirection.Ltr,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isWrapEnabled) {
                                    Modifier
                                } else {
                                    Modifier.horizontalScroll(rememberScrollState())
                                },
                            )
                            .padding(12.dp),
                    )
                }
            }
        }
    }
}
