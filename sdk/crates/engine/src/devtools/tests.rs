use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};

use foundation_proto::notes::CreateNote;
use foundation_proto::realtime::Change;
use prost::Message;

use super::*;
use crate::store::Store;

#[test]
fn http_entries_record_lifecycle_redact_auth_and_respect_ring_limit() {
    let changes = Arc::new(AtomicUsize::new(0));
    let devtools = DevTools::new();
    let counter = changes.clone();
    devtools.set_on_change(move || {
        counter.fetch_add(1, Ordering::Relaxed);
    });

    let body = CreateNote {
        id: "note-1".into(),
        workspace_id: "ws-1".into(),
        title: "Buy coffee".into(),
        body: Some("Oat latte".into()),
        pinned: true,
    }
    .encode_to_vec();

    let id = devtools.start_http(
        "POST",
        "http://localhost:8090/api/notes/Create",
        "notes/Create",
        "cmd-1",
        vec![
            HeaderEntry::new("authorization", "Bearer super_secret_jwt_token_value_123456"),
            HeaderEntry::new("x-command-id", "cmd-1"),
        ],
        &body,
        true,
    );

    let in_flight = devtools.list_http();
    assert_eq!(in_flight.items.len(), 1);
    let entry = &in_flight.items[0];
    assert_eq!(entry.id, id);
    assert_eq!(entry.state, "in_flight");
    assert_eq!(entry.method, "POST");
    assert_eq!(entry.path, "notes/Create");
    let auth = entry
        .request_headers
        .iter()
        .find(|h| h.name == "authorization")
        .expect("auth header");
    assert!(!auth.value.contains("super_secret_jwt_token_value_123456"));
    assert!(auth.value.starts_with("Bearer "));
    assert!(entry.request_body.contains("Buy coffee"));
    assert!(entry.request_body.contains("Oat latte"));

    devtools.finish_http(
        id,
        200,
        vec![HeaderEntry::new("content-type", "application/x-protobuf")],
        &body,
        true,
        None,
    );

    let done = devtools.list_http();
    assert_eq!(done.items[0].state, "ok");
    assert_eq!(done.items[0].status_code, 200);
    assert!(done.items[0].response_body.contains("Buy coffee"));
    assert!(changes.load(Ordering::Relaxed) >= 2);

    // Ring buffer caps at MAX_ENTRIES and keeps newest first.
    for i in 0..(MAX_ENTRIES + 25) {
        let req_id = devtools.start_http(
            "GET",
            &format!("https://example.com/{i}"),
            &format!("p/{i}"),
            "",
            vec![],
            &[],
            false,
        );
        devtools.finish_http(req_id, 200, vec![], b"ok", false, None);
    }
    let capped = devtools.list_http();
    assert_eq!(capped.items.len(), MAX_ENTRIES);
    assert!(capped.items[0].id > capped.items[MAX_ENTRIES - 1].id);

    devtools.clear_http();
    assert!(devtools.list_http().items.is_empty());
}

#[test]
fn realtime_entries_record_mqtt_events_and_decode_protobuf() {
    let devtools = DevTools::new();
    let change = Change {
        seq: 42,
        feature: "notes".into(),
        entity_id: "note-9".into(),
        operation: 1,
        version: 3,
    }
    .encode_to_vec();

    devtools.record_realtime("connecting", "", "Connecting to localhost:1883", &[]);
    devtools.record_realtime("connected", "workspace/ws-1/events", "Subscribed to 2 topics", &[]);
    devtools.record_realtime("message", "workspace/ws-1/events", "notes/note-9", &change);

    let list = devtools.list_realtime();
    assert_eq!(list.items.len(), 3);
    // Newest first.
    assert_eq!(list.items[0].kind, "message");
    assert_eq!(list.items[0].topic, "workspace/ws-1/events");
    assert_eq!(list.items[0].payload_size, change.len() as i64);
    assert!(list.items[0].payload.contains("notes"));
    assert!(list.items[0].payload.contains("note-9"));
    assert_eq!(list.items[2].kind, "connecting");

    devtools.clear_realtime();
    assert!(devtools.list_realtime().items.is_empty());
}

#[test]
fn local_db_lists_tables_reads_rows_runs_sql_and_deletes() {
    let empty = list_tables(None, None).unwrap();
    assert!(!empty.has_database);
    assert!(empty.tables.is_empty());

    let dir = std::env::temp_dir().join(format!("devtools-test-{}", uuid::Uuid::now_v7()));
    std::fs::create_dir_all(&dir).unwrap();
    let db_path = dir.join("user.db");
    let store = Store::open(&db_path).unwrap();

    store
        .write(|tx| {
            tx.execute("INSERT INTO places (workspace_id, seq) VALUES (?1, ?2)", ("ws-1", 10))?;
            tx.execute("INSERT INTO places (workspace_id, seq) VALUES (?1, ?2)", ("ws-2", 20))?;
            tx.execute(
                "INSERT INTO records (feature, id, workspace_id, version, local) VALUES (?1, ?2, ?3, ?4, ?5)",
                ("notes", "n1", "ws-1", 1, b"hello".as_slice()),
            )?;
            Ok(())
        })
        .unwrap();

    let tables = list_tables(Some(&store), Some(db_path.to_string_lossy().into_owned())).unwrap();
    assert!(tables.has_database);
    let places = tables.tables.iter().find(|t| t.name == "places").expect("places table");
    assert_eq!(places.row_count, 2);
    let records = tables
        .tables
        .iter()
        .find(|t| t.name == "records")
        .expect("records table");
    assert_eq!(records.row_count, 1);

    let rows = read_table(&store, "places", 50, 0).unwrap();
    assert_eq!(rows.columns, vec!["rowid", "workspace_id", "seq"]);
    assert_eq!(rows.rows.len(), 2);
    let first_rowid: i64 = rows.rows[0].values[0].parse().unwrap();

    // Unknown or injected table name is refused.
    let rejected = read_table(&store, "places; DROP TABLE places", 50, 0);
    assert!(rejected.is_err());

    // Custom SQL SELECT and UPDATE.
    let select = run_sql(&store, "SELECT workspace_id, seq FROM places ORDER BY seq").unwrap();
    assert!(select.error.is_empty());
    assert_eq!(select.columns, vec!["workspace_id", "seq"]);
    assert_eq!(select.rows.len(), 2);
    assert_eq!(select.rows[0].values, vec!["ws-1", "10"]);

    let update = run_sql(&store, "UPDATE places SET seq = 99 WHERE workspace_id = 'ws-1'").unwrap();
    assert!(update.error.is_empty());
    assert_eq!(update.affected_rows, 1);

    let invalid = run_sql(&store, "SELECT * FROM missing_table").unwrap();
    assert!(!invalid.error.is_empty());

    // Delete single row by rowid.
    delete_row(&store, "places", first_rowid).unwrap();
    let after_delete = read_table(&store, "places", 50, 0).unwrap();
    assert_eq!(after_delete.rows.len(), 1);

    // Clear entire table.
    clear_table(&store, "records").unwrap();
    let after_clear = read_table(&store, "records", 50, 0).unwrap();
    assert!(after_clear.rows.is_empty());

    let _ = std::fs::remove_dir_all(&dir);
}
