package app.remuxa.presentation.about

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.remuxa.BuildConfig
import app.remuxa.R
import app.remuxa.presentation.components.AppBar
import app.remuxa.presentation.components.Scaffold
import app.remuxa.presentation.settings.components.SettingsDivider
import app.remuxa.presentation.settings.components.SettingsNavigationRow
import app.remuxa.presentation.settings.components.SettingsValueRow
import app.remuxa.presentation.util.plus
import app.remuxa.presentation.util.showReplacing
import kotlinx.coroutines.launch

const val REPO_URL = "https://github.com/xMohnad/remuxa"

@Composable
fun AboutScreen(
    onNavigateUp: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val openLinkError = stringResource(R.string.error_open_link)

    val openUrl: (String) -> Unit = { url ->
        try {
            uriHandler.openUri(url)
        } catch (_: Exception) {
            scope.launch { snackbarHostState.showReplacing(openLinkError) }
        }
    }

    val buildTypeLabel = if (BuildConfig.DEBUG) "Debug" else "Stable"
    val versionSummary = "$buildTypeLabel ${BuildConfig.VERSION_NAME}"

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.settings_category_about),
                navigateUp = onNavigateUp,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item {
                AboutLogoHeader()
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 1.dp,
                ) {
                    Column {
                        SettingsValueRow(
                            icon = R.drawable.ic_info,
                            title = stringResource(R.string.about_version),
                            subtitle = versionSummary,
                            onClick = {},
                        )
                        SettingsDivider()
                        SettingsNavigationRow(
                            icon = R.drawable.ic_license,
                            title = stringResource(R.string.about_licenses),
                            onClick = onOpenLicenses,
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AboutLinkIcon(
                        icon = R.drawable.ic_github,
                        contentDescription = stringResource(R.string.about_repository),
                        onClick = { openUrl(REPO_URL) },
                    )
                    AboutLinkIcon(
                        icon = R.drawable.ic_bug_report,
                        contentDescription = stringResource(R.string.about_issues),
                        onClick = { openUrl("${REPO_URL}/issues") },
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutLogoHeader() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_remuxa),
            contentDescription = stringResource(R.string.app_name),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(64.dp),
        )
    }
}

@Composable
private fun AboutLinkIcon(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}
