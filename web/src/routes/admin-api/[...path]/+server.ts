import { forwardAdmin } from '#lib/server/session.ts';
import type { RequestHandler } from './$types';

const handle: RequestHandler = (event) => forwardAdmin(event, event.request, event.params.path, event.url.search);

export const GET = handle;
export const POST = handle;
export const PUT = handle;
export const DELETE = handle;
