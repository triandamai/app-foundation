//! The text of a note while someone writes it. The screen hands over every change and shows what
//! comes back. Saving, conflicts and what happens after a crash are decided here.

use std::collections::HashMap;
use std::sync::{Mutex, PoisonError};
use std::time::Duration;

use async_trait::async_trait;
use foundation_engine::{Context, Result, SdkError, Service, Stored, new_id};
use foundation_proto::note_drafts::*;
use foundation_proto::notes::{CreateNote, Note, UpdateNote};
use prost::Message;
use tokio::sync::Notify;
use tokio::time::{Instant, sleep_until};

use crate::Notes;

const NAME: &str = "note_drafts";
/// After the last change.
const SAVE_AFTER: Duration = Duration::from_millis(500);
const LONGEST_TITLE: usize = 200;

#[derive(Clone, PartialEq, Message)]
struct Text {
    #[prost(string, tag = "1")]
    title: String,
    #[prost(string, tag = "2")]
    body: String,
    #[prost(bool, tag = "3")]
    pinned: bool,
}

/// What is stored for an open note. New fields need new numbers.
#[derive(Clone, PartialEq, Message)]
struct Draft {
    #[prost(string, tag = "1")]
    workspace_id: String,
    #[prost(int64, tag = "2")]
    number: i64,
    #[prost(message, required, tag = "3")]
    mine: Text,
    /// The note as it was when this text was last the same as it. Nothing for a new note.
    #[prost(message, optional, tag = "4")]
    base: Option<Text>,
    #[prost(int64, tag = "5")]
    base_version: i64,
    #[prost(string, tag = "6")]
    problem: String,
}

#[derive(Clone, Copy, PartialEq)]
enum State {
    Saved,
    Unsaved,
    Conflict,
    Gone,
}

impl Text {
    fn of(note: &Note) -> Self {
        Self {
            title: note.title.clone(),
            body: note.body.clone().unwrap_or_default(),
            pinned: note.pinned,
        }
    }

    /// Spaces around a title aren't saved, and it would be odd to take them away while someone types.
    fn same(&self, other: &Self) -> bool {
        self.title.trim() == other.title.trim() && self.body == other.body && self.pinned == other.pinned
    }

    fn is_blank(&self) -> bool {
        self.title.trim().is_empty() && self.body.trim().is_empty()
    }

    fn body(&self) -> Option<String> {
        Some(self.body.clone()).filter(|body| !body.is_empty())
    }

    /// The first line that says something.
    fn title_from_body(&self) -> Option<String> {
        let line = self.body.lines().map(str::trim).find(|line| !line.is_empty())?;
        Some(line.chars().take(LONGEST_TITLE).collect())
    }
}

impl Draft {
    fn new(workspace_id: &str, note: Option<&Note>) -> Self {
        Self {
            workspace_id: workspace_id.into(),
            number: 0,
            mine: note.map(Text::of).unwrap_or_default(),
            base: note.map(Text::of),
            base_version: note.map_or(0, |note| note.version),
            problem: String::new(),
        }
    }

    fn build_on(&mut self, note: &Note) {
        self.base = Some(Text::of(note));
        self.base_version = note.version;
    }

    /// Compares the text with the note as it is now, and takes over what isn't a choice.
    fn settle(&mut self, note: Option<&Note>) -> State {
        let Some(note) = note else {
            return match self.base {
                Some(_) => State::Gone,
                None if self.mine.is_blank() => State::Saved,
                None => State::Unsaved,
            };
        };
        let theirs = Text::of(note);
        match &self.base {
            Some(base) if base.same(&theirs) => {}
            Some(base) if self.mine.same(base) => self.mine = theirs,
            Some(_) if !self.mine.same(&theirs) => return State::Conflict,
            // Without a base, it was made from this very text.
            _ => {}
        }
        self.build_on(note);
        if self.mine.same(&Text::of(note)) {
            State::Saved
        } else {
            State::Unsaved
        }
    }

    fn shown(&self, id: &str, exists: bool, state: State) -> NoteDraft {
        NoteDraft {
            id: id.into(),
            number: self.number,
            title: self.mine.title.clone(),
            body: self.mine.body.clone(),
            pinned: self.mine.pinned,
            exists,
            unsaved: match (state, &self.base) {
                (State::Gone, Some(base)) => !self.mine.same(base),
                _ => state != State::Saved,
            },
            conflict: state == State::Conflict,
            gone: state == State::Gone,
            problem: self.problem.clone(),
            version: self.base_version,
        }
    }
}

/// Everything about one draft. Use it inside `ctx.in_turn`.
struct Desk<'a> {
    ctx: &'a Context,
    id: &'a str,
}

