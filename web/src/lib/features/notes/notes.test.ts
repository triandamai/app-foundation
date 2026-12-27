import { create } from '@bufbuild/protobuf';
import { expect, test } from 'vitest';
import { NoteSchema } from '$proto/notes_pb.ts';
import { allNotes, firstLine } from './notes.ts';

const note = (id: number, more = {}) => create(NoteSchema, { id: `${id}`, updatedAtMs: BigInt(id), ...more });

test('pages are put together, pinned notes first and then the newest change', async () => {
	const pages = [
		{ items: [note(5), note(4)], more: true },
		{ items: [note(3), note(2, { pinned: true })], more: false },
	];
	const asked: (string | undefined)[] = [];
	const { items, more } = await allNotes(async (after) => {
		asked.push(after);
		return pages.shift()!;
	});
	expect([items.map(({ id }) => id), more, asked]).toEqual([['2', '5', '4', '3'], false, [undefined, '4']]);
});

test('it stops at a thousand and says there are more', async () => {
	let next = 100_000;
	const { items, more } = await allNotes(async () => ({ items: Array.from({ length: 200 }, () => note(next--)), more: true }));
	expect([items.length, more]).toEqual([1000, true]);
});

test('the first line with something on it describes a note', () => {
	expect(firstLine({ body: '\n  \n Oat milk \nRice' })).toBe('Oat milk');
	expect(firstLine({})).toBeUndefined();
});
