// A first screen in the apps: a list with every state. What it looks like from there is up to you.

const RESOURCES = (none) => `<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="title">${none.title}</string>
    <string name="none">${none.text}</string>
</resources>
`;

export function composeFiles(feature) {
  const { name, item, service, words } = feature;
  const folder = `apps/shared/feature/${name}`;
  const code = `kotlin/app/foundation/feature/${name}`;
  const texts = `${folder}/src/commonMain/composeResources`;
  return {
    [`${folder}/build.gradle.kts`]: `plugins {
    alias(libs.plugins.foundation.feature)
}
`,
    [`${texts}/values/strings.xml`]: RESOURCES({ title: words, text: `No ${words.toLowerCase()} yet` }),
    [`${texts}/values-id/strings.xml`]: RESOURCES({ title: words, text: 'Belum ada isinya' }),
    [`${folder}/src/commonMain/${code}/${service}Model.kt`]: model(feature),
    [`${folder}/src/commonMain/${code}/${service}Screen.kt`]: screen(feature),
    [`${folder}/src/desktopTest/${code}/${service}ScreenTest.kt`]: test({ name, item, service, words, ...titled(feature) }),
  };
}

/** What a record is called in a list. */
function titled({ fields, words }) {
  const texts = fields.filter((field) => field.type === 'text');
  const field = texts.find((text) => !text.optional) ?? texts[0];
  if (!field) return { title: 'stringResource(Res.string.title)', record: '', given: '', shown: words };
  return {
    record: ' record ->',
    title: field.optional ? `record.${field.name} ?: stringResource(Res.string.title)` : `record.${field.name}`,
    given: `, ${field.name} = "First"`,
    shown: 'First',
  };
}

const model = ({ name, camel, item, service }) => `package app.foundation.feature.${name}

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.${name}.${item}
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ${service}State(
    /** Null while loading. */
    val items: List<${item}>? = null,
    val refused: Refused? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ${service}Model(private val driver: Driver, workspace: CurrentWorkspace) : ViewModel() {
    private val attempts = MutableStateFlow(0)

    val state: StateFlow<${service}State> = combine(workspace.current, attempts) { workspace, _ -> workspace?.id }
        .flatMapLatest { workspaceId -> if (workspaceId == null) flowOf(${service}State()) else read(workspaceId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ${service}State())

    fun tryAgain() {
        attempts.value++
    }

    private fun read(workspaceId: String): Flow<${service}State> = driver.changes("${name}").map {
        try {
            ${service}State(driver.${camel}.list(workspaceId = workspaceId).items)
        } catch (refused: Refused) {
            ${service}State(refused = refused)
        }
    }
}
`;

const screen = (feature) => `package app.foundation.feature.${feature.name}

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiDivider
import app.foundation.designsystem.UiEmpty
import app.foundation.designsystem.UiRow
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiSkeleton
import app.foundation.designsystem.reasonText
import app.foundation.designsystem.resources.Res as Shared
import app.foundation.designsystem.resources.try_again
import app.foundation.feature.${feature.name}.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun ${feature.service}Screen(model: ${feature.service}Model) {
    val state by model.state.collectAsStateWithLifecycle()
    UiScreen(stringResource(Res.string.title)) {
        val items = state.items
        val refused = state.refused
        when {
            refused != null -> UiEmpty(Icons.Alert, reasonText(refused.key), null) {
                UiButton(stringResource(Shared.string.try_again), model::tryAgain, kind = ButtonKind.Secondary)
            }
            items == null -> Loading()
            items.isEmpty() -> UiEmpty(Icons.Folder, stringResource(Res.string.none), null)
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues(),
            ) {
                items(items, { it.id }) {${titled(feature).record}
                    Column(Modifier.animateItem()) {
                        UiRow(${titled(feature).title})
                        UiDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun Loading() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(5) { UiSkeleton(Modifier.fillMaxWidth().height(40.dp)) }
    }
}
`;

const test = ({ name, item, service, words, given, shown }) => `@file:OptIn(ExperimentalTestApi::class)

package app.foundation.feature.${name}

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Refused
import app.foundation.proto.${name}.${item}
import app.foundation.proto.${name}.${item}List
import app.foundation.proto.${name}.List${service}
import app.foundation.proto.sync.SyncStatus
import app.foundation.proto.workspaces.ListRequest
import app.foundation.proto.workspaces.Workspace
import app.foundation.proto.workspaces.WorkspaceList
import app.foundation.testing.FakeServer
import app.foundation.testing.pictures
import app.foundation.testing.screenTest
import kotlin.test.Test

class ${service}ScreenTest {
    private var items = listOf(${item}(id = "1"${given}, workspace_id = "w"))
    private val server = FakeServer().apply {
        on<ListRequest>("workspaces/List") { WorkspaceList(listOf(Workspace(id = "w", personal = true))) }
        on<List${service}>("${name}/List") { ${item}List(items) }
        status(SyncStatus(signed_in = true, online = true))
    }

    @Composable
    private fun Screen() {
        val scope = rememberCoroutineScope()
        ${service}Screen(remember { ${service}Model(server.driver, CurrentWorkspace(server.driver, scope)) })
    }

    @Test
    fun \`a change shows by itself\`() = screenTest(screen = { Screen() }) {
        onAllNodesWithText("${shown}").assertCountEquals(${shown === words ? 2 : 1})
        items = emptyList()
        server.changed("${name}")
        onNodeWithText("No ${words.toLowerCase()} yet").assertIsDisplayed()
    }

    @Test
    fun \`a failed list can be tried again\`() {
        server.on<List${service}>("${name}/List") { throw Refused("storage") }
        screenTest(screen = { Screen() }) {
            server.on<List${service}>("${name}/List") { ${item}List(emptyList()) }
            onNodeWithText("Try again").performClick()
            onNodeWithText("No ${words.toLowerCase()} yet").assertIsDisplayed()
        }
    }

    @Test
    fun \`pictures\`() {
        pictures("${name}", screen = { Screen() })
        items = emptyList()
        pictures("${name}-empty", language = "id", screen = { Screen() })
    }
}
`;