impl Desk<'_> {
    fn note(&self) -> Result<Option<Note>> {
        self.ctx.records::<Notes>().find(self.id)
    }

    fn read(&self) -> Result<Option<Draft>> {
        let data = self.ctx.unsaved(NAME).read(self.id)?;
        Ok(data.map(|data| Draft::decode(data.as_slice())).transpose()?)
    }

    fn write(&self, draft: &Draft) -> Result<()> {
        self.ctx
            .unsaved(NAME)
            .write(self.id, &draft.workspace_id, &draft.encode_to_vec())
    }

    fn remove(&self) -> Result<()> {
        self.ctx.unsaved(NAME).remove(self.id)
    }

    fn show(&self, workspace_id: &str) -> Result<NoteDraft> {
        let note = self.note()?;
        if let Some(mut draft) = self.read()? {
            let state = draft.settle(note.as_ref());
            return Ok(draft.shown(self.id, note.is_some(), state));
        }
        let gone = note.is_none() && self.ctx.records::<Notes>().was_deleted(self.id)?;
        let state = if gone { State::Gone } else { State::Saved };
        Ok(Draft::new(workspace_id, note.as_ref()).shown(self.id, note.is_some(), state))
    }

    fn edit(&self, request: &EditDraft) -> Result<()> {
        let note = self.note()?;
        let mut draft = match self.read()? {
            Some(draft) if draft.number >= request.number => return Ok(()),
            Some(draft) => draft,
            None => {
                let mut draft = Draft::new(&request.workspace_id, note.as_ref());
                // The screen hadn't heard of the newest text, so nobody chose to replace it.
                let records = self.ctx.records::<Notes>();
                if records.changed_since(self.id, request.version)? {
                    draft.base = Some(Text::default());
                    draft.base_version = request.version;
                }
                draft
            }
        };
        if let Some(note) = note.filter(|note| draft.base.is_some() && note.version == request.version) {
            draft.build_on(&note);
        }
        draft.number = request.number;
        draft.problem.clear();
        draft.mine = Text {
            title: request.title.clone(),
            body: request.body.clone(),
            pinned: request.pinned,
        };
        self.write(&draft)
    }

    /// Puts the text into the note, if that needs no choice. `false` if it should be tried again.
    fn save(&self, closing: bool) -> Result<bool> {
        let Some(mut draft) = self.read()? else {
            return Ok(true);
        };
        let note = self.note()?;
        let state = draft.settle(note.as_ref());
        let mut done = true;
        match state {
            // It stays, and is there again when the note is opened.
            State::Conflict => return Ok(true),
            State::Gone => {
                let base = draft.base.clone().unwrap_or_default();
                if closing && !draft.mine.same(&base) && !draft.mine.is_blank() {
                    self.ctx
                        .records::<Notes>()
                        .keep_as_problem(&self.lost(&draft), "deleted")?;
                }
            }
            State::Saved => {}
            State::Unsaved => {
                if draft.mine.title.trim().is_empty() {
                    if !closing {
                        return Ok(true);
                    }
                    let old = draft.base.as_ref().map(|base| base.title.clone());
                    let Some(title) = draft.mine.title_from_body().or(old) else {
                        self.remove()?;
                        return Ok(true);
                    };
                    draft.mine.title = title;
                }
                match self.put(&draft) {
                    Ok(note) => draft.build_on(&note),
                    Err(error) if error.key == "version_conflict" => done = false,
                    Err(error) => {
                        draft.problem = error.key;
                        self.write(&draft)?;
                        return Ok(true);
                    }
                }
            }
        }
        if closing && done {
            self.remove()?;
        } else {
            self.write(&draft)?;
        }
        Ok(done)
    }

    fn put(&self, draft: &Draft) -> Result<Note> {
        let ctx = self.ctx.another_command();
        let mine = &draft.mine;
        let Some(base) = &draft.base else {
            let request = CreateNote {
                id: self.id.into(),
                title: mine.title.clone(),
                body: mine.body(),
                pinned: mine.pinned,
                workspace_id: draft.workspace_id.clone(),
            };
            return Notes::make(&ctx, request);
        };
        let request = UpdateNote {
            id: self.id.into(),
            base_version: draft.base_version,
            title: (mine.title.trim() != base.title.trim()).then(|| mine.title.clone()),
            body: (mine.body != base.body).then(|| mine.body.clone()),
            pinned: (mine.pinned != base.pinned).then_some(mine.pinned),
        };
        Notes::change(&ctx, request)
    }

    fn lost(&self, draft: &Draft) -> Note {
        let title = Some(draft.mine.title.trim().to_owned()).filter(|title| !title.is_empty());
        Note {
            id: self.id.into(),
            workspace_id: draft.workspace_id.clone(),
            title: title.or_else(|| draft.mine.title_from_body()).unwrap_or_default(),
            body: draft.mine.body(),
            pinned: draft.mine.pinned,
            ..Note::default()
        }
    }
}

/// Before the note is deleted: undoing that brings back the very last words.
pub(crate) fn finish(ctx: &Context, id: &str) -> Result<()> {
    ctx.in_turn(|| {
        let desk = Desk { ctx, id };
        desk.save(true)?;
        desk.remove()
    })?;
    ctx.changed(NAME);
    Ok(())
}

#[derive(Default)]
pub struct NoteDrafts {
    /// When each changed draft is saved.
    due: Mutex<HashMap<String, Instant>>,
    changed: Notify,
}

