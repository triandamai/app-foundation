//! Debug-only inspection and local storage tools. Never compiled without `--features devtools`.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, PoisonError};

use rusqlite::types::ValueRef;
use rusqlite::{Connection, params};
use serde::{Deserialize, Serialize};

use crate::store::Store;
use crate::{Result, SdkError, now_ms};

#[cfg(test)]
mod tests;

pub const MAX_ENTRIES: usize = 500;
const MAX_BODY_BYTES: usize = 64 * 1024;
const MAX_SQL_ROWS: usize = 500;

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq, Eq)]
pub struct HeaderEntry {
    pub name: String,
    pub value: String,
}

impl HeaderEntry {
    pub fn new(name: impl Into<String>, value: impl Into<String>) -> Self {
        Self {
            name: name.into(),
            value: value.into(),
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct HttpEntry {
    pub id: i64,
    pub timestamp_ms: i64,
    pub duration_ms: i64,
    pub method: String,
    pub url: String,
    pub path: String,
    pub command_id: String,
    pub status_code: i32,
    pub state: String,
    pub error: String,
    pub request_headers: Vec<HeaderEntry>,
    pub response_headers: Vec<HeaderEntry>,
    pub request_size: i64,
    pub response_size: i64,
    pub request_body: String,
    pub response_body: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct HttpLogList {
    pub items: Vec<HttpEntry>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct RealtimeEntry {
    pub id: i64,
    pub timestamp_ms: i64,
    pub kind: String,
    pub topic: String,
    pub summary: String,
    pub payload: String,
    pub payload_size: i64,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct RealtimeLogList {
    pub items: Vec<RealtimeEntry>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct TableInfo {
    pub name: String,
    pub row_count: i64,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct TableList {
    pub has_database: bool,
    pub path: String,
    pub tables: Vec<TableInfo>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SqlRow {
    pub values: Vec<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct QueryResult {
    pub columns: Vec<String>,
    pub rows: Vec<SqlRow>,
    pub affected_rows: i64,
    pub error: String,
}

#[derive(Deserialize)]
struct ReadTableRequest {
    table: String,
    #[serde(default = "default_limit")]
    limit: i32,
    #[serde(default)]
    offset: i32,
}

fn default_limit() -> i32 {
    100
}

#[derive(Deserialize)]
struct RunSqlRequest {
    sql: String,
}

#[derive(Deserialize)]
struct ClearTableRequest {
    table: String,
}

#[derive(Deserialize)]
struct DeleteRowRequest {
    table: String,
    rowid: i64,
}

type ChangeCallback = Arc<dyn Fn() + Send + Sync>;

pub struct DevTools {
    next_id: AtomicI64,
    http: Mutex<VecDeque<HttpEntry>>,
    realtime: Mutex<VecDeque<RealtimeEntry>>,
    on_change: Mutex<Option<ChangeCallback>>,
}

impl Default for DevTools {
    fn default() -> Self {
        Self::new()
    }
}

impl DevTools {
    pub fn new() -> Self {
        Self {
            next_id: AtomicI64::new(1),
            http: Mutex::new(VecDeque::with_capacity(64)),
            realtime: Mutex::new(VecDeque::with_capacity(64)),
            on_change: Mutex::new(None),
        }
    }

    pub fn set_on_change(&self, callback: impl Fn() + Send + Sync + 'static) {
        *self.on_change.lock().unwrap_or_else(PoisonError::into_inner) = Some(Arc::new(callback));
    }

    fn notify(&self) {
        let callback = self.on_change.lock().unwrap_or_else(PoisonError::into_inner).clone();
        if let Some(callback) = callback {
            callback();
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn start_http(
        &self,
        method: &str,
        url: &str,
        path: &str,
        command_id: &str,
        request_headers: Vec<HeaderEntry>,
        request_bytes: &[u8],
        is_protobuf: bool,
    ) -> i64 {
        let id = self.next_id.fetch_add(1, Ordering::Relaxed);
        let entry = HttpEntry {
            id,
            timestamp_ms: now_ms(),
            duration_ms: 0,
            method: method.into(),
            url: redact_url(url),
            path: path.into(),
            command_id: command_id.into(),
            status_code: 0,
            state: "in_flight".into(),
            error: String::new(),
            request_headers: redact_headers(request_headers),
            response_headers: Vec::new(),
            request_size: request_bytes.len() as i64,
            response_size: 0,
            request_body: format_body(request_bytes, is_protobuf),
            response_body: String::new(),
        };
        let mut logs = self.http.lock().unwrap_or_else(PoisonError::into_inner);
        logs.push_front(entry);
        while logs.len() > MAX_ENTRIES {
            logs.pop_back();
        }
        drop(logs);
        self.notify();
        id
    }

    pub fn finish_http(
        &self,
        id: i64,
        status_code: i32,
        response_headers: Vec<HeaderEntry>,
        response_bytes: &[u8],
        is_protobuf: bool,
        error: Option<&str>,
    ) {
        let mut logs = self.http.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some(entry) = logs.iter_mut().find(|item| item.id == id) {
            entry.duration_ms = (now_ms() - entry.timestamp_ms).max(0);
            entry.status_code = status_code;
            entry.response_headers = redact_headers(response_headers);
            entry.response_size = response_bytes.len() as i64;
            entry.response_body = format_body(response_bytes, is_protobuf);
            if let Some(err) = error {
                entry.state = "error".into();
                entry.error = err.into();
            } else if (200..300).contains(&status_code) {
                entry.state = "ok".into();
            } else {
                entry.state = "error".into();
            }
        }
        drop(logs);
        self.notify();
    }

    pub fn list_http(&self) -> HttpLogList {
        let logs = self.http.lock().unwrap_or_else(PoisonError::into_inner);
        HttpLogList {
            items: logs.iter().cloned().collect(),
        }
    }

    pub fn clear_http(&self) {
        self.http.lock().unwrap_or_else(PoisonError::into_inner).clear();
        self.notify();
    }

    pub fn record_realtime(&self, kind: &str, topic: &str, summary: &str, payload: &[u8]) {
        let id = self.next_id.fetch_add(1, Ordering::Relaxed);
        let entry = RealtimeEntry {
            id,
            timestamp_ms: now_ms(),
            kind: kind.into(),
            topic: topic.into(),
            summary: summary.into(),
            payload: format_body(payload, !payload.is_empty()),
            payload_size: payload.len() as i64,
        };
        let mut logs = self.realtime.lock().unwrap_or_else(PoisonError::into_inner);
        logs.push_front(entry);
        while logs.len() > MAX_ENTRIES {
            logs.pop_back();
        }
        drop(logs);
        self.notify();
    }

    pub fn list_realtime(&self) -> RealtimeLogList {
        let logs = self.realtime.lock().unwrap_or_else(PoisonError::into_inner);
        RealtimeLogList {
            items: logs.iter().cloned().collect(),
        }
    }

    pub fn clear_realtime(&self) {
        self.realtime.lock().unwrap_or_else(PoisonError::into_inner).clear();
        self.notify();
    }

    /// Dispatches a `devtools/<method>` JSON request. Returns `Some(json_bytes)` for known methods.
    pub fn dispatch(
        &self,
        method: &str,
        payload: &[u8],
        store: Option<&Store>,
        db_path: Option<String>,
        on_db_mutated: impl FnOnce(),
    ) -> Result<Option<Vec<u8>>> {
        fn encode<T: Serialize>(value: &T) -> Result<Vec<u8>> {
            serde_json::to_vec(value).map_err(|_| SdkError::new("internal"))
        }
        match method {
            "ListHttp" => Ok(Some(encode(&self.list_http())?)),
            "ClearHttp" => {
                self.clear_http();
                Ok(Some(b"{}".to_vec()))
            }
            "ListRealtime" => Ok(Some(encode(&self.list_realtime())?)),
            "ClearRealtime" => {
                self.clear_realtime();
                Ok(Some(b"{}".to_vec()))
            }
            "ListTables" => Ok(Some(encode(&list_tables(store, db_path)?)?)),
            "ReadTable" => {
                let req: ReadTableRequest =
                    serde_json::from_slice(payload).map_err(|_| SdkError::new("invalid_request"))?;
                let store = store.ok_or_else(|| SdkError::new("signed_out"))?;
                let result = read_table(store, &req.table, req.limit, req.offset)?;
                Ok(Some(encode(&result)?))
            }
            "RunSql" => {
                let req: RunSqlRequest =
                    serde_json::from_slice(payload).map_err(|_| SdkError::new("invalid_request"))?;
                let store = store.ok_or_else(|| SdkError::new("signed_out"))?;
                let result = run_sql(store, &req.sql)?;
                if result.error.is_empty() && result.affected_rows > 0 {
                    on_db_mutated();
                }
                Ok(Some(encode(&result)?))
            }
            "ClearTable" => {
                let req: ClearTableRequest =
                    serde_json::from_slice(payload).map_err(|_| SdkError::new("invalid_request"))?;
                let store = store.ok_or_else(|| SdkError::new("signed_out"))?;
                clear_table(store, &req.table)?;
                on_db_mutated();
                Ok(Some(b"{}".to_vec()))
            }
            "DeleteRow" => {
                let req: DeleteRowRequest =
                    serde_json::from_slice(payload).map_err(|_| SdkError::new("invalid_request"))?;
                let store = store.ok_or_else(|| SdkError::new("signed_out"))?;
                delete_row(store, &req.table, req.rowid)?;
                on_db_mutated();
                Ok(Some(b"{}".to_vec()))
            }
            _ => Ok(None),
        }
    }
}

pub fn list_tables(store: Option<&Store>, path: Option<String>) -> Result<TableList> {
    let Some(store) = store else {
        return Ok(TableList {
            has_database: false,
            path: String::new(),
            tables: Vec::new(),
        });
    };
    let tables = store.read(|db| {
        let names = existing_tables(db)?;
        let mut out = Vec::with_capacity(names.len());
        for name in names {
            let quoted = quote_ident(&name);
            let count: i64 = db.query_row(&format!("SELECT COUNT(*) FROM {quoted}"), [], |row| row.get(0))?;
            out.push(TableInfo { name, row_count: count });
        }
        Ok(out)
    })?;
    Ok(TableList {
        has_database: true,
        path: path.unwrap_or_default(),
        tables,
    })
}

pub fn read_table(store: &Store, table: &str, limit: i32, offset: i32) -> Result<QueryResult> {
    let limit = limit.clamp(1, MAX_SQL_ROWS as i32);
    let offset = offset.max(0);
    store.read(|db| {
        ensure_table(db, table)?;
        let quoted = quote_ident(table);
        let sql = format!("SELECT rowid, * FROM {quoted} LIMIT ?1 OFFSET ?2");
        let mut stmt = match db.prepare(&sql) {
            Ok(stmt) => stmt,
            // WITHOUT ROWID tables have no rowid column.
            Err(_) => db.prepare(&format!("SELECT * FROM {quoted} LIMIT ?1 OFFSET ?2"))?,
        };
        let columns: Vec<String> = stmt.column_names().map(Into::into).collect();
        let count = columns.len();
        let rows = stmt
            .query_map(params![limit, offset], |row| read_row(row, count))?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(QueryResult {
            columns,
            rows,
            affected_rows: 0,
            error: String::new(),
        })
    })
}

pub fn run_sql(store: &Store, sql: &str) -> Result<QueryResult> {
    let trimmed = sql.trim();
    if trimmed.is_empty() {
        return Ok(QueryResult {
            columns: Vec::new(),
            rows: Vec::new(),
            affected_rows: 0,
            error: "Empty SQL query".into(),
        });
    }
    store.read(|db| match db.prepare(trimmed) {
        Err(error) => Ok(QueryResult {
            columns: Vec::new(),
            rows: Vec::new(),
            affected_rows: 0,
            error: error.to_string(),
        }),
        Ok(mut stmt) => {
            if stmt.column_count() > 0 {
                let columns: Vec<String> = stmt.column_names().map(Into::into).collect();
                let count = columns.len();
                let mut rows = Vec::new();
                match stmt.query([]) {
                    Ok(mut cursor) => {
                        while let Some(row) = cursor.next()? {
                            if rows.len() >= MAX_SQL_ROWS {
                                break;
                            }
                            rows.push(read_row(row, count)?);
                        }
                        Ok(QueryResult {
                            columns,
                            rows,
                            affected_rows: 0,
                            error: String::new(),
                        })
                    }
                    Err(error) => Ok(QueryResult {
                        columns: Vec::new(),
                        rows: Vec::new(),
                        affected_rows: 0,
                        error: error.to_string(),
                    }),
                }
            } else {
                match stmt.execute([]) {
                    Ok(changed) => Ok(QueryResult {
                        columns: Vec::new(),
                        rows: Vec::new(),
                        affected_rows: changed as i64,
                        error: String::new(),
                    }),
                    Err(error) => Ok(QueryResult {
                        columns: Vec::new(),
                        rows: Vec::new(),
                        affected_rows: 0,
                        error: error.to_string(),
                    }),
                }
            }
        }
    })
}

pub fn clear_table(store: &Store, table: &str) -> Result<()> {
    store.write(|tx| {
        ensure_table(tx, table)?;
        let quoted = quote_ident(table);
        tx.execute(&format!("DELETE FROM {quoted}"), [])?;
        Ok(())
    })?;
    store.scrub()
}

pub fn delete_row(store: &Store, table: &str, rowid: i64) -> Result<()> {
    store.write(|tx| {
        ensure_table(tx, table)?;
        let quoted = quote_ident(table);
        tx.execute(&format!("DELETE FROM {quoted} WHERE rowid = ?1"), [rowid])?;
        Ok(())
    })?;
    store.scrub()
}

fn existing_tables(db: &Connection) -> Result<Vec<String>> {
    let mut stmt =
        db.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name")?;
    let rows = stmt.query_map([], |row| row.get(0))?;
    Ok(rows.collect::<rusqlite::Result<Vec<String>>>()?)
}

fn ensure_table(db: &Connection, table: &str) -> Result<()> {
    if existing_tables(db)?.iter().any(|name| name == table) {
        Ok(())
    } else {
        Err(SdkError::new("not_found"))
    }
}

fn quote_ident(name: &str) -> String {
    format!("\"{}\"", name.replace('"', "\"\""))
}

fn read_row(row: &rusqlite::Row<'_>, count: usize) -> rusqlite::Result<SqlRow> {
    let mut values = Vec::with_capacity(count);
    for idx in 0..count {
        let text = match row.get_ref(idx)? {
            ValueRef::Null => "NULL".into(),
            ValueRef::Integer(i) => i.to_string(),
            ValueRef::Real(f) => f.to_string(),
            ValueRef::Text(bytes) => String::from_utf8_lossy(bytes).into_owned(),
            ValueRef::Blob(bytes) => format_blob(bytes),
        };
        values.push(text);
    }
    Ok(SqlRow { values })
}

fn format_blob(bytes: &[u8]) -> String {
    if bytes.is_empty() {
        return "[blob 0 B]".into();
    }
    let decoded = format_body(bytes, true);
    let single_line = decoded.replace('\n', ", ");
    if single_line.len() > 160 {
        format!("[blob {} B] {}…", bytes.len(), &single_line[..160])
    } else {
        format!("[blob {} B] {single_line}", bytes.len())
    }
}

fn redact_headers(headers: Vec<HeaderEntry>) -> Vec<HeaderEntry> {
    headers
        .into_iter()
        .map(|mut header| {
            let lower = header.name.to_ascii_lowercase();
            if matches!(lower.as_str(), "authorization" | "cookie" | "set-cookie") {
                header.value = redact_secret(&header.value);
            }
            header
        })
        .collect()
}

fn redact_secret(value: &str) -> String {
    if let Some((scheme, token)) = value.split_once(' ') {
        let prefix: String = token.chars().take(6).collect();
        format!("{scheme} {prefix}…")
    } else {
        let prefix: String = value.chars().take(6).collect();
        format!("{prefix}…")
    }
}

fn redact_url(url: &str) -> String {
    if let Some((base, _query)) = url.split_once('?') {
        format!("{base}?<redacted>")
    } else {
        url.into()
    }
}

fn format_body(bytes: &[u8], try_protobuf: bool) -> String {
    if bytes.is_empty() {
        return String::new();
    }
    let truncated = bytes.len() > MAX_BODY_BYTES;
    let slice = &bytes[..bytes.len().min(MAX_BODY_BYTES)];
    let mut text = if try_protobuf {
        decode_proto_wire(slice, 0)
            .or_else(|| std::str::from_utf8(slice).ok().map(Into::into))
            .unwrap_or_else(|| format!("[binary {} B]", bytes.len()))
    } else if let Ok(s) = std::str::from_utf8(slice) {
        s.into()
    } else {
        format!("[binary {} B]", bytes.len())
    };
    if truncated {
        text.push_str(&format!("\n… ({} B total)", bytes.len()));
    }
    text
}

/// Lightweight Protobuf wire-format pretty printer for debug inspection.
fn decode_proto_wire(mut buf: &[u8], depth: usize) -> Option<String> {
    if depth > 4 || buf.is_empty() {
        return None;
    }
    let mut lines = Vec::new();
    let indent = "  ".repeat(depth);
    while !buf.is_empty() {
        let tag = read_varint(&mut buf)?;
        let field = tag >> 3;
        let wire = tag & 0x07;
        if field == 0 {
            return None;
        }
        match wire {
            0 => {
                let value = read_varint(&mut buf)?;
                lines.push(format!("{indent}{field}: {value}"));
            }
            1 => {
                if buf.len() < 8 {
                    return None;
                }
                let value = u64::from_le_bytes(buf[..8].try_into().ok()?);
                buf = &buf[8..];
                lines.push(format!("{indent}{field}: {value}"));
            }
            2 => {
                let len = usize::try_from(read_varint(&mut buf)?).ok()?;
                if buf.len() < len {
                    return None;
                }
                let data = &buf[..len];
                buf = &buf[len..];
                if let Ok(text) = std::str::from_utf8(data)
                    && text.chars().all(|c| !c.is_control() || matches!(c, '\n' | '\r' | '\t'))
                {
                    lines.push(format!("{indent}{field}: {text:?}"));
                } else if let Some(nested) = decode_proto_wire(data, depth + 1) {
                    lines.push(format!("{indent}{field}: {{\n{nested}\n{indent}}}"));
                } else {
                    lines.push(format!("{indent}{field}: <{} bytes>", data.len()));
                }
            }
            5 => {
                if buf.len() < 4 {
                    return None;
                }
                let value = u32::from_le_bytes(buf[..4].try_into().ok()?);
                buf = &buf[4..];
                lines.push(format!("{indent}{field}: {value}"));
            }
            _ => return None,
        }
    }
    Some(lines.join("\n"))
}

fn read_varint(buf: &mut &[u8]) -> Option<u64> {
    let mut result: u64 = 0;
    let mut shift = 0;
    while !buf.is_empty() && shift < 64 {
        let byte = buf[0];
        *buf = &buf[1..];
        result |= u64::from(byte & 0x7f) << shift;
        if byte & 0x80 == 0 {
            return Some(result);
        }
        shift += 7;
    }
    None
}
