<script lang="ts">
	import { untrack } from 'svelte';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { refresh } from '#lib/api/refresh.ts';
	import { useLive } from '#lib/api/context.ts';
	import { api } from '#lib/api/services.ts';
	import { Task } from '#lib/api/task.svelte.ts';
	import { APP_NAME } from '#lib/app.ts';
	import { setDeleteNote } from '#lib/features/notes/context.ts';
	import NoteList from '#lib/features/notes/NoteList.svelte';
	import { useI18n } from '#lib/i18n/index.ts';
	import { newId } from '#lib/id.ts';
	import TwoPanes from '#lib/ui/shells/TwoPanes.svelte';
	import Toast from '#lib/ui/shells/Toast.svelte';
	import type { Note } from '$proto/notes_pb.ts';

	let { data, children } = $props();
	const i18n = useI18n();
	const live = useLive();

	let search = $state(untrack(() => data.search));
	let timer: ReturnType<typeof setTimeout>;
	const query = $derived(search.trim() ? `?q=${encodeURIComponent(search.trim())}` : '');
	const find = () => {
		clearTimeout(timer);
		timer = setTimeout(() => void goto(`${page.url.pathname}${query}`, { reset: false, replace: true }), 200);
	};

	// The note itself has closed by then, so the list deletes it and offers to undo that.
	const task = new Task();
	let deleted = $state.raw<Note | null>(null);
	setDeleteNote((note) =>
		task.run('main', async () => {
			void goto(`/notes${query}`);
			await api.notes.delete({ id: note.id });
			deleted = note;
			await refresh('live:changes');
		}),
	);
	const undo = (note: Note) =>
		task.run('main', async () => {
			await api.notes.restore({ id: note.id });
			await refresh('live:changes');
		});

	// Not right away: going online takes a moment when the page opens.
	let offline = $state(false);
	$effect(() => {
		if (live.online) {
			offline = false;
			return;
		}
		const wait = setTimeout(() => (offline = true), 5_000);
		return () => clearTimeout(wait);
	});
</script>

<svelte:head><title>{i18n.words.notes.notes} – {APP_NAME}</title></svelte:head>

<TwoPanes open={page.params.id !== undefined}>
	{#snippet list()}
		<NoteList
			list={data.list}
			searched={data.search}
			bind:search
			onsearch={find}
			openId={page.params.id}
			{query}
			{offline}
			onnew={() => goto(`/notes/${newId()}?new`)}
			onretry={() => refresh('live:changes')}
		/>
	{/snippet}
	{@render children()}
</TwoPanes>

{#if task.refused}
	{#key task.refused}<Toast text={i18n.reason(task.refused.key)} ongone={() => task.forget()} />{/key}
{:else if deleted}
	{const note = $derived(deleted)}
	{#key note}
		<Toast text={i18n.words.notes.deleted} action={i18n.words.notes.undo} onaction={() => undo(note)} ongone={() => (deleted = null)} />
	{/key}
{/if}
