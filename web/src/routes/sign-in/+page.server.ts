import { redirect } from '@sveltejs/kit';
import { renew } from '#lib/server/session.ts';
import type { PageServerLoad } from './$types';

export const load: PageServerLoad = async (event) => {
	// Asked for real: cookies of a session that ended would send someone in circles.
	if (event.locals.signedIn && (await renew(event))) redirect(303, '/notes');
	return { create: event.url.searchParams.has('create') };
};
