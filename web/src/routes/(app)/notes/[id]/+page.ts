import { reads } from '#lib/api/client.ts';
import { maybe } from '#lib/api/load.ts';
import { loadFiles } from '#lib/features/files/recordFiles.svelte.ts';
import { Notes } from '$proto/notes_pb.ts';
import type { PageLoad } from './$types';

export const load: PageLoad = async ({ fetch, params, parent, url }) => {
	const { workspace, takesFiles } = await parent();
	const isNew = url.searchParams.has('new');
	const [asked, files] = await Promise.all([
		maybe(reads(Notes, fetch).get({ workspaceId: workspace.id, ids: [params.id] })),
		takesFiles ? maybe(loadFiles(fetch, workspace.id, params.id)) : null,
	]);
	return { id: params.id, workspaceId: workspace.id, isNew, note: asked.value?.items[0] ?? null, refused: asked.refused, files: files?.value ?? null };
};
