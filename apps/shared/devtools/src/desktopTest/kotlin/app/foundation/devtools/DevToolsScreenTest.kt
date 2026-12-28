@file:OptIn(ExperimentalTestApi::class)

package app.foundation.devtools

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.foundation.proto.sync.SyncStatus
import app.foundation.testing.FakeServer
import app.foundation.testing.Size
import app.foundation.testing.pictures
import app.foundation.testing.screenTest
import app.foundation.testing.seen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module

class DevToolsScreenTest {
    private fun server(): FakeServer {
        var httpJson = """
            {"items":[
              {"id":2,"timestamp_ms":2000,"duration_ms":38,"method":"POST","url":"http://localhost:8090/api/notes/Create","path":"notes/Create","command_id":"cmd-2","status_code":200,"state":"ok","error":"","request_headers":[{"name":"authorization","value":"Bearer eyJhbG…"}],"response_headers":[{"name":"content-type","value":"application/x-protobuf"}],"request_size":128,"response_size":256,"request_body":"1: \"note-1\"\n2: \"Buy coffee\"","response_body":"1: \"note-1\"\n2: \"Buy coffee\""},
              {"id":1,"timestamp_ms":1000,"duration_ms":15,"method":"POST","url":"http://localhost:8090/api/notes/Update","path":"notes/Update","command_id":"cmd-1","status_code":409,"state":"error","error":"version_conflict","request_headers":[],"response_headers":[],"request_size":64,"response_size":32,"request_body":"1: \"note-1\"","response_body":"1: \"version_conflict\""}
            ]}
        """.trimIndent()
        var realtimeJson = """
            {"items":[
              {"id":4,"timestamp_ms":2500,"kind":"message","topic":"workspace/ws-1/events","summary":"Incoming publish (42 B)","payload":"1: 42\n2: \"notes\"\n3: \"note-1\"","payload_size":42},
              {"id":3,"timestamp_ms":2000,"kind":"connected","topic":"workspace/ws-1/events","summary":"Subscribed (2 topics)","payload":"","payload_size":0}
            ]}
        """.trimIndent()
        var tableRowsJson = """
            {"columns":["rowid","workspace_id","seq"],"rows":[{"values":["1","ws-1","42"]},{"values":["2","ws-2","7"]}],"affected_rows":0,"error":""}
        """.trimIndent()
        val tablesJson = """
            {"has_database":true,"path":"/data/user-1.db","tables":[{"name":"places","row_count":2},{"name":"records","row_count":5}]}
        """.trimIndent()

        return FakeServer().apply {
            driver.preferences.write("theme", "dark")
            status(SyncStatus(signed_in = true, online = true, unsent = 1, problems = 0))
            onRaw("devtools/ListHttp") { httpJson.encodeToByteArray() }
            onRaw("devtools/ClearHttp") {
                httpJson = """{"items":[]}"""
                "{}".encodeToByteArray()
            }
            onRaw("devtools/ListRealtime") { realtimeJson.encodeToByteArray() }
            onRaw("devtools/ClearRealtime") {
                realtimeJson = """{"items":[]}"""
                "{}".encodeToByteArray()
            }
            onRaw("devtools/ListTables") { tablesJson.encodeToByteArray() }
            onRaw("devtools/ReadTable") { tableRowsJson.encodeToByteArray() }
            onRaw("devtools/ClearTable") {
                tableRowsJson = """{"columns":["rowid","workspace_id","seq"],"rows":[],"affected_rows":0,"error":""}"""
                "{}".encodeToByteArray()
            }
            onRaw("devtools/DeleteRow") {
                tableRowsJson = """{"columns":["rowid","workspace_id","seq"],"rows":[{"values":["2","ws-2","7"]}],"affected_rows":0,"error":""}"""
                "{}".encodeToByteArray()
            }
            onRaw("devtools/RunSql") {
                """{"columns":["cnt"],"rows":[{"values":["5"]}],"affected_rows":0,"error":""}""".encodeToByteArray()
            }
        }
    }

    private fun hostApp(server: FakeServer) = @androidx.compose.runtime.Composable {
        val koin = androidx.compose.runtime.remember(server) {
            koinApplication {
                modules(
                    module { single { server.driver } },
                    devToolsModule(),
                )
            }
        }
        KoinIsolatedContext(koin) { DevToolsHost() }
    }

    @Test
    fun `inspects network requests and realtime events`() {
        val server = server()
        screenTest(Size.Desktop, screen = hostApp(server)) {
            onNodeWithContentDescription("Open DevTools").performClick()

            // Network tab
            seen("notes/Create").assertIsDisplayed()
            seen("notes/Update").assertIsDisplayed()
            onNodeWithText("notes/Create").performClick()
            seen("Overview").assertIsDisplayed()
            seen("Bearer eyJhbG…").assertIsDisplayed()
            onNodeWithContentDescription("Back").performClick()

            // Realtime tab
            onNodeWithText("Realtime").performClick()
            seen("Live updates connected").assertIsDisplayed()
            seen("Incoming publish (42 B) · 42 B").performClick()
            seen("Payload").assertIsDisplayed()
            onNodeWithContentDescription("Back").performClick()
        }
    }

    @Test
    fun `manages persisted preferences`() {
        val server = server()
        screenTest(Size.Desktop, screen = hostApp(server)) {
            onNodeWithContentDescription("Open DevTools").performClick()
            onNodeWithText("Persist").performClick()
            seen("theme").performScrollTo().assertIsDisplayed()
            onNode(hasSetTextAction() and hasContentDescription("Key")).performTextInput("debug_flag")
            onNode(hasSetTextAction() and hasContentDescription("Value")).performTextInput("on")
            onNodeWithText("Save").performScrollTo().performClick()
            assertEquals("on", server.driver.preferences.read("debug_flag"))
            seen("debug_flag").performScrollTo().assertIsDisplayed()
            onNodeWithText("Clear all").performScrollTo().performClick()
            assertNull(server.driver.preferences.read("theme"))
        }
    }

    @Test
    fun `inspects and queries local db`() {
        val server = server()
        try {
            screenTest(Size.Desktop, screen = hostApp(server)) {
                onNodeWithContentDescription("Open DevTools").performClick()
                onNodeWithText("Local DB").performClick()
                seen("places").performClick()
                seen("ws-1").assertIsDisplayed()
                onNodeWithText("Clear table").performClick()
                seen("This table has no rows.").assertIsDisplayed()
                onNodeWithContentDescription("Back").performClick()

                onNode(hasSetTextAction() and hasContentDescription("SQL console")).performTextInput("SELECT COUNT(*) AS cnt FROM records")
                onNodeWithText("Run SQL").performScrollTo().performClick()
                seen("cnt").assertIsDisplayed()
            }
        } catch (t: Throwable) {
            val root = generateSequence(t) { it.cause }.last()
            val frames = root.stackTrace.take(8).joinToString(" <- ")
            throw AssertionError("${root::class.simpleName}: ${root.message} | $frames", t)
        }
    }

    @Test
    fun `draws devtools across sizes and themes`() {
        val server = server()
        val model = DevToolsViewModel(server.driver).apply { open() }
        pictures("devtools", screen = {
            val state = model.state.value
            DevToolsScreen(state, model)
        })
    }
}
