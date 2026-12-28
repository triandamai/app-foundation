package app.foundation.devtools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.Shapes
import app.foundation.designsystem.Tone
import app.foundation.designsystem.Ui
import app.foundation.designsystem.UiActions
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiCard
import app.foundation.designsystem.UiChoice
import app.foundation.designsystem.UiDivider
import app.foundation.designsystem.UiEmpty
import app.foundation.designsystem.UiField
import app.foundation.designsystem.UiIcon
import app.foundation.designsystem.UiIconButton
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiPage
import app.foundation.designsystem.UiRow
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiSearch
import app.foundation.designsystem.UiText
import app.foundation.devtools.resources.Res
import app.foundation.devtools.resources.*
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** Debug-only entry overlay mounted at the root of App(). */
@Composable
fun DevToolsHost() {
    val model = koinViewModel<DevToolsViewModel>()
    val state by model.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        if (state.open) {
            Box(Modifier.fillMaxSize().background(Ui.colors.bg)) {
                DevToolsScreen(state, model)
            }
        } else {
            DevToolsTrigger(
                hasErrors = state.hasErrors,
                onClick = model::open,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(end = 16.dp, bottom = 72.dp),
            )
        }
    }
}

@Composable
private fun DevToolsTrigger(hasErrors: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val openLabel = stringResource(Res.string.devtools_open)
    Box(
        modifier
            .shadow(4.dp, Shapes.pill)
            .clip(Shapes.pill)
            .background(Ui.colors.surface)
            .border(1.dp, Ui.colors.borderStrong, Shapes.pill)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { contentDescription = openLabel },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UiIcon(Icons.Terminal, size = 16.dp, color = Ui.colors.text)
            UiText(stringResource(Res.string.devtools_title), style = Ui.smallTitle, color = Ui.colors.text)
            if (hasErrors) {
                Box(Modifier.size(8.dp).background(Ui.colors.danger, CircleShape))
            }
        }
    }
}

