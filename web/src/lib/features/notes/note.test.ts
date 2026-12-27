import { create } from '@bufbuild/protobuf';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { Refused } from '#lib/api/client.ts';
import { NoteSchema, type Note } from '$proto/notes_pb.ts';
import { NoteDraft } from './note.svelte.ts';

/** One note on a pretend server, with the same rules. */
function server(start?: { title: string }) {
	let note: Note | null = start ? create(NoteSchema, { id: 'n1', version: 1n, workspaceId: 'w', ...start }) : null;
	let version = note?.version ?? 0n;
	let down = false;
	const calls: string[] = [];
	const say = async <T>(name: string, answer: () => T): Promise<T> => {
		calls.push(name);
		await Promise.resolve();
		if (down) throw new Refused('offline');
		return answer();
	};
	return {
		calls,
		get note() {
			return note;
		},
		set down(value: boolean) {
			down = value;
		},
		elsewhere(change: Partial<Note> | null) {
			note = change && create(NoteSchema, { ...note!, ...change, version: ++version });
		},
		api: {
			get: () => say('get', () => note),
			create: (value: { id: string; title: string; body?: string; pinned: boolean; workspaceId: string }) =>
				say('create', () => (note = create(NoteSchema, { ...value, title: value.title.trim(), version: ++version }))),
			update: (value: { baseVersion: bigint; title?: string; body?: string; pinned?: boolean }) =>
				say('update', () => {
					if (!note) throw new Refused('deleted');
					if (value.baseVersion !== note.version) throw new Refused('version_conflict');
					const { title, body, pinned } = value;
					return (note = create(NoteSchema, {
						...note, title: title?.trim() ?? note.title, body: body ?? note.body, pinned: pinned ?? note.pinned, version: ++version,
					}));
				}),
		},
	};
}
const open = (from: ReturnType<typeof server>) => new NoteDraft('n1', 'w', from.note, from.api);
const settle = () => vi.advanceTimersByTimeAsync(600);

beforeEach(() => void vi.useFakeTimers());
afterEach(() => void vi.useRealTimers());

test('a new note is made once it has a title', async () => {
	const on = server();
	const draft = open(on);
	draft.body = 'Oat milk';
	await settle();
	expect(on.calls).toEqual([]);
	draft.title = 'Shopping';
	await settle();
	expect([on.calls, on.note?.title, on.note?.body, draft.unsaved]).toEqual([['create'], 'Shopping', 'Oat milk', false]);
});

test('typing is saved once, after a pause, and keeps the spaces on screen', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	for (const text of ['Sh', 'Shop', 'Shopping ']) draft.title = text;
	await settle();
	expect([on.calls, on.note?.title, draft.title, draft.unsaved]).toEqual([['update'], 'Shopping', 'Shopping ', false]);
});

test('a change from elsewhere shows when nothing is being written', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	on.elsewhere({ title: 'B' });
	await draft.refresh();
	expect(draft.title).toBe('B');
});

test('a change from elsewhere never replaces words that are not saved', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	draft.title = 'Mine';
	on.elsewhere({ title: 'Theirs' });
	await settle();
	expect([draft.title, draft.theirs?.title, on.note?.title]).toEqual(['Mine', 'Theirs', 'Theirs']);
	draft.keepMine();
	await settle();
	expect([on.note?.title, draft.theirs]).toEqual(['Mine', null]);
});

test('a choice stands, although an older check was still on its way', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	draft.title = 'Mine';
	on.elsewhere({ title: 'Theirs' });
	await settle();
	const check = draft.refresh();
	await Promise.resolve();
	draft.keepMine();
	await check;
	expect(draft.theirs).toBe(null);
	await settle();
	expect(on.note?.title).toBe('Mine');
});

test('taking theirs drops the own words', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	draft.title = 'Mine';
	on.elsewhere({ title: 'Theirs' });
	await settle();
	draft.useTheirs();
	expect([draft.title, draft.unsaved]).toEqual(['Theirs', false]);
});

test('hearing about the own change is no conflict', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	draft.title = 'Mine';
	const saving = vi.advanceTimersByTimeAsync(500);
	await Promise.all([saving, draft.refresh(), draft.refresh()]);
	draft.title = 'Mine, longer';
	await draft.refresh();
	expect(draft.theirs).toBe(null);
	await settle();
	expect([on.note?.title, draft.theirs]).toEqual(['Mine, longer', null]);
});

test('a note deleted elsewhere keeps unsaved words, and shows as gone without any', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	on.elsewhere(null);
	await draft.refresh();
	expect([draft.gone, draft.unsaved]).toEqual([true, false]);

	const other = server({ title: 'A' });
	const writing = open(other);
	writing.title = 'Mine';
	other.elsewhere(null);
	await settle();
	expect([writing.gone, writing.title]).toEqual([true, 'Mine']);
});

test('without a connection the words stay, and are saved when it returns', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	on.down = true;
	draft.title = 'Mine';
	await settle();
	expect([draft.unsaved, draft.refused?.key]).toEqual([true, 'offline']);
	on.down = false;
	await draft.refresh();
	expect([on.note?.title, draft.unsaved, draft.refused]).toEqual(['Mine', false, null]);
});

test('it tries again by itself after a failed save', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	on.down = true;
	draft.title = 'Mine';
	await settle();
	on.down = false;
	await vi.advanceTimersByTimeAsync(5_500);
	expect([on.note?.title, draft.refused]).toEqual(['Mine', null]);
});

test('closing saves the last words, but not of a note that was deleted here', async () => {
	const on = server({ title: 'A' });
	const draft = open(on);
	draft.title = 'Last words';
	await draft.close();
	expect(on.note?.title).toBe('Last words');

	const other = server({ title: 'A' });
	const deleted = open(other);
	deleted.title = 'Never mind';
	deleted.deleting();
	await deleted.close();
	expect(other.calls).toEqual([]);
});
