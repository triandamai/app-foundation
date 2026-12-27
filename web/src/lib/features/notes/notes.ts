import type { Note } from '$proto/notes_pb.ts';

const LARGEST = 1000;

/** Everything there is, up to a sensible number. */
export async function allNotes(page: (afterId?: string) => Promise<{ items: Note[]; more: boolean }>) {
	const items: Note[] = [];
	for (;;) {
		const next = await page(items.at(-1)?.id);
		items.push(...next.items);
		if (!next.more || next.items.length === 0) return { items: sorted(items), more: false };
		if (items.length >= LARGEST) return { items: sorted(items), more: true };
	}
}

const sorted = (notes: Note[]) =>
	notes.sort((a, b) => Number(b.pinned) - Number(a.pinned) || Number(b.updatedAtMs - a.updatedAtMs));

export const firstLine = (note: Pick<Note, 'body'>) =>
	note.body
		?.split('\n')
		.map((line) => line.trim())
		.find((line) => line !== '');
