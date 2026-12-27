package app.foundation.app

import androidx.navigation3.runtime.NavKey
import app.foundation.feature.notes.notesPlaces
import app.foundation.feature.settings.settingsPlaces
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** The places of every feature, so that the open ones can be saved. Add those of a new feature here. */
val places = SerializersModule {
    polymorphic(NavKey::class) {
        notesPlaces()
        settingsPlaces()
    }
}
