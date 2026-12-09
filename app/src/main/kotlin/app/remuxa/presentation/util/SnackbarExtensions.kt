package app.remuxa.presentation.util

import androidx.compose.material3.SnackbarHostState

/** Dismisses any visible snackbar before displaying [message]. */
suspend fun SnackbarHostState.showReplacing(message: String) {
    currentSnackbarData?.dismiss()
    showSnackbar(message)
}
