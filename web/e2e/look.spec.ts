import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { newEmail, signUp, write } from './people.ts';

// Draws every screen at every size in both themes into test-results/screens, for a person to look at.
// What a machine can judge is checked here: text that sticks out, small targets, and access.
const SIZES = [
	[320, 568],
	[390, 844],
	[820, 1180],
	[1280, 800],
	[1440, 900],
] as const;

async function look(page: Page, name: string, ready: () => Promise<unknown>) {
	for (const scheme of ['light', 'dark'] as const) {
		await page.emulateMedia({ colorScheme: scheme, reducedMotion: 'reduce' });
		for (const [width, height] of SIZES) {
			await page.setViewportSize({ width, height });
			await ready();
			await page.screenshot({ path: `test-results/screens/${name}-${width}-${scheme}.png`, animations: 'disabled' });
			const wrong = await page.evaluate((phone) => {
				const seen = (element: Element) => element.checkVisibility({ opacityProperty: true, visibilityProperty: true });
				const all = [...document.querySelectorAll('body *')].filter(seen);
				const wide = all.filter((element) => element.getBoundingClientRect().right > innerWidth + 1);
				const small = all.filter((element) => {
					const { width, height } = element.getBoundingClientRect();
					return phone && element.matches('button, a') && (height < 44 || width < 44);
				});
				const say = (element: Element) => `${element.tagName} ${element.textContent?.trim().slice(0, 40)}`;
				return { wide: wide.map(say), small: small.map(say), page: document.documentElement.scrollWidth - innerWidth };
			}, width <= 440);
			expect(wrong, `${name} at ${width}`).toEqual({ wide: [], small: [], page: 0 });
		}
		const { violations } = await new AxeBuilder({ page }).analyze();
		expect(violations.map(({ id, nodes }) => `${id}: ${nodes.map(({ html }) => html).join(' ')}`), `${name} ${scheme}`).toEqual([]);
	}
}

test('home, signing in and a missing page', async ({ page }) => {
	await page.goto('/');
	await look(page, 'home', () => expect(page.getByRole('heading', { level: 1 })).toBeVisible());
	await page.goto('/sign-in');
	await look(page, 'sign-in', () => expect(page.getByLabel('Email')).toBeVisible());
	await page.getByRole('button', { name: 'Sign in' }).click();
	await expect(page.getByLabel('Email')).toHaveAttribute('aria-invalid', 'true');
	await look(page, 'sign-in-wrong', () => expect(page.getByLabel('Email')).toBeVisible());
	await page.goto('/google/done');
	await look(page, 'google-done', () => expect(page.getByText('Go back to the app')).toBeVisible());
	await page.goto('/nowhere');
	await look(page, 'missing', () => expect(page.getByText("This page doesn't exist")).toBeVisible());
});

test('the design system', async ({ page }) => {
	await page.goto('/ds');
	await look(page, 'ds', () => expect(page.getByText('Colors')).toBeVisible());
	await page.getByRole('button', { name: 'Open a dialog' }).click();
	await look(page, 'dialog', () => expect(page.getByRole('dialog')).toBeVisible());
});

test('a long name in the menu stays on one line on a phone', async ({ page }) => {
	await signUp(page, newEmail('ayu'), 'Ayu');
	await page.setViewportSize({ width: 320, height: 568 });
	const name = page.getByRole('navigation').locator('span').first();
	const before = (await name.boundingBox())!;
	await name.evaluate((element) => (element.textContent = 'Everything that was ordered'));
	const after = (await name.boundingBox())!;
	expect(after.height).toBe(before.height);
	expect(after.width).toBeLessThanOrEqual(160);
});

test('notes', async ({ page }) => {
	test.setTimeout(60_000);
	await signUp(page, newEmail('ayu'), 'Ayu');
	await look(page, 'notes-empty', () => expect(page.getByText('No notes yet')).toBeVisible());
	await write(page, 'Books to read', 'The one about the lighthouse keeper');
	await page.goto('/notes');
	await write(page, 'A rather long title that goes on for a while, to see where it ends on a phone', 'Oat milk\nRice\nSoap');
	await page.getByRole('button', { name: 'Pin' }).click();
	await look(page, 'note', () => expect(page.getByLabel('Title', { exact: true })).toBeVisible());
	await page.goto('/notes');
	await look(page, 'notes', () => expect(page.getByRole('link', { name: 'Books to read' })).toBeVisible());
	await page.goto('/notes/0190a000-0000-7000-8000-000000000000');
	await look(page, 'note-gone', () => expect(page.getByRole('heading', { name: 'This note is gone', level: 2 })).toBeVisible());
});

test('a note with files', async ({ page }) => {
	test.setTimeout(60_000);
	await signUp(page, newEmail('ayu'), 'Ayu');
	await write(page, 'Holiday', 'Sunday, by train');
	const picture = await page.screenshot();
	await page.locator('input[type=file]').setInputFiles([
		{ name: 'beach.png', mimeType: 'image/png', buffer: picture },
		{ name: 'A plan with a rather long name for the garden behind the house.pdf', mimeType: 'application/pdf', buffer: Buffer.alloc(300_000, 1) },
	]);
	await expect(page.getByRole('link', { name: /garden/ })).toBeVisible();
	// One that is on its way for as long as the pictures take.
	await page.route('**/api/files/Upload', (route) => route.abort());
	await page.locator('input[type=file]').setInputFiles([{ name: 'film.mp4', mimeType: 'video/mp4', buffer: Buffer.alloc(1000, 1) }]);
	await look(page, 'files', () => expect(page.getByText('film.mp4')).toBeVisible());
});

test('settings and members', async ({ page }) => {
	test.setTimeout(60_000);
	await signUp(page, newEmail('ayu'), 'Ayu Lestari');
	await page.goto('/settings');
	await look(page, 'settings', () => expect(page.getByRole('heading', { name: 'Devices' })).toBeVisible());
	await page.getByRole('button', { name: /Only you/ }).click();
	await look(page, 'workspaces', () => expect(page.getByRole('dialog')).toBeVisible());
	await page.getByRole('button', { name: 'New workspace' }).click();
	await page.getByLabel('Name', { exact: true }).fill('Book club');
	await page.getByRole('button', { name: 'Create' }).click();
	await page.getByRole('link', { name: 'Members' }).click();
	await page.getByRole('button', { name: 'Invite someone' }).click();
	await look(page, 'invite', () => expect(page.getByRole('dialog')).toBeVisible());
	await page.getByLabel('Email').fill(newEmail('budi.santoso'));
	await page.getByRole('button', { name: 'Send invitation' }).click();
	await look(page, 'members', () => expect(page.getByRole('heading', { name: 'Invited' })).toBeVisible());
	await page.getByRole('button', { name: 'Leave workspace' }).click();
	await look(page, 'leave', () => expect(page.getByRole('dialog')).toBeVisible());
});
