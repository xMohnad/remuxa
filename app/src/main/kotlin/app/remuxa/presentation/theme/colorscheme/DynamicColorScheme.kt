package app.remuxa.presentation.theme.colorscheme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme

internal class DynamicColorScheme(private val context: Context) : BaseColorScheme() {
    override val darkScheme: ColorScheme
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicDarkColorScheme(context)
        } else {
            RemuxaColorScheme.darkScheme
        }

    override val lightScheme: ColorScheme
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicLightColorScheme(context)
        } else {
            RemuxaColorScheme.lightScheme
        }
}
