import { STORAGE_URL } from '$app/env/private';
import { redirect } from '@sveltejs/kit';
import type { LayoutServerLoad } from './$types';

export const load: LayoutServerLoad = ({ locals, cookies }) => {
	if (!locals.signedIn) redirect(303, '/sign-in');
	return { chosenWorkspace: cookies.get('workspace'), takesFiles: STORAGE_URL !== '' };
};