@Composable
fun DevToolsScreen(state: DevToolsUiState, actions: DevToolsActions) {
    val httpDetail = state.selectedHttp
    val realtimeDetail = state.selectedRealtime
    val selectedTable = state.selectedTable

    when {
        state.tab == DevToolsTab.Network && httpDetail != null -> {
            HttpDetailView(httpDetail, onBack = { actions.selectHttp(null) })
        }
        state.tab == DevToolsTab.Realtime && realtimeDetail != null -> {
            RealtimeDetailView(realtimeDetail, onBack = { actions.selectRealtime(null) })
        }
        state.tab == DevToolsTab.LocalDb && selectedTable != null -> {
            TableDetailView(
                table = selectedTable,
                result = state.tableResult,
                error = state.dbError,
                onBack = { actions.selectTable(null) },
                onClear = { actions.clearTable(selectedTable) },
                onDeleteRow = { rowid -> actions.deleteRow(selectedTable, rowid) },
            )
        }
        else -> {
            UiScreen(
                title = stringResource(Res.string.devtools_title),
                actions = {
                    UiIconButton(Icons.Close, stringResource(Res.string.devtools_close), actions::close)
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        UiChoice(
                            options = listOf(
                                DevToolsTab.Network to stringResource(Res.string.tab_network),
                                DevToolsTab.Realtime to stringResource(Res.string.tab_realtime),
                                DevToolsTab.Persist to stringResource(Res.string.tab_persist),
                                DevToolsTab.LocalDb to stringResource(Res.string.tab_db),
                            ),
                            chosen = state.tab,
                            onChoose = actions::selectTab,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    UiDivider()
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (state.tab) {
                            DevToolsTab.Network -> NetworkTab(state, actions)
                            DevToolsTab.Realtime -> RealtimeTab(state, actions)
                            DevToolsTab.Persist -> PersistTab(state, actions)
                            DevToolsTab.LocalDb -> LocalDbTab(state, actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkTab(state: DevToolsUiState, actions: DevToolsActions) {
    UiPage(gap = 16.dp) {
        UiSearch(stringResource(Res.string.search_network), state.networkSearch, actions::setNetworkSearch)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UiChoice(
                options = listOf(
                    NetworkFilter.All to stringResource(Res.string.filter_all),
                    NetworkFilter.Errors to stringResource(Res.string.filter_errors),
                ),
                chosen = state.networkFilter,
                onChoose = actions::setNetworkFilter,
                modifier = Modifier.weight(1f),
            )
            UiButton(
                text = stringResource(Res.string.clear),
                onClick = actions::clearHttp,
                kind = ButtonKind.Secondary,
                enabled = state.httpLogs.isNotEmpty(),
            )
        }
        val items = state.filteredHttp
        if (items.isEmpty()) {
            EmptySection(
                icon = Icons.Terminal,
                title = stringResource(Res.string.network_empty_title),
                text = stringResource(Res.string.network_empty_text),
            )
        } else {
            UiCard {
                items.forEachIndexed { index, item ->
                    if (index > 0) UiDivider()
                    val statusLabel = when {
                        item.state == "in_flight" -> "…"
                        item.statusCode > 0 -> item.statusCode.toString()
                        else -> "ERR"
                    }
                    val tone = when (item.state) {
                        "error" -> Tone.Danger
                        else -> Tone.Neutral
                    }
                    val subtitle = buildString {
                        append(item.method)
                        append(" · ")
                        append("${item.durationMs} ms")
                        append(" · ")
                        append(formatBytes(item.requestSize + item.responseSize))
                        if (item.error.isNotEmpty()) {
                            append(" · ")
                            append(item.error)
                        }
                    }
                    UiRow(
                        title = item.path.ifEmpty { item.url },
                        detail = subtitle,
                        detailTone = tone,
                        onClick = { actions.selectHttp(item.id) },
                        end = {
                            StatusPill(statusLabel, isError = item.state == "error", isOk = item.state == "ok")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HttpDetailView(entry: HttpLogItem, onBack: () -> Unit) {
    UiScreen(title = "${entry.method} ${entry.path.ifEmpty { entry.url }}", onBack = onBack) {
        UiPage(gap = 16.dp) {
            if (entry.error.isNotEmpty()) {
                UiNotice(entry.error, tone = Tone.Danger)
            }
            UiCard(title = stringResource(Res.string.network_overview)) {
                KeyValueLine("URL", entry.url)
                UiDivider()
                KeyValueLine("Status", if (entry.statusCode > 0) "${entry.statusCode} (${entry.state})" else entry.state)
                UiDivider()
                KeyValueLine("Duration", "${entry.durationMs} ms")
                UiDivider()
                KeyValueLine("Size", "Req ${formatBytes(entry.requestSize)} / Res ${formatBytes(entry.responseSize)}")
                if (entry.commandId.isNotEmpty()) {
                    UiDivider()
                    KeyValueLine("Command ID", entry.commandId)
                }
            }
            if (entry.requestHeaders.isNotEmpty()) {
                UiCard(title = stringResource(Res.string.network_request_headers)) {
                    entry.requestHeaders.forEachIndexed { index, header ->
                        if (index > 0) UiDivider()
                        KeyValueLine(header.name, header.value)
                    }
                }
            }
            UiCard(title = stringResource(Res.string.network_request_body)) {
                CodeBlock(entry.requestBody.ifEmpty { stringResource(Res.string.network_no_body) })
            }
            if (entry.responseHeaders.isNotEmpty()) {
                UiCard(title = stringResource(Res.string.network_response_headers)) {
                    entry.responseHeaders.forEachIndexed { index, header ->
                        if (index > 0) UiDivider()
                        KeyValueLine(header.name, header.value)
                    }
                }
            }
            UiCard(title = stringResource(Res.string.network_response_body)) {
                CodeBlock(entry.responseBody.ifEmpty { stringResource(Res.string.network_no_body) })
            }
        }
    }
}

@Composable
private fun RealtimeTab(state: DevToolsUiState, actions: DevToolsActions) {
    UiPage(gap = 16.dp) {
        UiNotice(
            text = stringResource(if (state.online) Res.string.realtime_online else Res.string.realtime_offline),
            tone = if (state.online) Tone.Neutral else Tone.Danger,
            icon = if (state.online) Icons.Check else Icons.Offline,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UiSearch(
                label = stringResource(Res.string.search_realtime),
                value = state.realtimeSearch,
                onChange = actions::setRealtimeSearch,
                modifier = Modifier.weight(1f),
            )
            UiButton(
                text = stringResource(Res.string.clear),
                onClick = actions::clearRealtime,
                kind = ButtonKind.Secondary,
                enabled = state.realtimeLogs.isNotEmpty(),
            )
        }
        val items = state.filteredRealtime
        if (items.isEmpty()) {
            EmptySection(
                icon = Icons.Offline,
                title = stringResource(Res.string.realtime_empty_title),
                text = stringResource(Res.string.realtime_empty_text),
            )
        } else {
            UiCard {
                items.forEachIndexed { index, item ->
                    if (index > 0) UiDivider()
                    val title = item.topic.ifEmpty { item.kind.uppercase() }
                    val detail = buildString {
                        append(item.summary)
                        if (item.payloadSize > 0) {
                            append(" · ")
                            append(formatBytes(item.payloadSize))
                        }
                    }
                    UiRow(
                        title = title,
                        detail = detail,
                        detailTone = if (item.kind == "error") Tone.Danger else Tone.Neutral,
                        onClick = { actions.selectRealtime(item.id) },
                        end = {
                            StatusPill(
                                text = item.kind.uppercase(),
                                isError = item.kind == "error" || item.kind == "disconnected",
                                isOk = item.kind == "connected" || item.kind == "message",
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RealtimeDetailView(entry: RealtimeLogItem, onBack: () -> Unit) {
    UiScreen(title = entry.kind.uppercase(), onBack = onBack) {
        UiPage(gap = 16.dp) {
            UiCard(title = stringResource(Res.string.network_overview)) {
                KeyValueLine("Kind", entry.kind)
                if (entry.topic.isNotEmpty()) {
                    UiDivider()
                    KeyValueLine("Topic", entry.topic)
                }
                UiDivider()
                KeyValueLine("Summary", entry.summary)
                UiDivider()
                KeyValueLine("Payload size", formatBytes(entry.payloadSize))
            }
            UiCard(title = stringResource(Res.string.realtime_payload)) {
                CodeBlock(entry.payload.ifEmpty { stringResource(Res.string.network_no_body) })
            }
        }
    }
}

@Composable
private fun PersistTab(state: DevToolsUiState, actions: DevToolsActions) {
    UiPage(gap = 16.dp) {
        UiCard(title = stringResource(Res.string.persist_status_title)) {
            KeyValueLine(
                stringResource(Res.string.persist_signed_in),
                stringResource(if (state.signedIn) Res.string.persist_signed_in else Res.string.persist_signed_out),
            )
            UiDivider()
            KeyValueLine(stringResource(Res.string.persist_unsent), state.unsent.toString())
            UiDivider()
            KeyValueLine(stringResource(Res.string.persist_problems), state.problems.toString())
            if (state.deviceLabel.isNotEmpty()) {
                UiDivider()
                KeyValueLine(stringResource(Res.string.persist_device), state.deviceLabel)
            }
        }
        UiCard(title = stringResource(Res.string.persist_add_title)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                UiField(
                    label = stringResource(Res.string.persist_key),
                    value = state.editKey,
                    onChange = actions::setEditKey,
                    last = false,
                )
                UiField(
                    label = stringResource(Res.string.persist_value),
                    value = state.editValue,
                    onChange = actions::setEditValue,
                    onDone = actions::savePersist,
                )
                UiActions {
                    UiButton(
                        text = stringResource(Res.string.refresh),
                        onClick = actions::refreshPersist,
                        kind = ButtonKind.Secondary,
                    )
                    UiButton(
                        text = stringResource(Res.string.save),
                        onClick = actions::savePersist,
                        enabled = state.editKey.isNotBlank(),
                    )
                }
            }
        }
        if (state.persistEntries.isEmpty()) {
            EmptySection(
                icon = Icons.Settings,
                title = stringResource(Res.string.persist_empty_title),
                text = stringResource(Res.string.persist_empty_text),
            )
        } else {
            UiCard(title = stringResource(Res.string.persist_entries_title)) {
                state.persistEntries.forEachIndexed { index, entry ->
                    if (index > 0) UiDivider()
                    UiRow(
                        title = entry.key,
                        detail = entry.value,
                        onClick = { actions.editPersist(entry) },
                        end = {
                            UiIconButton(
                                icon = Icons.Trash,
                                label = stringResource(Res.string.delete),
                                onClick = { actions.deletePersist(entry.key) },
                            )
                        },
                    )
                }
            }
            UiActions {
                UiButton(
                    text = stringResource(Res.string.clear_all),
                    onClick = actions::clearPersist,
                    kind = ButtonKind.Danger,
                )
            }
        }
    }
}

@Composable
private fun LocalDbTab(state: DevToolsUiState, actions: DevToolsActions) {
    if (!state.hasDatabase) {
        UiEmpty(
            icon = Icons.Folder,
            title = stringResource(Res.string.db_no_database_title),
            text = stringResource(Res.string.db_no_database_text),
        )
        return
    }
    UiPage(gap = 16.dp) {
        if (state.dbError != null) {
            UiNotice(state.dbError, tone = Tone.Danger)
        }
        if (state.databasePath.isNotEmpty()) {
            UiText(state.databasePath, style = Ui.small, color = Ui.colors.text3)
        }
        UiCard(title = stringResource(Res.string.db_tables_title)) {
            state.tables.forEachIndexed { index, table ->
                if (index > 0) UiDivider()
                UiRow(
                    title = table.name,
                    detail = "${table.rowCount}",
                    onClick = { actions.selectTable(table.name) },
                    end = { UiIcon(Icons.ChevronRight) },
                )
            }
        }
        UiCard(title = stringResource(Res.string.db_sql_title)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                UiField(
                    label = stringResource(Res.string.db_sql_title),
                    value = state.sqlInput,
                    onChange = actions::setSqlInput,
                    hint = stringResource(Res.string.db_sql_hint),
                    onDone = actions::runSql,
                )
                UiActions {
                    UiButton(
                        text = stringResource(Res.string.run_sql),
                        onClick = actions::runSql,
                        enabled = state.sqlInput.isNotBlank(),
                    )
                }
            }
        }
        val sqlResult = state.sqlResult
        if (sqlResult != null && sqlResult.error.isEmpty()) {
            if (sqlResult.columns.isNotEmpty()) {
                SqlResultTable(sqlResult, onDeleteRow = null)
            } else {
                UiNotice(
                    text = stringResource(Res.string.db_affected_rows, sqlResult.affectedRows),
                    tone = Tone.Neutral,
                    icon = Icons.Check,
                )
            }
        }
    }
}

@Composable
private fun TableDetailView(
    table: String,
    result: DbQueryResult?,
    error: String?,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onDeleteRow: (Long) -> Unit,
) {
    UiScreen(
        title = table,
        onBack = onBack,
        actions = {
            UiButton(
                text = stringResource(Res.string.clear_table),
                onClick = onClear,
                kind = ButtonKind.Danger,
            )
        },
    ) {
        UiPage(gap = 16.dp) {
            if (error != null) {
                UiNotice(error, tone = Tone.Danger)
            }
            if (result == null || result.rows.isEmpty()) {
                EmptySection(
                    icon = Icons.Folder,
                    title = table,
                    text = stringResource(Res.string.db_rows_empty),
                )
            } else {
                val hasRowId = result.columns.firstOrNull() == "rowid"
                SqlResultTable(
                    result = result,
                    onDeleteRow = if (hasRowId) onDeleteRow else null,
                )
            }
        }
    }
}

@Composable
private fun SqlResultTable(result: DbQueryResult, onDeleteRow: ((Long) -> Unit)?) {
    val deleteLabel = stringResource(Res.string.delete)
    val colCount = result.columns.size.coerceAtLeast(1)
    val tableWidth = 120.dp * colCount + 12.dp * (colCount - 1) + (if (onDeleteRow != null) 56.dp else 0.dp) + 24.dp
    UiCard {
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column(Modifier.width(tableWidth)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Ui.colors.surface2)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    result.columns.forEach { column ->
                        UiText(column, Modifier.width(120.dp), style = Ui.smallTitle, maxLines = 1)
                    }
                    if (onDeleteRow != null) {
                        Spacer(Modifier.width(44.dp))
                    }
                }
                result.rows.forEach { row ->
                    UiDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        row.values.forEach { cell ->
                            UiText(cell, Modifier.width(120.dp), style = Ui.small, maxLines = 3)
                        }
                        if (onDeleteRow != null) {
                            val rowid = row.values.firstOrNull()?.toLongOrNull()
                            if (rowid != null) {
                                UiIconButton(Icons.Trash, deleteLabel, onClick = { onDeleteRow(rowid) })
                            } else {
                                Spacer(Modifier.width(44.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, isError: Boolean, isOk: Boolean) {
    val (bg, fg) = when {
        isError -> Ui.colors.dangerSoft to Ui.colors.danger
        isOk -> Ui.colors.accentSoft to Ui.colors.accentText
        else -> Ui.colors.surface2 to Ui.colors.text2
    }
    Box(
        Modifier
            .clip(Shapes.small)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        UiText(text, style = Ui.smallTitle, color = fg, maxLines = 1)
    }
}

@Composable
private fun KeyValueLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        UiText(label, style = Ui.smallTitle, color = Ui.colors.text2)
        UiText(value, style = Ui.small, color = Ui.colors.text)
    }
}

@Composable
private fun CodeBlock(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .clip(Shapes.small)
            .background(Ui.colors.surface2)
            .padding(12.dp),
    ) {
        UiText(text, style = Ui.small, color = Ui.colors.text)
    }
}

@Composable
private fun EmptySection(icon: ImageVector, title: String, text: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(48.dp).background(Ui.colors.surface2, Shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            UiIcon(icon, size = 20.dp)
        }
        UiText(title, style = Ui.title, align = TextAlign.Center)
        UiText(text, style = Ui.small, color = Ui.colors.text2, align = TextAlign.Center)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> "${bytes / (1024L * 1024L)} MB"
}
