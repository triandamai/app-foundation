package app.foundation.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

internal actual val touchDevice = false

@Composable
internal actual fun prefersReducedMotion(): Boolean = false

@Composable
internal actual fun SystemBars(dark: Boolean) = Unit

actual object AppLanguage {
    private val ofDevice = Locale.getDefault()
    private val local = staticCompositionLocalOf { ofDevice.language }

    actual val current: String
        @Composable get() = local.current

    @Composable
    actual infix fun provides(language: String?): ProvidedValue<*> {
        val locale = language?.let(Locale::forLanguageTag) ?: ofDevice
        Locale.setDefault(locale)
        return local provides locale.language
    }
}
