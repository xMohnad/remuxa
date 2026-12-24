package app.remuxa.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavKey
import app.remuxa.R
import kotlinx.serialization.Serializable

@Serializable
sealed interface HomeTab : NavKey {

    @Composable
    fun options(): TabOptions

    @Serializable
    data object Overview : HomeTab {
        @Composable
        override fun options(): TabOptions =
            TabOptions(
                title = stringResource(R.string.tab_overview),
                icon = painterResource(R.drawable.ic_info),
            )
    }

    @Serializable
    data object Tracks : HomeTab {
        @Composable
        override fun options(): TabOptions =
            TabOptions(
                title = stringResource(R.string.tab_tracks),
                icon = painterResource(R.drawable.ic_tracks),
            )
    }

    @Serializable
    data object Attachments : HomeTab {
        @Composable
        override fun options(): TabOptions =
            TabOptions(
                title = stringResource(R.string.tab_attachments),
                icon = painterResource(R.drawable.ic_attachment),
            )
    }

    @Serializable
    data object Chapters : HomeTab {
        @Composable
        override fun options(): TabOptions =
            TabOptions(
                title = stringResource(R.string.tab_chapters),
                icon = painterResource(R.drawable.ic_chapters),
            )
    }
}

data class TabOptions(
    val title: String,
    val icon: Painter,
)
