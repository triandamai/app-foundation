import { expect, test } from '@playwright/test';
import { another, newEmail, signUp, write } from './people.ts';

test('a note is saved while typing, found by searching, and can be deleted and brought back', async ({ page }) => {
	await signUp(page, newEmail('ayu'), 'Ayu');
	await write(page, 'Shopping', 'Oat milk');
	await write(page, 'Books to read');
	await page.reload();
	await expect(page.getByLabel('Title', { exact: true })).toHaveValue('Books to read');

	await page.getByRole('searchbox').fill('oat');
	await expect(page.getByRole('link', { name: 'Books to read' })).toHaveCount(0);
	await page.getByRole('link', { name: 'Shopping' }).click();
	await expect(page.getByLabel('Write', { exact: true })).toHaveValue('Oat milk');

	await page.getByRole('button', { name: 'Delete' }).click();
	await expect(page.getByText('Nothing found')).toBeVisible();
	await page.getByRole('button', { name: 'Undo' }).click();
	await expect(page.getByRole('link', { name: 'Shopping' })).toBeVisible();
});

test('a change shows in another browser right away, in the list and in the open note', async ({ page, browser }) => {
	const email = newEmail('ayu');
	await signUp(page, email, 'Ayu');
	await write(page, 'Shopping');
	const phone = await another(browser, email);
	await phone.getByRole('link', { name: 'Shopping' }).click();
	await expect(phone.getByLabel('Title', { exact: true })).toHaveValue('Shopping');
	// Until it listens. Then every change has to come by itself.
	await phone.waitForTimeout(1500);

	const start = Date.now();
	await page.getByLabel('Write', { exact: true }).fill('Oat milk');
	await expect(phone.getByLabel('Write', { exact: true })).toHaveValue('Oat milk', { timeout: 4000 });
	console.log(`arrived ${Date.now() - start} ms after typing, 500 of them waiting for a pause`);
	await phone.getByLabel('Title', { exact: true }).fill('Groceries');
	await expect(page.getByLabel('Title', { exact: true })).toHaveValue('Groceries', { timeout: 4000 });
	await expect(page.getByRole('link', { name: 'Groceries' })).toBeVisible();
	await phone.context().close();
});

test('a change that arrives while another page is opening is not lost', async ({ page, browser }) => {
	const email = newEmail('ayu');
	await signUp(page, email, 'Ayu');
	await write(page, 'Shopping');
	const phone = await another(browser, email);
	await page.goto('/notes');
	await page.waitForTimeout(1500);

	// Opening the note takes longer than the change needs to arrive.
	let opening = false;
	await page.route('**/api/notes/Get', async (route) => {
		if (!opening) {
			opening = true;
			await new Promise((done) => setTimeout(done, 2500));
		}
		await route.continue();
	});
	await page.getByRole('link', { name: 'Shopping' }).click();
	await expect.poll(() => opening).toBe(true);
	await write(phone, 'From the phone');
	await expect(page.getByLabel('Title', { exact: true })).toHaveValue('Shopping');
	await expect(page.getByRole('link', { name: 'From the phone' })).toBeVisible({ timeout: 4000 });
	await phone.context().close();
});

test('two tabs of one browser both hear about changes, also after one closes', async ({ page, browser }) => {
	const email = newEmail('ayu');
	await signUp(page, email, 'Ayu');
	const second = await page.context().newPage();
	await second.goto('/notes');
	const phone = await another(browser, email);
	await page.waitForTimeout(1500);

	await write(phone, 'First');
	for (const tab of [page, second]) await expect(tab.getByRole('link', { name: 'First' })).toBeVisible({ timeout: 4000 });
	await second.close();
	await page.waitForTimeout(1500);
	await write(phone, 'Second');
	await expect(page.getByRole('link', { name: 'Second' })).toBeVisible({ timeout: 4000 });
	await phone.context().close();
});

test('words written without a connection are kept and saved later', async ({ page, browser }) => {
	const email = newEmail('ayu');
	await signUp(page, email, 'Ayu');
	await write(page, 'Shopping');
	await page.context().setOffline(true);
	await page.getByLabel('Write', { exact: true }).fill('Written offline');
	await expect(page.getByText("You're offline.").first()).toBeVisible({ timeout: 15_000 });
	await expect(page.getByLabel('Write', { exact: true })).toHaveValue('Written offline');
	await page.context().setOffline(false);
	await expect(page.getByText("You're offline.")).toHaveCount(0, { timeout: 25_000 });

	const phone = await another(browser, email);
	await phone.getByRole('link', { name: 'Shopping' }).click();
	await expect(phone.getByLabel('Write', { exact: true })).toHaveValue('Written offline');
	await phone.context().close();
});

test('when two people change the same words, the one who comes second chooses', async ({ page, browser }) => {
	const email = newEmail('ayu');
	await signUp(page, email, 'Ayu');
	await write(page, 'Shopping');
	const phone = await another(browser, email);
	await phone.getByRole('link', { name: 'Shopping' }).click();
	await phone.waitForTimeout(1000);
	await phone.context().setOffline(true);
	await phone.getByLabel('Title', { exact: true }).fill('From the phone');
	await page.getByLabel('Title', { exact: true }).fill('From the computer');
	await expect(page.getByRole('link', { name: 'From the computer' })).toBeVisible();
	await phone.context().setOffline(false);
	await phone.getByRole('button', { name: 'Keep mine' }).click({ timeout: 25_000 });
	await expect(page.getByLabel('Title', { exact: true })).toHaveValue('From the phone');
	await phone.context().close();
});
