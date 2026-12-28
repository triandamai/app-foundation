import { SERVER_URL } from '$app/env/private';
import { Refused } from '../api/client.ts';
import { APP_SCHEME } from '../app.ts';
import { browserName } from '../features/account/sign-in.svelte.ts';
import { googleIsOn } from './google.ts';
import { keep, options, type Visit } from './session.ts';

export interface PublicProvider {
	id: string;
	display_name: string;
	kind: 'credentials' | 'oauth';
	page?: string;
}

export interface SignInProviders {
	emailPassword: boolean;
	emailCode: boolean;
	google: boolean;
	github: boolean;
}

export interface PublicMaintenance {
	enabled: boolean;
	message: string;
}

interface Trip {
	state: string;
	verifier: string;
	challenge: string;
	app?: string;
	secret?: string;
}

const COOKIE = 'github';
const TEN_MINUTES = 10 * 60;
const PATIENCE = 1_500;

const base64url = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const random = () => base64url(crypto.getRandomValues(new Uint8Array(32)));
const challengeOf = async (verifier: string) => base64url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier))));
const go = (location: string) => new Response(null, { status: 303, headers: { location, 'cache-control': 'no-store' } });

/** Converts the backend's /auth/providers payload into booleans for the sign-in screen. */
export function summarizeProviders(providers: readonly Pick<PublicProvider, 'id'>[]): SignInProviders {
	const ids = new Set(providers.map((p) => p.id));
	return {
		emailPassword: ids.has('email_password'),
		emailCode: ids.has('email_code'),
		google: ids.has('google'),
		github: ids.has('github'),
	};
}

/** Fetches active sign-in providers from the backend, falling back safely if unavailable. */
export async function fetchProviders(visit: Pick<Visit, 'fetch'>): Promise<SignInProviders> {
	try {
		const response = await visit.fetch(`${SERVER_URL}/auth/providers`, { signal: AbortSignal.timeout(PATIENCE) });
		if (response.ok) {
			const data = (await response.json()) as { providers?: PublicProvider[] };
			if (Array.isArray(data.providers)) return summarizeProviders(data.providers);
		}
	} catch {
		// Fall through to legacy discovery.
	}
	return {
		emailPassword: true,
		emailCode: true,
		google: await googleIsOn(visit),
		github: false,
	};
}

/** Fetches public maintenance status without failing the page if the server is unreachable. */
export async function fetchMaintenance(visit: Pick<Visit, 'fetch'>): Promise<PublicMaintenance> {
	try {
		const response = await visit.fetch(`${SERVER_URL}/admin/status`, { signal: AbortSignal.timeout(PATIENCE) });
		if (response.ok) {
			const data = (await response.json()) as Partial<PublicMaintenance>;
			return { enabled: Boolean(data.enabled), message: typeof data.message === 'string' ? data.message : '' };
		}
	} catch {
		// Ignore when offline or unsupported.
	}
	return { enabled: false, message: '' };
}

async function askJson<T>(visit: Pick<Visit, 'fetch'>, path: string, body: unknown, patience = 10_000): Promise<T> {
	let response: Response;
	try {
		response = await visit.fetch(`${SERVER_URL}${path}`, {
			method: 'POST',
			headers: { 'content-type': 'application/json' },
			body: JSON.stringify(body),
			signal: AbortSignal.timeout(patience),
		});
	} catch {
		throw new Refused('offline');
	}
	const data = (await response.json().catch(() => ({}))) as { key?: string };
	if (!response.ok) throw new Refused(data.key ?? 'other');
	return data as T;
}

function appAddress(to: string): string | undefined {
	if (to === 'app') return `${APP_SCHEME}://github`;
	const port = /^\d{4,5}$/.test(to) ? Number(to) : 0;
	return port >= 1024 && port <= 65_535 ? `http://127.0.0.1:${port}/` : undefined;
}

function backTo(app: string | undefined, name: 'code' | 'problem', value: string) {
	return app ? go(`${app}?${new URLSearchParams({ [name]: value })}`) : go(`/sign-in?${new URLSearchParams({ [name]: value })}`);
}

const keyOf = (error: unknown) => (error instanceof Refused ? error.key : 'other');

/** Sends someone to GitHub to sign in. */
export async function startGithub(visit: Visit, search: URLSearchParams): Promise<Response> {
	const to = search.get('to');
	const app = to === null ? undefined : appAddress(to);
	const challenge = search.get('challenge');
	if (to !== null && (!app || !challenge)) return go('/sign-in?problem=github_failed');

	const trip: Trip = app
		? { state: random(), verifier: random(), challenge: challenge!, app }
		: { state: random(), verifier: random(), challenge: '', secret: random() };
	if (trip.secret) trip.challenge = await challengeOf(trip.secret);
	try {
		const { url } = await askJson<{ url: string }>(visit, '/auth/oauth/github/start', {
			state: trip.state,
			code_challenge: await challengeOf(trip.verifier),
		});
		visit.cookies.set(COOKIE, JSON.stringify(trip), { ...options(visit, TEN_MINUTES), path: '/github' });
		return go(url);
	} catch (error) {
		return backTo(app, 'problem', keyOf(error));
	}
}

function readTrip(cookie: string | undefined): Trip | undefined {
	try {
		return cookie ? (JSON.parse(cookie) as Trip) : undefined;
	} catch {
		return undefined;
	}
}

/** Handles GitHub's callback redirect and establishes a session cookie. */
export async function finishGithub(visit: Visit, search: URLSearchParams, agent: string): Promise<Response> {
	const trip = readTrip(visit.cookies.get(COOKIE));
	visit.cookies.delete(COOKIE, { path: '/github' });
	if (!trip || trip.state !== search.get('state')) return go('/sign-in?problem=github_failed');
	const oauthCode = search.get('code');
	if (!oauthCode) return trip.app ? backTo(trip.app, 'problem', 'cancelled') : go('/sign-in');

	try {
		const { code } = await askJson<{ code: string }>(visit, '/auth/oauth/github/confirm', {
			code: oauthCode,
			verifier: trip.verifier,
			challenge: trip.challenge,
		});
		if (trip.app) return backTo(trip.app, 'code', code);
		const session = await askJson<{
			access_token: string;
			refresh_token: string;
			access_expires_at_ms: number;
		}>(visit, '/auth/oauth/github/sign-in', {
			code,
			verifier: trip.secret,
			device_name: browserName(agent),
			platform: 'web',
		});
		keep(visit, {
			accessToken: session.access_token,
			refreshToken: session.refresh_token,
			accessExpiresAtMs: BigInt(session.access_expires_at_ms),
		});
		return go('/notes');
	} catch (error) {
		return backTo(trip.app, 'problem', keyOf(error));
	}
}
