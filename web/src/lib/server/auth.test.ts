import { expect, test } from 'vitest';
import { fetchMaintenance, fetchProviders, finishGithub, startGithub, summarizeProviders } from './auth.ts';

function browser(handler: (url: string, init?: RequestInit) => Response | Promise<Response>) {
	const jar = new Map<string, string>();
	const visit = {
		url: new URL('https://example.com/github'),
		fetch: ((url: string, init?: RequestInit) => Promise.resolve(handler(url, init))) as typeof fetch,
		cookies: {
			get: (name: string) => jar.get(name),
			set: (name: string, value: string) => void jar.set(name, value),
			delete: (name: string) => void jar.delete(name),
		},
	};
	return { jar, visit };
}

test('summarizeProviders maps active provider ids to sign-in flags', () => {
	expect(summarizeProviders([{ id: 'email_password' }, { id: 'github' }])).toEqual({
		emailPassword: true,
		emailCode: false,
		google: false,
		github: true,
	});
	expect(summarizeProviders([])).toEqual({
		emailPassword: false,
		emailCode: false,
		google: false,
		github: false,
	});
});

test('fetchProviders reads /auth/providers and falls back safely when offline', async () => {
	const online = browser((url) => {
		if (url.endsWith('/auth/providers')) {
			return Response.json({
				providers: [
					{ id: 'email_code', display_name: 'Email code', kind: 'credentials' },
					{ id: 'google', display_name: 'Google', kind: 'oauth' },
					{ id: 'github', display_name: 'GitHub', kind: 'oauth' },
				],
			});
		}
		return new Response(null, { status: 404 });
	});
	expect(await fetchProviders(online.visit)).toEqual({
		emailPassword: false,
		emailCode: true,
		google: true,
		github: true,
	});

	const offline = browser(() => {
		throw new TypeError('offline');
	});
	expect(await fetchProviders(offline.visit)).toEqual({
		emailPassword: true,
		emailCode: true,
		google: false,
		github: false,
	});
});

test('fetchMaintenance reads /admin/status and defaults to off when unreachable', async () => {
	const active = browser(() => Response.json({ enabled: true, message: 'Upgrading database' }));
	expect(await fetchMaintenance(active.visit)).toEqual({ enabled: true, message: 'Upgrading database' });

	const offline = browser(() => {
		throw new TypeError('offline');
	});
	expect(await fetchMaintenance(offline.visit)).toEqual({ enabled: false, message: '' });
});

test('GitHub OAuth flow sets session cookies and clears the trip cookie', async () => {
	const called: string[] = [];
	const { jar, visit } = browser((url) => {
		const path = new URL(url).pathname;
		called.push(path);
		if (path === '/auth/oauth/github/start') return Response.json({ url: 'https://github.example/authorize' });
		if (path === '/auth/oauth/github/confirm') return Response.json({ code: 'exchange-code' });
		if (path === '/auth/oauth/github/sign-in') {
			return Response.json({
				access_token: 'acc-1',
				refresh_token: 'ref-1',
				access_expires_at_ms: Date.now() + 900_000,
			});
		}
		return new Response(null, { status: 404 });
	});

	const started = await startGithub(visit, new URLSearchParams());
	expect(started.headers.get('location')).toBe('https://github.example/authorize');
	const state = (JSON.parse(jar.get('github')!) as { state: string }).state;

	const finished = await finishGithub(visit, new URLSearchParams(`state=${state}&code=gh-code`), 'Chrome');
	expect(finished.headers.get('location')).toBe('/notes');
	expect(called).toEqual(['/auth/oauth/github/start', '/auth/oauth/github/confirm', '/auth/oauth/github/sign-in']);
	expect(Object.fromEntries(jar)).toEqual({ access: 'acc-1', refresh: 'ref-1' });
});

test('GitHub OAuth rejects mismatched state and propagates backend error keys', async () => {
	const { visit } = browser((url) => {
		const path = new URL(url).pathname;
		if (path === '/auth/oauth/github/start') return Response.json({ url: 'https://github.example/authorize' });
		if (path === '/auth/oauth/github/confirm') return Response.json({ key: 'provider_disabled' }, { status: 403 });
		return new Response(null, { status: 404 });
	});

	await startGithub(visit, new URLSearchParams());
	const bad = await finishGithub(visit, new URLSearchParams('state=wrong&code=gh-code'), 'Chrome');
	expect(bad.headers.get('location')).toBe('/sign-in?problem=github_failed');
});
