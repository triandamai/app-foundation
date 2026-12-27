//! What the generated Rust code promises: bytes that every language agrees on, and a handler that
//! can run on several threads.

use foundation_proto::notes::{
    CreateNote, DeleteNote, Deleted, GetNotes, ListNotes, Note, NoteList, NotesHandler, RestoreNote, UpdateNote,
};
use prost::Message;

/// The same request, recorded from the Kotlin and TypeScript encoders.
const CREATE: &str = "0a2430313939663061612d376331652d373030302d383030302d303030303030303030303031120d42656c69206b6f706920e298952001";

fn bytes(hex: &str) -> Vec<u8> {
    (0..hex.len()).step_by(2).map(|i| u8::from_str_radix(&hex[i..i + 2], 16).unwrap()).collect()
}

fn create() -> CreateNote {
    CreateNote {
        id: "0199f0aa-7c1e-7000-8000-000000000001".into(),
        title: "Beli kopi ☕".into(),
        body: None,
        pinned: true,
        // Empty, like everything that is empty, isn't sent.
        workspace_id: String::new(),
    }
}

#[derive(Debug, PartialEq)]
enum Error {
    Unreadable,
    NotFound,
}

impl From<prost::DecodeError> for Error {
    fn from(_: prost::DecodeError) -> Self {
        Self::Unreadable
    }
}

struct Notes;

impl NotesHandler for Notes {
    type Context = ();
    type Error = Error;

    async fn create(&self, _: &(), request: CreateNote) -> Result<Note, Error> {
        tokio::task::yield_now().await;
        Ok(Note { id: request.id, title: request.title, pinned: request.pinned, version: 1, ..Default::default() })
    }
    async fn update(&self, _: &(), _: UpdateNote) -> Result<Note, Error> {
        Err(Error::NotFound)
    }
    async fn delete(&self, _: &(), request: DeleteNote) -> Result<Deleted, Error> {
        Ok(Deleted { id: request.id, version: 2 })
    }
    async fn restore(&self, _: &(), _: RestoreNote) -> Result<Note, Error> {
        Err(Error::NotFound)
    }
    async fn get(&self, _: &(), _: GetNotes) -> Result<NoteList, Error> {
        Ok(NoteList::default())
    }
    async fn list(&self, _: &(), _: ListNotes) -> Result<NoteList, Error> {
        Ok(NoteList::default())
    }
}

#[test]
fn rust_reads_and_writes_the_same_bytes_as_the_other_languages() {
    assert_eq!(create().encode_to_vec(), bytes(CREATE));
    assert_eq!(CreateNote::decode(bytes(CREATE).as_slice()).unwrap(), create());
}

#[tokio::test(flavor = "multi_thread")]
async fn dispatch_runs_a_method_by_name_on_another_thread() {
    let answer = tokio::spawn(async { Notes.dispatch(&(), "Create", &bytes(CREATE)).await }).await.unwrap();
    let note = Note::decode(answer.unwrap().unwrap().as_slice()).unwrap();
    assert_eq!((note.title.as_str(), note.version), ("Beli kopi ☕", 1));
}

#[tokio::test]
async fn dispatch_tells_unknown_methods_bad_bytes_and_failures_apart() {
    assert_eq!(Notes.dispatch(&(), "Nothing", &[]).await, Ok(None));
    assert_eq!(Notes.dispatch(&(), "Create", &[0xff]).await, Err(Error::Unreadable));
    assert_eq!(Notes.dispatch(&(), "Update", &[]).await, Err(Error::NotFound));
    assert_eq!(Notes::METHODS, ["Create", "Update", "Delete", "Restore", "Get", "List"]);
}
