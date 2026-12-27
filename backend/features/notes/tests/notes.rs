use foundation_proto::notes::*;
use foundation_proto::realtime::{ChangeList, ChangesRequest, Operation};
use foundation_test_support::{Person, TestApp, app};
use prost::Message;
use uuid::Uuid;

async fn write<Request: Message, Answer: Message + Default>(
    app: &TestApp,
    who: &Person,
    method: &str,
    request: Request,
) -> Result<Answer, String> {
    app.command(&format!("notes/{method}"), &who.access_token, Uuid::now_v7(), &request)
        .await
}

fn draft(workspace: &str, title: &str) -> CreateNote {
    CreateNote {
        id: Uuid::now_v7().to_string(),
        title: title.into(),
        body: Some("two litres".into()),
        pinned: false,
        workspace_id: workspace.into(),
    }
}

async fn create(app: &TestApp, who: &Person, title: &str) -> Note {
    write(app, who, "Create", draft(&who.workspace_id, title))
        .await
        .unwrap()
}

fn retitle(note: &Note, base_version: i64, title: &str) -> UpdateNote {
    UpdateNote {
        id: note.id.clone(),
        base_version,
        title: Some(title.into()),
        body: None,
        pinned: None,
    }
}

async fn delete(app: &TestApp, who: &Person, note: &Note) -> Result<Deleted, String> {
    write(app, who, "Delete", DeleteNote { id: note.id.clone() }).await
}

async fn list(app: &TestApp, who: &Person, workspace: &str) -> Result<Vec<String>, String> {
    let request = ListNotes {
        workspace_id: workspace.into(),
        search: None,
        after_id: None,
    };
    let list: NoteList = app.call("notes/List", Some(&who.access_token), &request).await?;
    Ok(list.items.into_iter().map(|note| note.title).collect())
}

async fn changes(app: &TestApp, who: &Person, after_seq: i64) -> ChangeList {
    let request = ChangesRequest {
        workspace_id: who.workspace_id.clone(),
        after_seq,
    };
    app.call("realtime/Changes", Some(&who.access_token), &request)
        .await
        .unwrap()
}

#[tokio::test]
async fn writing_changing_and_reading_a_note() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let note = create(&app, &ayu, "Milk").await;
    assert_eq!((note.version, note.body.as_deref()), (1, Some("two litres")));

    let changed: Note = write(&app, &ayu, "Update", retitle(&note, 1, "Oat milk"))
        .await
        .unwrap();
    assert_eq!(
        (changed.version, changed.title.as_str(), changed.body.as_deref()),
        (2, "Oat milk", Some("two litres"))
    );
    assert!(changed.updated_at_ms >= note.updated_at_ms);
    assert_eq!(list(&app, &ayu, &ayu.workspace_id).await.unwrap(), ["Oat milk"]);

    let log = changes(&app, &ayu, 0).await;
    let seen: Vec<_> = log
        .items
        .iter()
        .map(|c| (c.seq, c.feature.as_str(), c.operation(), c.version))
        .collect();
    assert_eq!(
        seen,
        [(1, "notes", Operation::Saved, 1), (2, "notes", Operation::Saved, 2)]
    );
}

#[tokio::test]
async fn text_that_cannot_be_stored_is_refused_for_good() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let refused = write::<_, Note>(&app, &ayu, "Create", draft(&ayu.workspace_id, "Mi\0lk")).await;
    // Not `internal`, which a device would try again and again.
    assert_eq!(refused.unwrap_err(), "invalid_request");
}

#[tokio::test]
async fn an_edit_of_an_old_version_is_refused() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let note = create(&app, &ayu, "Milk").await;
    let (first, second) = tokio::join!(
        write::<_, Note>(&app, &ayu, "Update", retitle(&note, 1, "A")),
        write::<_, Note>(&app, &ayu, "Update", retitle(&note, 1, "B")),
    );
    assert_eq!([&first, &second].iter().filter(|answer| answer.is_ok()).count(), 1);
    assert_eq!(first.and(second).unwrap_err(), "version_conflict");
}

#[tokio::test]
async fn deleting_twice_succeeds_and_nothing_brings_it_back_by_accident() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let request = draft(&ayu.workspace_id, "Milk");
    let note: Note = write(&app, &ayu, "Create", request.clone()).await.unwrap();
    let first = delete(&app, &ayu, &note).await.unwrap();
    let second = delete(&app, &ayu, &note).await.unwrap();
    assert_eq!((first.version, second.version), (2, 2));
    assert!(list(&app, &ayu, &ayu.workspace_id).await.unwrap().is_empty());

    // An edit from a device that was offline, and a very late retry of the create.
    assert_eq!(
        write::<_, Note>(&app, &ayu, "Update", retitle(&note, 1, "A"))
            .await
            .unwrap_err(),
        "deleted"
    );
    assert_eq!(
        write::<_, Note>(&app, &ayu, "Create", request).await.unwrap_err(),
        "deleted"
    );
    let log = changes(&app, &ayu, 0).await;
    assert_eq!(
        log.items.iter().map(|change| change.operation()).collect::<Vec<_>>(),
        [Operation::Saved, Operation::Deleted]
    );
}

#[tokio::test]
async fn a_very_late_repeat_of_a_create_changes_nothing() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let request = draft(&ayu.workspace_id, "Milk");
    let note: Note = write(&app, &ayu, "Create", request.clone()).await.unwrap();
    let changed: Note = write(&app, &ayu, "Update", retitle(&note, 1, "Oat milk"))
        .await
        .unwrap();
    // A new command id, as if the stored answer had been cleaned up.
    let repeated: Note = write(&app, &ayu, "Create", request).await.unwrap();
    assert_eq!(repeated, changed);
    assert_eq!(changes(&app, &ayu, 0).await.latest_seq, 2);
}

