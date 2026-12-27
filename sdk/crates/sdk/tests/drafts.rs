//! Writing a note: nothing typed is lost, and nothing of someone else's is replaced unseen.

mod common;

use std::time::Duration;

use common::*;
use foundation_proto::note_drafts::{Done, DraftRequest, EditDraft, GetDraft, NoteDraft};
use foundation_proto::notes::{Note, RestoreNote};
use foundation_test_support::{Person, TestApp};
use prost::Message;
use uuid::Uuid;

async fn person() -> (TestApp, Person) {
    let app = live().await;
    let ayu = Person::sign_up(&app, "ayu@example.com").await;
    (app, ayu)
}

/// A screen with one note open.
struct Screen<'a> {
    device: &'a Device,
    id: String,
    watch: String,
    number: i64,
}

impl<'a> Screen<'a> {
    fn open(device: &'a Device, id: &str) -> Self {
        let request = GetDraft {
            workspace_id: device.workspace_id.clone(),
            id: id.into(),
        };
        Self {
            device,
            id: id.into(),
            watch: device.watch("note_drafts/Get", request),
            number: 0,
        }
    }

    fn new_note(device: &'a Device) -> Self {
        Self::open(device, &Uuid::now_v7().to_string())
    }

    async fn sees(&self, what: &str, right: impl Fn(&NoteDraft) -> bool) {
        self.device.sees(&self.watch, what, right).await;
    }

    fn shown(&self) -> NoteDraft {
        let reports = self.device.reports::<NoteDraft>(&self.watch);
        reports.last().cloned().and_then(Result::ok).unwrap_or_default()
    }

    async fn types(&mut self, title: &str, body: &str) -> NoteDraft {
        let shown = self.shown();
        self.number = self.number.max(shown.number) + 1;
        let request = EditDraft {
            workspace_id: self.device.workspace_id.clone(),
            id: self.id.clone(),
            number: self.number,
            title: title.into(),
            body: body.into(),
            pinned: shown.pinned,
            version: shown.version,
        };
        self.device.call("note_drafts/Edit", request).await.unwrap()
    }

    async fn asks<Answer: Message + Default>(&self, method: &str) -> Answer {
        let request = DraftRequest {
            workspace_id: self.device.workspace_id.clone(),
            id: self.id.clone(),
        };
        self.device
            .call(&format!("note_drafts/{method}"), request)
            .await
            .unwrap()
    }