impl NoteDrafts {
    fn save_soon(&self, id: &str) {
        let mut due = self.due.lock().unwrap_or_else(PoisonError::into_inner);
        due.insert(id.into(), Instant::now() + SAVE_AFTER);
        self.changed.notify_one();
    }

    fn next(&self) -> Option<Instant> {
        let due = self.due.lock().unwrap_or_else(PoisonError::into_inner);
        due.values().min().copied()
    }

    fn take_due(&self, all: bool) -> Vec<String> {
        let mut due = self.due.lock().unwrap_or_else(PoisonError::into_inner);
        let now = Instant::now();
        let ids = due.extract_if(|_, at| all || *at <= now).map(|(id, _)| id);
        ids.collect()
    }

    fn save(&self, ctx: &Context, id: &str, closing: bool) {
        match ctx.in_turn(|| Desk { ctx, id }.save(closing)) {
            Ok(true) => {}
            Ok(false) => self.save_soon(id),
            Err(error) => tracing::error!(%error, "a draft couldn't be saved"),
        }
        ctx.changed(NAME);
    }

    /// Runs `work` on the draft, and gives what the screen should show then.
    fn at_desk(
        ctx: &Context,
        workspace_id: &str,
        id: &str,
        work: impl FnOnce(&Desk) -> Result<()>,
    ) -> Result<NoteDraft> {
        let shown = ctx.in_turn(|| {
            let desk = Desk { ctx, id };
            work(&desk)?;
            desk.show(workspace_id)
        });
        ctx.changed(NAME);
        shown
    }
}

impl NoteDraftsHandler for NoteDrafts {
    type Context = Context;
    type Error = SdkError;

    async fn get(&self, ctx: &Context, request: GetDraft) -> Result<NoteDraft> {
        // Reading changes nothing, so nobody has to be told.
        ctx.in_turn(|| Desk { ctx, id: &request.id }.show(&request.workspace_id))
    }

    async fn edit(&self, ctx: &Context, request: EditDraft) -> Result<NoteDraft> {
        let shown = Self::at_desk(ctx, &request.workspace_id, &request.id, |desk| desk.edit(&request));
        self.save_soon(&request.id);
        shown
    }

    async fn use_theirs(&self, ctx: &Context, request: DraftRequest) -> Result<NoteDraft> {
        Self::at_desk(ctx, &request.workspace_id, &request.id, |desk| {
            if let (Some(mut draft), Some(note)) = (desk.read()?, desk.note()?) {
                draft.mine = Text::of(&note);
                draft.build_on(&note);
                desk.write(&draft)?;
            }
            Ok(())
        })
    }

    async fn keep_mine(&self, ctx: &Context, request: DraftRequest) -> Result<NoteDraft> {
        Self::at_desk(ctx, &request.workspace_id, &request.id, |desk| {
            if let (Some(mut draft), Some(note)) = (desk.read()?, desk.note()?) {
                // Now built on their version, so it replaces it.
                draft.build_on(&note);
                desk.write(&draft)?;
                desk.save(false)?;
            }
            Ok(())
        })
    }

    async fn save_copy(&self, ctx: &Context, request: DraftRequest) -> Result<NoteDraft> {
        let copy = ctx.in_turn(|| {
            let desk = Desk { ctx, id: &request.id };
            let draft = desk.read()?.ok_or_else(|| SdkError::new("not_found"))?;
            let text = desk.lost(&draft);
            let note = CreateNote {
                id: new_id(),
                title: text.title,
                body: text.body,
                pinned: text.pinned,
                workspace_id: text.workspace_id,
            };
            let note = Notes::make(&ctx.another_command(), note)?;
            desk.remove()?;
            Desk { ctx, id: &note.id }.show(&request.workspace_id)
        });
        ctx.changed(NAME);
        copy
    }

    async fn close(&self, ctx: &Context, request: DraftRequest) -> Result<Done> {
        self.save(ctx, &request.id, true);
        Ok(Done {})
    }
}

#[async_trait]
impl Service for NoteDrafts {
    fn name(&self) -> &'static str {
        NAME
    }

    fn depends_on(&self) -> &'static [&'static str] {
        &[Notes::FEATURE]
    }

    async fn call(&self, ctx: &Context, method: &str, payload: &[u8]) -> Result<Option<Vec<u8>>> {
        self.dispatch(ctx, method, payload).await
    }

    async fn run(&self, ctx: Context) {
        // Left behind when the app was closed suddenly.
        for id in ctx.unsaved(NAME).ids().unwrap_or_default() {
            self.save(&ctx, &id, true);
        }
        loop {
            let everything = match self.next() {
                None => {
                    self.changed.notified().await;
                    continue;
                }
                Some(at) => tokio::select! {
                    () = self.changed.notified() => continue,
                    () = sleep_until(at) => false,
                    () = ctx.in_background() => true,
                },
            };
            for id in self.take_due(everything) {
                self.save(&ctx, &id, false);
            }
        }
    }
}
