<script lang="ts">
	import { useI18n } from '#lib/i18n/index.ts';
	import Empty from '#lib/ui/blocks/Empty.svelte';

	const i18n = useI18n();
</script>

<div><Empty icon="notes" title={i18n.words.notes.chooseNote} /></div>

<style>
	div {
		display: grid;
		align-items: center;
		height: 100%;
	}
</style>
