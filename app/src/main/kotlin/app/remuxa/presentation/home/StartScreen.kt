package app.remuxa.presentation.home

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.remuxa.R
import app.remuxa.presentation.components.AppBar
import app.remuxa.presentation.components.AppBarAction
import app.remuxa.presentation.components.AppBarActions
import app.remuxa.presentation.components.EmptyStateView
import app.remuxa.presentation.components.IconTextButton
import app.remuxa.presentation.components.LoadingScreen
import app.remuxa.presentation.components.Scaffold

@Composable
fun StartScreen(
    isLoading: Boolean,
    snackbarHostState: SnackbarHostState,
    onOpenFile: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.app_name),
                actions = {
                    AppBarActions(
                        listOf(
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
        if (isLoading) {
            LoadingScreen(Modifier.padding(contentPadding))
        } else {
            EmptyStateView(
                icon = R.drawable.ic_movie,
                title = stringResource(R.string.empty_title),
                modifier = Modifier.padding(contentPadding),
                action = {
                    IconTextButton(
                        icon = R.drawable.ic_open_file,
                        text = stringResource(R.string.action_open_file),
                        onClick = onOpenFile,
                        isFilled = true,
                    )
                },
            )
        }
    }
}
