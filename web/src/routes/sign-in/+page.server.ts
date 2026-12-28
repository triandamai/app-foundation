import { redirect } from '@sveltejs/kit';
import { googleIsOn } from '#lib/server/google.ts';
import { renew } from '#lib/server/session.ts';
import type { PageServerLoad } from './$types';

export const load: PageServerLoad = async (event) => {
	// Asked for real: cookies of a session that ended would send someone in circles.
	if (event.locals.signedIn && (await renew(event))) redirect(303, '/notes');
	const { searchParams } = event.url;
	return {
		create: searchParams.has('create'),
		google: (await googleIsOn(event)) ? ('on' as const) : ('off' as const),
		problem: searchParams.get('problem') ?? undefined,
	};
};
