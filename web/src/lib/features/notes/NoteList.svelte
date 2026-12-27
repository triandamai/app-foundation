<script lang="ts">
	import { useI18n } from '#lib/i18n/index.ts';
	import Empty from '#lib/ui/blocks/Empty.svelte';
	import Notice from '#lib/ui/blocks/Notice.svelte';
	import Row from '#lib/ui/blocks/Row.svelte';
	import Button from '#lib/ui/primitives/Button.svelte';
	import Icon from '#lib/ui/primitives/Icon.svelte';
	import IconButton from '#lib/ui/primitives/IconButton.svelte';
	import Search from '#lib/ui/primitives/Search.svelte';
	import Screen from '#lib/ui/shells/Screen.svelte';
	import type { Note } from '$proto/notes_pb.ts';
	import { firstLine } from './notes.ts';

	type Props = {
		list: { value?: { items: Note[]; more: boolean }; refused?: string };
		/** What the list was made for, which is a moment behind what is typed. */
		searched: string;
		search: string;
		onsearch: () => void;
		openId?: string;
		/** Kept in the address of a note, so the list stays as it is. */
		query: string;
		offline: boolean;
		onnew: () => void;
		onretry: () => void;
	};
	let { list, searched, search = $bindable(), onsearch, openId, query, offline, onnew, onretry }: Props = $props();
	const i18n = useI18n();
	const words = $derived(i18n.words.notes);
</script>

<Screen title={words.notes}>
	{#snippet actions()}<IconButton icon="plus" label={words.newNote} onclick={onnew} />{/snippet}
	<div class="top">
		<Search label={words.search} bind:value={search} oninput={onsearch} />
		{#if offline}<Notice text={words.offline} tone="neutral" icon="offline" />{/if}
		{#if list.value?.more}<Notice text={words.tooMany} tone="neutral" icon="search" />{/if}
	</div>
	{#if list.refused}
		<Empty icon="alert" title={i18n.reason(list.refused)}>
			{#snippet action()}<Button text={i18n.words.ui.tryAgain} variant="secondary" onclick={onretry} />{/snippet}
		</Empty>
	{:else if list.value?.items.length}
		<ul>
			{#each list.value.items as note (note.id)}
				<li>
					<Row title={note.title} detail={firstLine(note)} chosen={note.id === openId} href="/notes/{note.id}{query}">
						{#snippet end()}{#if note.pinned}<Icon name="pin" />{/if}{/snippet}
					</Row>
				</li>
			{/each}
		</ul>
	{:else if searched}
		<Empty icon="search" title={words.nothingFound} text={words.nothingFoundText} />
	{:else}
		<Empty icon="notes" title={words.noNotes} text={words.noNotesText}>
			{#snippet action()}<Button text={words.newNote} icon="plus" onclick={onnew} />{/snippet}
		</Empty>
	{/if}
</Screen>

<style>
	.top {
		display: grid;
		gap: 12px;
		padding: 12px 16px;
		border-bottom: 1px solid var(--ui-border);
	}

	li {
		border-bottom: 1px solid var(--ui-border);
		content-visibility: auto;
		contain-intrinsic-height: auto 57px;
	}
</style>
