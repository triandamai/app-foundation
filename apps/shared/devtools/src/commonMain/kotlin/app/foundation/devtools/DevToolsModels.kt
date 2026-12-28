package app.foundation.devtools

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class DevToolsTab { Network, Realtime, Persist, LocalDb }

enum class NetworkFilter { All, Errors }

@Serializable
data class HeaderItem(
    val name: String = "",
    val value: String = "",
)

@Serializable
data class HttpLogItem(
    val id: Long = 0,
    @SerialName("timestamp_ms") val timestampMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long = 0,
    val method: String = "",
    val url: String = "",
    val path: String = "",
    @SerialName("command_id") val commandId: String = "",
    @SerialName("status_code") val statusCode: Int = 0,
    val state: String = "",
    val error: String = "",
    @SerialName("request_headers") val requestHeaders: List<HeaderItem> = emptyList(),
    @SerialName("response_headers") val responseHeaders: List<HeaderItem> = emptyList(),
    @SerialName("request_size") val requestSize: Long = 0,
    @SerialName("response_size") val responseSize: Long = 0,
    @SerialName("request_body") val requestBody: String = "",
    @SerialName("response_body") val responseBody: String = "",
)

@Serializable
internal data class HttpLogListPayload(
    val items: List<HttpLogItem> = emptyList(),
)

@Serializable
data class RealtimeLogItem(
    val id: Long = 0,
    @SerialName("timestamp_ms") val timestampMs: Long = 0,
    val kind: String = "",
    val topic: String = "",
    val summary: String = "",
    val payload: String = "",
    @SerialName("payload_size") val payloadSize: Long = 0,
)

@Serializable
internal data class RealtimeLogListPayload(
    val items: List<RealtimeLogItem> = emptyList(),
)

@Serializable
data class TableSummary(
    val name: String = "",
    @SerialName("row_count") val rowCount: Long = 0,
)

@Serializable
internal data class TableListPayload(
    @SerialName("has_database") val hasDatabase: Boolean = false,
    val path: String = "",
    val tables: List<TableSummary> = emptyList(),
)

@Serializable
data class SqlRowItem(
    val values: List<String> = emptyList(),
)

@Serializable
data class DbQueryResult(
    val columns: List<String> = emptyList(),
    val rows: List<SqlRowItem> = emptyList(),
    @SerialName("affected_rows") val affectedRows: Long = 0,
    val error: String = "",
)

@Serializable
internal data class ReadTableBody(
    val table: String,
    val limit: Int = 100,
    val offset: Int = 0,
)

@Serializable
internal data class RunSqlBody(
    val sql: String,
)

@Serializable
internal data class ClearTableBody(
    val table: String,
)

@Serializable
internal data class DeleteRowBody(
    val table: String,
    val rowid: Long,
)

data class PersistEntry(
    val key: String,
    val value: String,
)

data class DevToolsUiState(
    val open: Boolean = false,
    val tab: DevToolsTab = DevToolsTab.Network,
    val signedIn: Boolean = false,
    val online: Boolean = false,
    val unsent: Int = 0,
    val problems: Int = 0,
    val deviceLabel: String = "",
    val networkSearch: String = "",
    val networkFilter: NetworkFilter = NetworkFilter.All,
    val httpLogs: List<HttpLogItem> = emptyList(),
    val selectedHttpId: Long? = null,
    val realtimeSearch: String = "",
    val realtimeLogs: List<RealtimeLogItem> = emptyList(),
    val selectedRealtimeId: Long? = null,
    val persistEntries: List<PersistEntry> = emptyList(),
    val editKey: String = "",
    val editValue: String = "",
    val hasDatabase: Boolean = false,
    val databasePath: String = "",
    val tables: List<TableSummary> = emptyList(),
    val selectedTable: String? = null,
    val tableResult: DbQueryResult? = null,
    val sqlInput: String = "",
    val sqlResult: DbQueryResult? = null,
    val dbError: String? = null,
) {
    val hasErrors: Boolean
        get() = httpLogs.any { it.state == "error" } || realtimeLogs.any { it.kind == "error" }

    val selectedHttp: HttpLogItem?
        get() = selectedHttpId?.let { id -> httpLogs.find { it.id == id } }

    val selectedRealtime: RealtimeLogItem?
        get() = selectedRealtimeId?.let { id -> realtimeLogs.find { it.id == id } }

    val filteredHttp: List<HttpLogItem>
        get() = httpLogs.filter { entry ->
            val matchesFilter = networkFilter == NetworkFilter.All || entry.state == "error"
            val query = networkSearch.trim()
            val matchesQuery = query.isEmpty() ||
                entry.path.contains(query, ignoreCase = true) ||
                entry.url.contains(query, ignoreCase = true) ||
                entry.method.contains(query, ignoreCase = true) ||
                entry.statusCode.toString().contains(query) ||
                entry.error.contains(query, ignoreCase = true)
            matchesFilter && matchesQuery
        }

    val filteredRealtime: List<RealtimeLogItem>
        get() = realtimeLogs.filter { entry ->
            val query = realtimeSearch.trim()
            query.isEmpty() ||
                entry.kind.contains(query, ignoreCase = true) ||
                entry.topic.contains(query, ignoreCase = true) ||
                entry.summary.contains(query, ignoreCase = true) ||
                entry.payload.contains(query, ignoreCase = true)
        }
}