    async fn close(self) {
        self.asks::<Done>("Close").await;
        self.device.engine.as_ref().unwrap().unwatch(&self.watch);
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn a_note_is_saved_a_moment_after_the_last_change() {
    let (app, ayu) = person().await;
    let phone = Device::of(&app, &ayu).await;
    phone.offline().await;
    let mut screen = Screen::new_note(&phone);
    screen
        .sees("an empty page", |draft| {
            !draft.exists && !draft.gone && draft.version == 0
        })
        .await;
    for title in ["M", "Mi", "Mil", "Milk "] {
        let shown = screen.types(title, "").await;
        assert_eq!(
            (shown.title.as_str(), shown.unsaved, shown.exists),
            (title, true, false)
        );
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    assert!(phone.titles().await.is_empty(), "not while someone types");
    screen
        .sees("it is saved, and the space stays", |draft| {
            draft.exists && !draft.unsaved && draft.title == "Milk "
        })
        .await;
    assert_eq!(phone.titles().await, ["Milk"]);
    assert_eq!(phone.status().await.unsent, 1, "saved once");

    screen.types("Milk", "two litres").await;
    screen
        .sees("the text is saved", |draft| {
            !draft.unsaved && draft.body == "two litres"
        })
        .await;
    phone.online().await;
    phone.settled().await;
    screen.types("Milk", "three litres").await;
    phone.server.requests();
    screen
        .sees("it is saved on top of the server's version", |draft| {
            !draft.unsaved && draft.body == "three litres"
        })
        .await;
    phone.settled().await;
    assert_eq!(phone.note("Milk").await.body.as_deref(), Some("three litres"));
    assert!(phone.problems().await.is_empty());
}

#[tokio::test(flavor = "multi_thread")]
async fn typed_text_survives_a_sudden_end() {
    let (app, ayu) = person().await;
    let mut phone = Device::of(&app, &ayu).await;
    phone.offline().await;
    Screen::new_note(&phone).types("", "Rice\nEggs").await;
    phone.restart();
    phone.shows(&["Rice"]).await;
    assert_eq!(phone.note("Rice").await.body.as_deref(), Some("Rice\nEggs"));
}

#[tokio::test(flavor = "multi_thread")]
async fn closing_saves_at_once_and_finds_a_title() {
    let (app, ayu) = person().await;
    let phone = Device::of(&app, &ayu).await;
    phone.offline().await;
    let mut screen = Screen::new_note(&phone);
    screen.types("", "\n  Rice \nEggs").await;
    screen.close().await;
    assert_eq!(phone.titles().await, ["Rice"]);
    let mut empty = Screen::new_note(&phone);
    empty.types(" ", "").await;
    empty.close().await;
    assert_eq!(phone.titles().await, ["Rice"], "an empty page isn't a note");
    let note = phone.note("Rice").await;
    let mut screen = Screen::open(&phone, &note.id);
    screen.sees("the note", |draft| draft.exists).await;
    screen.types("", "").await;
    screen.close().await;
    assert_eq!(
        phone.titles().await,
        ["Rice"],
        "a note keeps its title when it's left without one"
    );
}

#[tokio::test(flavor = "multi_thread")]
async fn going_to_the_background_saves_at_once() {
    let (app, ayu) = person().await;
    let phone = Device::of(&app, &ayu).await;
    phone.offline().await;
    let mut screen = Screen::new_note(&phone);
    screen.types("Milk", "").await;
    phone.engine.as_ref().unwrap().set_active(false);
    tokio::time::sleep(Duration::from_millis(200)).await;
    assert_eq!(phone.titles().await, ["Milk"]);
}

/// Both have the note open, and the laptop's text gets there first.
async fn conflict<'a>(phone: &'a Device, laptop: &Device) -> Screen<'a> {
    let note = phone.create("Milk").await;
    laptop.shows(&["Milk"]).await;
    phone.settled().await;
    let mut screen = Screen::open(phone, &note.id);
    screen
        .sees("the note", |draft| draft.title == "Milk" && draft.version == 1)
        .await;
    // Too long to save, so the text is still unsaved when the other one arrives.
    screen.types(&"Oat milk ".repeat(40), "").await;
    screen
        .sees("why it isn't saved", |draft| {
            draft.problem == "title_too_long" && draft.unsaved
        })
        .await;
    laptop.retitle(&laptop.note("Milk").await, "Soy milk").await.unwrap();
    screen
        .sees("the conflict, with the own text", |draft| {
            draft.conflict && draft.title.starts_with("Oat")
        })
        .await;
    screen.types("Oat milk", "").await;
    screen
        .sees("still a choice", |draft| draft.conflict && draft.title == "Oat milk")
        .await;
    tokio::time::sleep(Duration::from_millis(700)).await;
    assert_eq!(phone.titles().await, ["Soy milk"], "nothing is replaced unseen");
    screen
}

#[tokio::test(flavor = "multi_thread")]
async fn a_conflict_waits_for_a_choice_also_after_closing() {
    let (app, ayu) = person().await;
    let (mut phone, laptop) = (Device::of(&app, &ayu).await, Device::of(&app, &ayu).await);
    let screen = conflict(&phone, &laptop).await;
    let id = screen.id.clone();
    screen.close().await;
    phone.restart();
    let screen = Screen::open(&phone, &id);
    screen
        .sees("the same choice", |draft| draft.conflict && draft.title == "Oat milk")
        .await;
    let mine: NoteDraft = screen.asks("KeepMine").await;
    assert!(!mine.conflict);
    laptop.shows(&["Oat milk"]).await;
    phone.settled().await;
    assert!(phone.problems().await.is_empty());
}

#[tokio::test(flavor = "multi_thread")]
async fn taking_the_other_text_ends_a_conflict() {
    let (app, ayu) = person().await;
    let (phone, laptop) = (Device::of(&app, &ayu).await, Device::of(&app, &ayu).await);
    let mut screen = conflict(&phone, &laptop).await;
    let theirs: NoteDraft = screen.asks("UseTheirs").await;
    assert_eq!(
        (theirs.title.as_str(), theirs.conflict, theirs.unsaved),
        ("Soy milk", false, false)
    );
    screen.sees("their text", |draft| draft.title == "Soy milk").await;
    screen.types("Soy milk, two", "").await;
    laptop.shows(&["Soy milk, two"]).await;
}

#[tokio::test(flavor = "multi_thread")]
async fn an_open_note_follows_other_devices_while_nothing_is_typed() {
    let (app, ayu) = person().await;
    let (phone, laptop) = (Device::of(&app, &ayu).await, Device::of(&app, &ayu).await);
    let mut screen = Screen::new_note(&phone);
    screen.types("Milk", "").await;
    laptop.shows(&["Milk"]).await;
    laptop.retitle(&laptop.note("Milk").await, "Soy milk").await.unwrap();
    screen
        .sees("the other text", |draft| {
            draft.title == "Soy milk" && !draft.unsaved && !draft.conflict
        })
        .await;
    // It arrived, but this screen was a moment too late to notice.
    let request = EditDraft {
        workspace_id: phone.workspace_id.clone(),
        id: screen.id.clone(),
        number: 9,
        title: "Milk!".into(),
        version: 1,
        ..EditDraft::default()
    };
    screen.close().await;
    let shown: NoteDraft = phone.call("note_drafts/Edit", request).await.unwrap();
    assert!(shown.conflict, "typed on the old text");
}

#[tokio::test(flavor = "multi_thread")]
async fn text_for_a_note_that_was_deleted_elsewhere_is_kept() {
    let (app, ayu) = person().await;
    let (phone, laptop) = (Device::of(&app, &ayu).await, Device::of(&app, &ayu).await);
    let screen = conflict(&phone, &laptop).await;
    let other = phone.create("Eggs").await;
    phone.settled().await;
    let mut second = Screen::open(&phone, &other.id);
    second.sees("the note", |draft| draft.version == 1).await;
    second.types(&"Eggs ".repeat(50), "a dozen").await;
    laptop.shows(&["Soy milk", "Eggs"]).await;
    for title in ["Soy milk", "Eggs"] {
        laptop.delete(&laptop.note(title).await).await.unwrap();
    }
    screen
        .sees("it is gone, and the text is still there", |draft| {
            draft.gone && draft.unsaved && draft.title == "Oat milk"
        })
        .await;
    second.sees("this one too", |draft| draft.gone).await;
    let copy: NoteDraft = screen.asks("SaveCopy").await;
    assert_eq!((copy.title.as_str(), copy.exists), ("Oat milk", true));
    assert_ne!(copy.id, screen.id);
    assert_eq!(phone.titles().await, ["Oat milk"]);
    // Closed without saving a copy: it can still be found among the problems.
    second.close().await;
    let problems = phone.problems().await;
    assert_eq!((problems.len(), problems[0].key.as_str()), (1, "deleted"));
    let kept = Note::decode(problems[0].record.as_slice()).unwrap();
    assert_eq!(kept.body.as_deref(), Some("a dozen"));
}

#[tokio::test(flavor = "multi_thread")]
async fn undoing_a_deletion_brings_back_the_last_words() {
    let (app, ayu) = person().await;
    let phone = Device::of(&app, &ayu).await;
    let note = phone.create("Milk").await;
    phone.settled().await;
    phone.offline().await;
    let mut screen = Screen::open(&phone, &note.id);
    screen.sees("the note", |draft| draft.version == 1).await;
    screen.types("Milk", "typed just now").await;
    phone.delete(&note).await.unwrap();
    screen.sees("it is gone", |draft| draft.gone).await;
    screen.close().await;
    assert!(phone.titles().await.is_empty(), "closing doesn't bring it back");
    phone
        .call::<Note>("notes/Restore", RestoreNote { id: note.id })
        .await
        .unwrap();
    assert_eq!(phone.note("Milk").await.body.as_deref(), Some("typed just now"));
    phone.online().await;
    phone.settled().await;
    assert!(phone.problems().await.is_empty());
}
