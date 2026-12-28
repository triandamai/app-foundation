import { allPages } from '#lib/api/pages.ts';
import type { Note } from '$proto/notes_pb.ts';

const sorted = (notes: Note[]) =>
	notes.sort((a, b) => Number(b.pinned) - Number(a.pinned) || Number(b.updatedAtMs - a.updatedAtMs));

/** Everything there is, up to a sensible number. */
export async function allNotes(page: (afterId?: string) => Promise<{ items: Note[]; more: boolean }>) {
	const { items, more } = await allPages(page);
	return { items: sorted(items), more };
}

export const firstLine = (note: Pick<Note, 'body'>) =>
	note.body
		?.split('\n')
		.map((line) => line.trim())
		.find((line) => line !== '');
