<script lang="ts">
	import { onDestroy, untrack } from 'svelte';
	import { api } from '#lib/api/services.ts';
	import { Refused } from '#lib/api/client.ts';
	import { useI18n } from '#lib/i18n/index.ts';
	import Notice from '#lib/ui/blocks/Notice.svelte';
	import Button from '#lib/ui/primitives/Button.svelte';
	import Field from '#lib/ui/primitives/Field.svelte';
	import Focused from '#lib/ui/shells/Focused.svelte';
	import { browserName, SignIn, type Step } from './sign-in.svelte.ts';

	type Props = {
		start: Step;
		/** Whether this server can sign people in with Google. */
		google: 'on' | 'off';
		/** Why coming back from Google didn't work. */
		problem?: string;
		ondone: () => unknown;
	};
	let { start, google, problem, ondone }: Props = $props();
	const i18n = useI18n();
	const words = $derived(i18n.words.account);

	const form = untrack(() => {
		const name = typeof navigator === 'undefined' ? '' : browserName(navigator.userAgent);
		const form = new SignIn(api.accounts, () => i18n.language, { name, platform: 'web' }, ondone, start);
		if (problem) form.refused = new Refused(problem);
		return form;
	});
	onDestroy(() => form.stop());

	const fields: Record<Step, string[]> = {
		'sign-in': ['email', 'password'],
		create: ['email'],
		'sign-in-code': ['code'],
		'create-code': ['code', 'name', 'password'],
		'reset-code': ['code', 'password'],
	};
	const shown = $derived(fields[form.step]);
	// Beside its input if it has one here, otherwise above the button.
	const wrong = (field: string) => (form.refused?.field === field ? i18n.reason(form.refused.key) : undefined);
	const title = $derived(
		{
			'sign-in': words.signIn,
			create: words.createAccount,
			'sign-in-code': words.checkEmail,
			'create-code': words.checkEmail,
			'reset-code': words.newPasswordTitle,
		}[form.step],
	);
	const main = $derived(
		{
			'sign-in': words.signIn,
			create: words.sendCode,
			'sign-in-code': words.signIn,
			'create-code': words.createAccount,
			'reset-code': words.savePassword,
		}[form.step],
	);
	const text = $derived(form.codeStep ? words.codeSentTo(form.email.trim()) : form.step === 'create' ? words.createText : undefined);
	const idle = $derived(form.busy === null);
</script>

<svelte:head><title>{title}</title></svelte:head>

<Focused {title} {text}>
	<form
		novalidate
		onsubmit={(event) => {
			event.preventDefault();
			void form.go();
		}}
	>
		{#if shown.includes('email')}
			<Field label={words.email} kind="email" bind:value={form.email} error={wrong('email')} />
		{/if}
		{#if shown.includes('code')}
			<Field label={words.code} kind="code" bind:value={form.code} error={wrong('code')} />
		{/if}
		{#if shown.includes('name')}
			<Field label={words.name} kind="name" bind:value={form.name} error={wrong('name')} />
		{/if}
		{#if shown.includes('password')}
			<Field
				label={form.step === 'sign-in' ? words.password : form.step === 'create-code' ? words.passwordOptional : words.newPassword}
				kind={form.step === 'sign-in' ? 'password' : 'new-password'}
				hint={form.step === 'sign-in' ? undefined : words.passwordHint}
				bind:value={form.password}
				error={wrong('password')}
			/>
		{/if}
		{#if form.refused && !shown.includes(form.refused.field ?? '')}<Notice text={i18n.reason(form.refused.key)} />{/if}
		<div class="buttons">
			<Button text={main} type="submit" enabled={idle} busy={form.busy === 'main'} />
			{#if google === 'on' && !form.codeStep}
				<Button text={words.google} variant="secondary" enabled={idle} onclick={() => location.assign('/google')} />
			{/if}
			{#if form.step === 'sign-in'}
				<Button
					text={words.emailCode}
					variant="secondary"
					enabled={idle}
					busy={form.busy === 'code'}
					onclick={() => form.sendCode('sign-in-code', 'code')}
				/>
				<Button
					text={words.forgotPassword}
					variant="quiet"
					enabled={idle}
					busy={form.busy === 'reset'}
					onclick={() => form.sendCode('reset-code', 'reset')}
				/>
				<Button text={words.createAccount} variant="quiet" onclick={() => form.show('create')} />
			{:else if form.codeStep}
				<Button
					text={form.wait > 0 ? words.newCodeIn(form.wait) : words.newCode}
					variant="secondary"
					enabled={form.wait <= 0 && idle}
					busy={form.busy === 'code'}
					onclick={() => form.sendCode(form.step, 'code')}
				/>
				<Button text={words.otherEmail} variant="quiet" onclick={() => form.show('sign-in')} />
			{:else}
				<Button text={words.haveAccount} variant="quiet" onclick={() => form.show('sign-in')} />
			{/if}
		</div>
	</form>
</Focused>

<style>
	form {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 16px;
	}

	.buttons {
		display: grid;
		gap: 8px;
		margin-top: 8px;
		font-variant-numeric: tabular-nums;
	}
</style>
