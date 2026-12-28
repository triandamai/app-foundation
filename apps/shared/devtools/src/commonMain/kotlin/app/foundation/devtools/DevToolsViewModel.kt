package app.foundation.devtools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.Driver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface DevToolsActions {
    fun open()
    fun close()
    fun selectTab(tab: DevToolsTab)
    fun setNetworkSearch(query: String)
    fun setNetworkFilter(filter: NetworkFilter)
    fun selectHttp(id: Long?)
    fun clearHttp()
    fun setRealtimeSearch(query: String)
    fun selectRealtime(id: Long?)
    fun clearRealtime()
    fun setEditKey(key: String)
    fun setEditValue(value: String)
    fun editPersist(entry: PersistEntry)
    fun savePersist()
    fun deletePersist(key: String)
    fun clearPersist()
    fun refreshPersist()
    fun selectTable(name: String?)
    fun clearTable(name: String)
    fun deleteRow(table: String, rowid: Long)
    fun setSqlInput(sql: String)
    fun runSql()
}

class DevToolsViewModel(private val driver: Driver) : ViewModel(), DevToolsActions {
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(
        DevToolsUiState(
            deviceLabel = "${driver.device.name} (${driver.device.platform})",
            persistEntries = readPreferences(),
        ),
    )
    val state: StateFlow<DevToolsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            driver.status.collect { status ->
                _state.update {
                    it.copy(
                        signedIn = status.signed_in,
                        online = status.online,
                        unsent = status.unsent,
                        problems = status.problems,
                    )
                }
            }
        }
        viewModelScope.launch {
            driver.raw.watch("devtools", "ListHttp").collect { watched ->
                val bytes = watched.answer ?: return@collect
                runCatching { json.decodeFromString<HttpLogListPayload>(bytes.decodeToString()) }
                    .onSuccess { list -> _state.update { it.copy(httpLogs = list.items) } }
            }
        }
        viewModelScope.launch {
            driver.raw.watch("devtools", "ListRealtime").collect { watched ->
                val bytes = watched.answer ?: return@collect
                runCatching { json.decodeFromString<RealtimeLogListPayload>(bytes.decodeToString()) }
                    .onSuccess { list -> _state.update { it.copy(realtimeLogs = list.items) } }
            }
        }
        viewModelScope.launch {
            driver.raw.watch("devtools", "ListTables").collect { watched ->
                val bytes = watched.answer ?: return@collect
                runCatching { json.decodeFromString<TableListPayload>(bytes.decodeToString()) }
                    .onSuccess { payload ->
                        _state.update { current ->
                            val selectedStillExists = current.selectedTable != null &&
                                payload.tables.any { it.name == current.selectedTable }
                            current.copy(
                                hasDatabase = payload.hasDatabase,
                                databasePath = payload.path,
                                tables = payload.tables,
                                selectedTable = if (selectedStillExists) current.selectedTable else null,
                                tableResult = if (selectedStillExists) current.tableResult else null,
                            )
                        }
                    }
            }
        }
    }

    override fun open() {
        _state.update { it.copy(open = true, persistEntries = readPreferences()) }
    }

    override fun close() {
        _state.update { it.copy(open = false) }
    }

    override fun selectTab(tab: DevToolsTab) {
        _state.update {
            it.copy(
                tab = tab,
                persistEntries = if (tab == DevToolsTab.Persist) readPreferences() else it.persistEntries,
            )
        }
    }

    override fun setNetworkSearch(query: String) {
        _state.update { it.copy(networkSearch = query) }
    }

    override fun setNetworkFilter(filter: NetworkFilter) {
        _state.update { it.copy(networkFilter = filter) }
    }

    override fun selectHttp(id: Long?) {
        _state.update { it.copy(selectedHttpId = id) }
    }

    override fun clearHttp() {
        viewModelScope.launch {
            runCatching { driver.raw.send("devtools", "ClearHttp") }
            _state.update { it.copy(selectedHttpId = null) }
        }
    }

    override fun setRealtimeSearch(query: String) {
        _state.update { it.copy(realtimeSearch = query) }
    }

    override fun selectRealtime(id: Long?) {
        _state.update { it.copy(selectedRealtimeId = id) }
    }

    override fun clearRealtime() {
        viewModelScope.launch {
            runCatching { driver.raw.send("devtools", "ClearRealtime") }
            _state.update { it.copy(selectedRealtimeId = null) }
        }
    }

    override fun setEditKey(key: String) {
        _state.update { it.copy(editKey = key) }
    }

    override fun setEditValue(value: String) {
        _state.update { it.copy(editValue = value) }
    }

    override fun editPersist(entry: PersistEntry) {
        _state.update { it.copy(editKey = entry.key, editValue = entry.value) }
    }

    override fun savePersist() {
        val current = _state.value
        val key = current.editKey.trim()
        if (key.isEmpty()) return
        driver.preferences.write(key, current.editValue)
        _state.update { it.copy(editKey = "", editValue = "", persistEntries = readPreferences()) }
    }

    override fun deletePersist(key: String) {
        driver.preferences.write(key, null)
        _state.update { it.copy(persistEntries = readPreferences()) }
    }

    override fun clearPersist() {
        driver.preferences.clear()
        _state.update { it.copy(editKey = "", editValue = "", persistEntries = readPreferences()) }
    }

    override fun refreshPersist() {
        _state.update { it.copy(persistEntries = readPreferences()) }
    }

    override fun selectTable(name: String?) {
        _state.update { it.copy(selectedTable = name, tableResult = null, dbError = null) }
        if (name != null) {
            loadTable(name)
        }
    }

    override fun clearTable(name: String) {
        viewModelScope.launch {
            val body = json.encodeToString(ClearTableBody(name)).encodeToByteArray()
            runCatching { driver.raw.send("devtools", "ClearTable", body) }
                .onSuccess { loadTable(name) }
                .onFailure { err -> _state.update { it.copy(dbError = err.message) } }
        }
    }

    override fun deleteRow(table: String, rowid: Long) {
        viewModelScope.launch {
            val body = json.encodeToString(DeleteRowBody(table, rowid)).encodeToByteArray()
            runCatching { driver.raw.send("devtools", "DeleteRow", body) }
                .onSuccess { loadTable(table) }
                .onFailure { err -> _state.update { it.copy(dbError = err.message) } }
        }
    }

    override fun setSqlInput(sql: String) {
        _state.update { it.copy(sqlInput = sql) }
    }

    override fun runSql() {
        val sql = _state.value.sqlInput.trim()
        if (sql.isEmpty()) return
        viewModelScope.launch {
            val body = json.encodeToString(RunSqlBody(sql)).encodeToByteArray()
            runCatching {
                val reply = driver.raw.send("devtools", "RunSql", body)
                json.decodeFromString<DbQueryResult>(reply.decodeToString())
            }.onSuccess { result ->
                _state.update { it.copy(sqlResult = result, dbError = result.error.ifEmpty { null }) }
                _state.value.selectedTable?.let(::loadTable)
            }.onFailure { err ->
                _state.update { it.copy(dbError = err.message) }
            }
        }
    }

    private fun loadTable(name: String) {
        viewModelScope.launch {
            val body = json.encodeToString(ReadTableBody(name)).encodeToByteArray()
            runCatching {
                val reply = driver.raw.send("devtools", "ReadTable", body)
                json.decodeFromString<DbQueryResult>(reply.decodeToString())
            }.onSuccess { result ->
                _state.update { it.copy(tableResult = result, dbError = result.error.ifEmpty { null }) }
            }.onFailure { err ->
                _state.update { it.copy(dbError = err.message) }
            }
        }
    }

    private fun readPreferences(): List<PersistEntry> =
        driver.preferences.all()
            .entries
            .sortedBy { it.key }
            .map { (k, v) -> PersistEntry(k, v) }
}
