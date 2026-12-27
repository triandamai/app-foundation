import { reads } from '#lib/api/client.ts';
import { maybe } from '#lib/api/load.ts';
import { allNotes } from '#lib/features/notes/notes.ts';
import { Notes } from '$proto/notes_pb.ts';
import type { LayoutLoad } from './$types';

export const load: LayoutLoad = async ({ fetch, parent, url, depends }) => {
	depends('live:changes');
	const search = url.searchParams.get('q') ?? '';
	const { workspace } = await parent();
	const notes = reads(Notes, fetch);
	const list = await maybe(allNotes((afterId) => notes.list({ workspaceId: workspace.id, search: search || undefined, afterId })));
	return { search, list };
};
