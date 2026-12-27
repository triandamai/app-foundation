@file:OptIn(ExperimentalUuidApi::class)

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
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
import app.foundation.feature.account.SignInScreen
import app.foundation.feature.notes.NoNoteScreen
import app.foundation.feature.notes.NoteScreen
import app.foundation.feature.notes.NotesModel
import app.foundation.feature.notes.NotesScreen
import app.foundation.feature.notes.NotesToast
import app.foundation.feature.notes.ProblemsScreen
import app.foundation.feature.settings.Appearance
import app.foundation.feature.settings.MembersScreen
import app.foundation.feature.settings.SettingsScreen
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication

@Composable
fun App(driver: Driver) {
    val koin = remember(driver) { koinApplication { modules(parts(driver)) } }
    KoinIsolatedContext(koin) {
        val appearance = koinInject<Appearance>()
        val theme by appearance.theme.collectAsStateWithLifecycle()
        val language by appearance.language.collectAsStateWithLifecycle()
        val status by driver.status.collectAsStateWithLifecycle()
        // Nothing of one person is left on screen for the next.
        key(status.signed_in) {
            // Outside the theme, which draws everything anew in another language.
            val stack = rememberSaveable(saver = BackStack.saver) { BackStack() }
            OwnModels {
                UiTheme(theme, language) {
                    if (status.signed_in) SignedIn(stack) else SignInScreen(koinViewModel())
                }
            }
        }
    }
}

/** Models made inside are cleared when it leaves the screen. */
@Composable
private fun OwnModels(content: @Composable () -> Unit) {
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

@Composable
private fun SignedIn(stack: BackStack) {
    val notes = koinViewModel<NotesModel>()
    val status by notes.status.collectAsStateWithLifecycle()
    val tabs = listOf<Tab<Route>>(
        Tab(Route.Notes, stringResource(Res.string.notes), Icons.Notes, badge = status.problems),
        Tab(Route.Settings, stringResource(Res.string.settings), Icons.Settings),
    )
    Box {
        UiTabs(tabs, stack.tab, stack::tab, barShown = stack.top == stack.tab) { Places(stack, notes) }
        NotesToast(notes)
    }
}

@Composable
private fun Places(stack: BackStack, notes: NotesModel) = BoxWithConstraints {
    // Without the rail, there is still room for two.
    val wide = maxWidth >= WideFrom - 240.dp
    val motion = if (Ui.reducedMotion) 0 else 1
    val forward = fadeIn(tween(Motion.durBase)) + slideInHorizontally(tween(Motion.durBase, easing = Motion.easeOut)) { it / 8 * motion } togetherWith
        fadeOut(tween(Motion.durFast))
    val back = fadeIn(tween(Motion.durBase)) togetherWith
        fadeOut(tween(Motion.durFast)) + slideOutHorizontally(tween(Motion.durBase, easing = Motion.easeOut)) { it / 8 * motion }
    val tab = EnterTransition.None togetherWith ExitTransition.None

    NavDisplay(
        backStack = stack.routes,
        onBack = stack::back,
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        sceneStrategies = if (wide) listOf(TwoPanes { NoNoteScreen() }) else emptyList(),
        transitionSpec = { if (stack.routes.size == 1) tab else forward },
        popTransitionSpec = { back },
        predictivePopTransitionSpec = { back },
        entryProvider = entryProvider {
            entry<Route.Notes>(metadata = ListPane) {
                NotesScreen(
                    notes,
                    onOpen = { stack.open(Route.Note(it, isNew = false)) },
                    onNew = { stack.open(Route.Note(Uuid.generateV7().toString(), isNew = true)) },
                    onProblems = { stack.open(Route.Problems) },
                    openId = (stack.top as? Route.Note)?.id,
                )
            }
            entry<Route.Note>(metadata = DetailPane) { route ->
                NoteScreen(
                    koinViewModel { parametersOf(route.id, route.isNew) },
                    koinViewModel { parametersOf("notes", route.id) },
                    onDelete = {
                        notes.delete(route.id)
                        stack.back()
                    },
                    onOpen = { stack.open(Route.Note(it, isNew = false)) },
                    onBack = if (wide) null else stack::back,
                )
            }
            entry<Route.Problems>(metadata = DetailPane) { ProblemsScreen(koinViewModel(), stack::back) }
            entry<Route.Settings> { SettingsScreen(koinViewModel(), onMembers = { stack.open(Route.Members(it.id)) }) }
            entry<Route.Members> { route -> MembersScreen(koinViewModel { parametersOf(route.workspaceId) }, stack::back) }
        },
    )
}
