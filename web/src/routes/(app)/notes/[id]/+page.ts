import { reads } from '#lib/api/client.ts';
import { maybe } from '#lib/api/load.ts';
import { Notes } from '$proto/notes_pb.ts';
import type { PageLoad } from './$types';

export const load: PageLoad = async ({ fetch, params, parent, url }) => {
	const { workspace } = await parent();
	const isNew = url.searchParams.has('new');
	const asked = await maybe(reads(Notes, fetch).get({ workspaceId: workspace.id, ids: [params.id] }));
	return { id: params.id, workspaceId: workspace.id, isNew, note: asked.value?.items[0] ?? null, refused: asked.refused };
};
