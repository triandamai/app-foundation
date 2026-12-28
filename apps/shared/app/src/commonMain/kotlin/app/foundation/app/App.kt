package app.foundation.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.foundation.app.resources.*
import app.foundation.designsystem.Icons
import app.foundation.designsystem.Motion
import app.foundation.designsystem.Tab
import app.foundation.designsystem.Ui
import app.foundation.designsystem.UiTabs
import app.foundation.designsystem.UiTheme
import app.foundation.designsystem.WideFrom
import app.foundation.driver.Driver
import app.foundation.feature.account.SignInRoute
import app.foundation.feature.notes.NoNoteScreen
import app.foundation.feature.notes.NotesPlace
import app.foundation.feature.notes.NotesToast
import app.foundation.feature.notes.NotesViewModel
import app.foundation.feature.notes.notesEntries
import app.foundation.feature.settings.Appearance
import app.foundation.feature.settings.SettingsPlace
import app.foundation.feature.settings.settingsEntries
import app.foundation.navigation.Navigator
import app.foundation.navigation.TwoPanes
import app.foundation.navigation.rememberNavigator
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.dsl.koinApplication

@Composable
fun App(driver: Driver) {
    val koin = remember(driver) { koinApplication { modules(appModules(driver)) } }
    KoinIsolatedContext(koin) {
        val appearance = koinInject<Appearance>()
        val theme by appearance.theme.collectAsStateWithLifecycle()
        val language by appearance.language.collectAsStateWithLifecycle()
        val status by driver.status.collectAsStateWithLifecycle()
        // Nothing of one person is left on screen for the next.
        key(status.signed_in) {
            // Outside the theme, which draws everything anew in another language.
            val navigator = rememberNavigator(NotesPlace, places)
            OwnViewModels {
                UiTheme(theme, language) {
                    Box {
                        if (status.signed_in) SignedIn(navigator) else SignInRoute()
                        DevToolsOverlay()
                    }
                }
            }
        }
    }
}

/** View models made inside are cleared when it leaves the screen. */
@Composable
private fun OwnViewModels(content: @Composable () -> Unit) {
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

@Composable
private fun SignedIn(navigator: Navigator) {
    val notes = koinViewModel<NotesViewModel>()
    val state by notes.state.collectAsStateWithLifecycle()
    val tabs = listOf<Tab<NavKey>>(
        Tab(NotesPlace, stringResource(Res.string.notes), Icons.Notes, badge = state.refusedChanges),
        Tab(SettingsPlace, stringResource(Res.string.settings), Icons.Settings),
    )
    Box {
        UiTabs(tabs, navigator.tab, navigator::tab, barShown = navigator.top == navigator.tab) { Places(navigator, notes) }
        NotesToast(notes)
    }
}

@Composable
private fun Places(navigator: Navigator, notes: NotesViewModel) = BoxWithConstraints {
    // Without the rail, there is still room for two.
    val wide = maxWidth >= WideFrom - 240.dp
    val motion = if (Ui.reducedMotion) 0 else 1
    val forward = fadeIn(tween(Motion.durBase)) + slideInHorizontally(tween(Motion.durBase, easing = Motion.easeOut)) { it / 8 * motion } togetherWith
        fadeOut(tween(Motion.durFast))
    val back = fadeIn(tween(Motion.durBase)) togetherWith
        fadeOut(tween(Motion.durFast)) + slideOutHorizontally(tween(Motion.durBase, easing = Motion.easeOut)) { it / 8 * motion }
    val tab = EnterTransition.None togetherWith ExitTransition.None

    NavDisplay(
        backStack = navigator.places,
        onBack = navigator::back,
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        sceneStrategies = if (wide) listOf(TwoPanes { NoNoteScreen() }) else emptyList(),
        transitionSpec = { if (navigator.places.size == 1) tab else forward },
        popTransitionSpec = { back },
        predictivePopTransitionSpec = { back },
        entryProvider = entryProvider {
            notesEntries(navigator, notes, beside = wide)
            settingsEntries(navigator)
        },
    )
}
