import { Refused } from '#lib/api/client.ts';
import type { Note } from '$proto/notes_pb.ts';

/** What a draft needs from the server. */
export interface NoteServer {
	/** Null when it was deleted. */
	get(id: string, workspaceId: string): Promise<Note | null>;
	create(note: { id: string; title: string; body?: string; pinned: boolean; workspaceId: string }): Promise<Note>;
	update(change: { id: string; baseVersion: bigint; title?: string; body?: string; pinned?: boolean }): Promise<Note>;
}

const SAVE_AFTER_MS = 500;
const TRY_AGAIN_MS = 5_000;
const sameText = (a: Note, b: Note) => a.title === b.title.trim() && (a.body ?? '') === (b.body ?? '') && a.pinned === b.pinned;

/** A note being read or written. It saves by itself, a moment after the last change. */
export class NoteDraft {
	#title = $state('');
	#body = $state('');
	#pinned = $state(false);
	/** As last read or saved. Null for a note that isn't saved yet. */
	saved = $state.raw<Note | null>(null);
	/** Someone else's version, while this one has words that aren't saved. */
	theirs = $state.raw<Note | null>(null);
	/** Deleted elsewhere. */
	gone = $state(false);
	refused = $state.raw<Refused | null>(null);

	unsaved = $derived.by(() =>
		this.saved
			? this.#title !== this.saved.title || this.#body !== (this.saved.body ?? '') || this.#pinned !== this.saved.pinned
			: this.#title.trim() !== '',
	);

	#timer: ReturnType<typeof setTimeout> | undefined;
	#deleted = false;
	/** Reading and saving take turns, so an old answer never undoes a new one. */
	#turn: Promise<void> = Promise.resolve();

	constructor(
		readonly id: string,
		readonly workspaceId: string,
		note: Note | null,
		private server: NoteServer,
		private onSaved: () => void = () => {},
	) {
		if (note) this.#show(note);
	}

	get title() {
		return this.#title;
	}
	set title(text: string) {
		this.#title = text;
		this.#edited();
	}
	get body() {
		return this.#body;
	}
	set body(text: string) {
		this.#body = text;
		this.#edited();
	}
	get pinned() {
		return this.#pinned;
	}
	set pinned(value: boolean) {
		this.#pinned = value;
		this.#edited();
	}

	useTheirs() {
		if (this.theirs) this.#show(this.theirs);
	}

	keepMine() {
		if (!this.theirs) return;
		// Now based on their version, so it replaces it.
		this.saved = this.theirs;
		this.theirs = null;
		this.#saveSoon();
	}

	/** Something may have changed elsewhere, or the connection is back. */
	refresh(): Promise<void> {
		return this.#inTurn(async () => {
			await this.#read();
			if (this.refused?.key === 'offline' && this.unsaved) await this.#save();
		});
	}

	/** Nothing is saved after this. */
	deleting() {
		this.#deleted = true;
		clearTimeout(this.#timer);
	}

	/** Saves the last words. */
	close(): Promise<void> {
		clearTimeout(this.#timer);
		return this.#inTurn(() => this.#save());
	}

	#edited() {
		if (this.refused?.key !== 'offline') this.refused = null;
		this.#saveSoon();
	}

	#saveSoon(wait = SAVE_AFTER_MS) {
		clearTimeout(this.#timer);
		this.#timer = setTimeout(() => void this.close(), wait);
	}

	#inTurn(work: () => Promise<void>): Promise<void> {
		return (this.#turn = this.#turn.then(work));
	}

	async #save(): Promise<void> {
		if (!this.unsaved || this.theirs || this.gone || this.#deleted) return;
		const { id, saved, workspaceId } = this;
		const [title, body, pinned] = [this.#title, this.#body, this.#pinned];
		try {
			const note = saved
				? await this.server.update({
						id,
						baseVersion: saved.version,
						title: title === saved.title ? undefined : title,
						body: body === (saved.body ?? '') ? undefined : body,
						pinned: pinned === saved.pinned ? undefined : pinned,
					})
				: await this.server.create({ id, title, body: body || undefined, pinned, workspaceId });
			// The server trims the title. Taking that over would jump while someone types.
			this.saved = { ...note, title, body };
			this.refused = null;
			this.onSaved();
		} catch (error) {
			const refused = error instanceof Refused ? error : new Refused('other');
			if (refused.key === 'version_conflict') {
				await this.#read();
				// Only the version was new, not the text. Then there is nothing to choose.
				if (!this.theirs) this.#saveSoon();
			} else if (refused.key === 'deleted' || refused.key === 'not_found') this.gone = true;
			else {
				this.refused = refused;
				if (refused.key === 'offline') this.#saveSoon(TRY_AGAIN_MS);
			}
		}
	}

	async #read(): Promise<void> {
		if (!this.saved || this.#deleted) return;
		let note;
		try {
			note = await this.server.get(this.id, this.workspaceId);
		} catch {
			// The words on screen are still the best there is.
			return;
		}
		// As it is now: someone may have chosen between two versions while this was on its way.
		const saved = this.saved;
		if (!note) this.gone = true;
		else if (note.version <= saved.version) this.gone = false;
		else if (sameText(note, saved)) {
			this.saved = { ...saved, version: note.version };
			this.gone = false;
		} else if (!this.unsaved) this.#show(note);
		else this.theirs = note;
	}

	#show(note: Note) {
		this.saved = note;
		this.#title = note.title;
		this.#body = note.body ?? '';
		this.#pinned = note.pinned;
		this.theirs = this.refused = null;
		this.gone = false;
	}
}
