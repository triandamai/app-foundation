<script lang="ts">
	import { onMount, untrack } from 'svelte';
	import { beforeNavigate, goto } from '$app/navigation';
	import { refresh } from '#lib/api/refresh.ts';
	import { reads } from '#lib/api/client.ts';
	import { useLive } from '#lib/api/context.ts';
	import { api } from '#lib/api/services.ts';
	import { Task } from '#lib/api/task.svelte.ts';
	import AddFiles from '#lib/features/files/AddFiles.svelte';
	import FileList from '#lib/features/files/FileList.svelte';
	import { RecordFiles, type LoadedFiles } from '#lib/features/files/recordFiles.svelte.ts';
	import { useUploads } from '#lib/features/files/uploads.svelte.ts';
	import { useI18n } from '#lib/i18n/index.ts';
	import { newId } from '#lib/id.ts';
	import Empty from '#lib/ui/blocks/Empty.svelte';
	import Notice from '#lib/ui/blocks/Notice.svelte';
	import Button from '#lib/ui/primitives/Button.svelte';
	import IconButton from '#lib/ui/primitives/IconButton.svelte';
	import Writing from '#lib/ui/primitives/Writing.svelte';
	import Page from '#lib/ui/shells/Page.svelte';
	import Screen from '#lib/ui/shells/Screen.svelte';
	import { Notes, type Note } from '$proto/notes_pb.ts';
	import { useDeleteNote } from './context.ts';
	import { NoteDraft } from './note.svelte.ts';

	type Props = { id: string; workspaceId: string; note: Note | null; files: LoadedFiles | null };
	let { id, workspaceId, note, files: loaded }: Props = $props();
	const i18n = useI18n();
	const words = $derived(i18n.words.notes);
	const live = useLive();
	const deleteNote = useDeleteNote();
	const copying = new Task();

	const changed = () => void refresh('live:changes');
	const draft = untrack(
		() =>
			new NoteDraft(
				id,
				workspaceId,
				note,
				{
					get: async (id, workspaceId) => (await reads(Notes, fetch).get({ workspaceId, ids: [id] })).items[0] ?? null,
					create: api.notes.create,
					update: api.notes.update,
				},
				changed,
			),
	);

	const uploads = useUploads();
	const files = untrack(() => new RecordFiles({ workspaceId, feature: 'notes', id }, loaded, uploads));

	onMount(() =>
		live.listen(() => {
			void draft.refresh();
			if (loaded) void files.refresh();
		}),
	);
	const saveNow = () => void draft.close();
	// Another place in the app. The page stays, so there is time to save.
	beforeNavigate(saveNow);

	const remove = () => {
		if (!draft.saved) return;
		draft.deleting();
		deleteNote(draft.saved);
	};
	/** For words that were being written when the note was deleted elsewhere. */
	const saveCopy = () =>
		copying.run('main', async () => {
			const copy = { id: newId(), title: draft.title, body: draft.body || undefined, pinned: draft.pinned, workspaceId };
			await api.notes.create(copy);
			draft.deleting();
			await goto(`/notes/${copy.id}`);
			changed();
		});
	const refused = $derived(draft.refused ?? copying.refused);
</script>

<svelte:window
	onbeforeunload={(event) => {
		if (!draft.unsaved || draft.gone) return;
		saveNow();
		event.preventDefault();
	}}
/>

<Screen title={draft.title.trim() || words.newNote} titled="spoken" back="/notes" backOn="narrow">
	{#snippet actions()}
		{#if !draft.gone}
			<IconButton icon="pin" label={words.pin} pressed={draft.pinned} onclick={() => (draft.pinned = !draft.pinned)} />
			{#if draft.saved && files.canAdd}<AddFiles onchoose={(chosen) => files.add(chosen)} />{/if}
			{#if draft.saved}<IconButton icon="trash" label={words.delete} onclick={remove} />{/if}
		{/if}
	{/snippet}
	{#if draft.gone && !draft.unsaved}
		<Empty icon="notes" title={words.gone} text={words.goneText} />
	{:else}
		<Page gap={16}>
			{#if draft.gone}
				<Notice text={words.goneText} tone="warn">
					{#snippet actions()}
						<Button text={words.saveCopy} variant="secondary" busy={copying.busy !== null} onclick={saveCopy} />
					{/snippet}
				</Notice>
			{:else if draft.theirs}
				<Notice text={words.conflict} tone="warn">
					{#snippet actions()}
						<Button text={words.useTheirs} variant="secondary" onclick={() => draft.useTheirs()} />
						<Button text={words.keepMine} variant="secondary" onclick={() => draft.keepMine()} />
					{/snippet}
				</Notice>
			{/if}
			{#if refused}<Notice text={refused.key === 'offline' ? words.offline : i18n.reason(refused.key)} />{/if}
			<div>
				<Writing label={words.title} size="title" value={draft.title} oninput={(text) => (draft.title = text)} />
				{#if !draft.saved && !draft.title.trim() && draft.body.trim()}<p>{words.needsTitle}</p>{/if}
			</div>
			<Writing label={words.write} value={draft.body} oninput={(text) => (draft.body = text)} />
			{#if !draft.gone}<FileList {files} />{/if}
		</Page>
	{/if}
</Screen>

<style>
	div {
		display: grid;
		gap: 8px;
	}

	p {
		color: var(--ui-warn);
		font-size: var(--ui-text-sm);
	}
</style>