#[tokio::test]
async fn a_deleted_note_can_be_restored_for_thirty_days() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let (kept, gone) = (create(&app, &ayu, "Milk").await, create(&app, &ayu, "Secret").await);
    delete(&app, &ayu, &kept).await.unwrap();
    delete(&app, &ayu, &gone).await.unwrap();
    sqlx::query("UPDATE notes SET deleted_at = now() - interval '31 days' WHERE id = $1::uuid")
        .bind(&gone.id)
        .execute(&app.db)
        .await
        .unwrap();
    app.clean_up().await;

    let restored: Note = write(&app, &ayu, "Restore", RestoreNote { id: kept.id.clone() })
        .await
        .unwrap();
    assert_eq!((restored.version, restored.title.as_str()), (3, "Milk"));
    // Restoring twice is fine.
    let again: Note = write(&app, &ayu, "Restore", RestoreNote { id: kept.id }).await.unwrap();
    assert_eq!(again.version, 3);

    assert_eq!(
        write::<_, Note>(&app, &ayu, "Restore", RestoreNote { id: gone.id.clone() })
            .await
            .unwrap_err(),
        "deleted"
    );
    assert_eq!(delete(&app, &ayu, &gone).await.unwrap().version, 2);
    let stored: Vec<String> = sqlx::query_scalar("SELECT n::text FROM notes n")
        .fetch_all(&app.db)
        .await
        .unwrap();
    assert!(
        stored.len() == 2 && stored.iter().all(|row| !row.contains("Secret")),
        "{stored:?}"
    );
}

#[tokio::test]
async fn outsiders_get_nowhere() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let eve = Person::sign_up(&app, "eve@example.com").await;
    let note = create(&app, &ayu, "Milk").await;
    assert_eq!(list(&app, &eve, &ayu.workspace_id).await.unwrap_err(), "not_found");
    let answers = [
        write::<_, Note>(&app, &eve, "Create", draft(&ayu.workspace_id, "x"))
            .await
            .unwrap_err(),
        write::<_, Note>(&app, &eve, "Update", retitle(&note, 1, "x"))
            .await
            .unwrap_err(),
        delete(&app, &eve, &note).await.unwrap_err(),
        write::<_, Note>(&app, &eve, "Restore", RestoreNote { id: note.id.clone() })
            .await
            .unwrap_err(),
        delete(
            &app,
            &eve,
            &Note {
                id: Uuid::now_v7().to_string(),
                ..note.clone()
            },
        )
        .await
        .unwrap_err(),
    ];
    assert!(answers.iter().all(|key| key == "not_found"), "{answers:?}");
    // Reading by id from their own workspace doesn't show it either.
    let request = GetNotes {
        workspace_id: eve.workspace_id.clone(),
        ids: vec![note.id.clone(), "x".into()],
    };
    let found: NoteList = app.call("notes/Get", Some(&eve.access_token), &request).await.unwrap();
    assert!(found.items.is_empty());
    // Taking an id that exists elsewhere says nothing about where.
    let taken = CreateNote {
        id: note.id.clone(),
        ..draft(&eve.workspace_id, "x")
    };
    assert_eq!(
        write::<_, Note>(&app, &eve, "Create", taken).await.unwrap_err(),
        "id_taken"
    );
    assert_eq!(list(&app, &ayu, &ayu.workspace_id).await.unwrap(), ["Milk"]);
}

#[tokio::test]
async fn long_lists_come_in_pages_and_can_be_searched() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    sqlx::query(
        "INSERT INTO notes (id, workspace_id, title) SELECT gen_random_uuid(), $1::uuid, 'Note ' || n FROM generate_series(1, 450) n",
    )
    .bind(&ayu.workspace_id)
    .execute(&app.db)
    .await
    .unwrap();
    let mut request = ListNotes {
        workspace_id: ayu.workspace_id.clone(),
        search: None,
        after_id: None,
    };
    let mut ids = std::collections::HashSet::new();
    let mut pages = 0;
    loop {
        let page: NoteList = app.call("notes/List", Some(&ayu.access_token), &request).await.unwrap();
        request.after_id = page.items.last().map(|note| note.id.clone());
        ids.extend(page.items.into_iter().map(|note| note.id));
        pages += 1;
        if !page.more {
            break;
        }
    }
    assert_eq!((ids.len(), pages), (450, 3));

    let search = |text: &str| ListNotes {
        workspace_id: ayu.workspace_id.clone(),
        search: Some(text.into()),
        after_id: None,
    };
    let found: NoteList = app
        .call("notes/List", Some(&ayu.access_token), &search("NOTE 44"))
        .await
        .unwrap();
    assert_eq!(found.items.len(), 11);
    // Signs that mean something in SQL patterns are plain text here.
    let found: NoteList = app
        .call("notes/List", Some(&ayu.access_token), &search("%"))
        .await
        .unwrap();
    assert!(found.items.is_empty());
}

#[tokio::test]
async fn bad_input_is_named() {
    let app = app().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    let draft = |title: String, body: String| CreateNote {
        title,
        body: Some(body),
        ..draft(&ayu.workspace_id, "")
    };
    for (request, key) in [
        (draft(" ".into(), String::new()), "title_required"),
        (draft("x".repeat(201), String::new()), "title_too_long"),
        (draft("x".into(), "x".repeat(100_001)), "body_too_long"),
        (
            CreateNote {
                id: "x".into(),
                ..draft("x".into(), String::new())
            },
            "invalid_id",
        ),
    ] {
        assert_eq!(write::<_, Note>(&app, &ayu, "Create", request).await.unwrap_err(), key);
    }
}
