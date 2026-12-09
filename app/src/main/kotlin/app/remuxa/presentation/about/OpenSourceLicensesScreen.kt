package app.remuxa.presentation.about

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.remuxa.R
import app.remuxa.mkmedia.MkMediaNative
import app.remuxa.presentation.components.AppBar
import app.remuxa.presentation.components.Scaffold
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.variant.LibraryDetailMode

private const val FFMPEG_UNIQUE_ID = "org.ffmpeg:ffmpeg"

@Composable
fun OpenSourceLicensesScreen(onNavigateUp: () -> Unit) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.about_licenses),
                navigateUp = onNavigateUp,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        val libraries by produceLibraries(R.raw.aboutlibraries)
        val ffmpegVersion = remember { MkMediaNative.nativeFfmpegVersion() }
        val displayed = remember(libraries) { libraries?.withFfmpegVersion(ffmpegVersion) }
        LibrariesContainer(
            libraries = displayed,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            detailMode = LibraryDetailMode.Sheet,
        )
    }
}

private fun Libs.withFfmpegVersion(version: String): Libs = copy(
    libraries = libraries.map {
        if (it.uniqueId == FFMPEG_UNIQUE_ID) it.copy(artifactVersion = version) else it
    },
)
