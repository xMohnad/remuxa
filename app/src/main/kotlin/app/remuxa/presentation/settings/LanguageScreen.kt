package app.remuxa.presentation.settings

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.remuxa.R
import app.remuxa.data.preferences.LocalAppPreferences
import app.remuxa.presentation.components.AppBar
import app.remuxa.presentation.components.Scaffold
import app.remuxa.presentation.settings.components.SettingsDivider
import app.remuxa.presentation.util.plus
import app.remuxa.util.getCurrentAppLocaleTag
import app.remuxa.util.getSupportedLocales
import app.remuxa.util.setAppLocaleTag

@Composable
fun LanguageScreen(onNavigateUp: () -> Unit) {
    val context = LocalContext.current
    val preferences = LocalAppPreferences.current
    val locales = remember(context) { context.getSupportedLocales() }
    val activeTag = remember(context) { context.getCurrentAppLocaleTag(preferences) }

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.pref_app_language),
                navigateUp = onNavigateUp,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(16.dp),
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 1.dp,
                ) {
                    Column {
                        locales.forEachIndexed { index, locale ->
                            val isSelected = locale.tag.equals(activeTag, ignoreCase = true) ||
                                (locale.tag.isEmpty() && activeTag.isEmpty())
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val shouldRecreate = context.setAppLocaleTag(locale.tag, preferences)
                                        if (shouldRecreate) {
                                            (context as? Activity)?.recreate()
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = locale.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isSelected) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Medium
                                        },
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                    locale.nativeDisplayName?.let { localized ->
                                        Text(
                                            text = localized,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            if (index < locales.lastIndex) SettingsDivider()
                        }
                    }
                }
            }
        }
    }
}
