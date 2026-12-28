<script lang="ts">
	import NoteEditor from '#lib/features/notes/NoteEditor.svelte';
	import { useI18n } from '#lib/i18n/index.ts';
	import Empty from '#lib/ui/blocks/Empty.svelte';
	import Button from '#lib/ui/primitives/Button.svelte';
	import Screen from '#lib/ui/shells/Screen.svelte';

	let { data } = $props();
	const i18n = useI18n();
</script>

{#key data.id}
	{#if data.note || (data.isNew && !data.refused)}
		<NoteEditor id={data.id} workspaceId={data.workspaceId} note={data.note} files={data.files} />
	{:else}
		<Screen title={data.refused ? i18n.reason(data.refused) : i18n.words.notes.gone} titled="spoken" back="/notes" backOn="narrow">
			{#if data.refused}
				<Empty icon="alert" title={i18n.reason(data.refused)}>
					{#snippet action()}<Button text={i18n.words.ui.tryAgain} variant="secondary" onclick={() => location.reload()} />{/snippet}
				</Empty>
			{:else}
				<Empty icon="notes" title={i18n.words.notes.gone} text={i18n.words.notes.goneText} />
			{/if}
		</Screen>
	{/if}
{/key}
