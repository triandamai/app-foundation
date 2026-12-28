import { expect, test } from 'vitest';
import { Refused } from '#lib/api/client.ts';
import { adminApi, requestAdmin } from './api.ts';

test('requestAdmin parses JSON responses and 204 no-content replies', async () => {
	const ok = (async () => Response.json({ enabled: true, message: 'Soon', allow_admins: true })) as typeof fetch;
	expect(await adminApi.getMaintenance(ok)).toEqual({ enabled: true, message: 'Soon', allow_admins: true });

	const noContent = (async () => new Response(null, { status: 204 })) as typeof fetch;
	expect(await adminApi.suspendUser('u-1', noContent)).toBeUndefined();
});

test('requestAdmin maps backend error keys to Refused and handles offline failures', async () => {
	const forbidden = (async () => Response.json({ key: 'forbidden', details: '' }, { status: 403 })) as typeof fetch;
	await expect(requestAdmin('maintenance', {}, forbidden)).rejects.toEqual(new Refused('forbidden'));

	const offline = (async () => {
		throw new TypeError('network down');
	}) as typeof fetch;
	await expect(requestAdmin('maintenance', {}, offline)).rejects.toEqual(new Refused('offline'));
});
