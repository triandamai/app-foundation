import { create, toBinary } from '@bufbuild/protobuf';
import type { DescService } from '@bufbuild/protobuf';
import { expect, test } from 'vitest';
import { ErrorBodySchema } from '$proto/common_pb.ts';
import { NoteSchema, Notes } from '$proto/notes_pb.ts';
import { Refused, reads, writes } from './client.ts';

const note = () => new Response(toBinary(NoteSchema, create(NoteSchema, { title: 'Shopping' })));

function server(...answers: (() => Response)[]) {
	const ids: (string | null)[] = [];
	const urls: string[] = [];
	const fetch = (async (url: string, init: RequestInit) => {
		ids.push(new Headers(init.headers).get('x-command-id'));
		urls.push(url);
		return (answers.length > 1 ? answers.shift()! : answers[0]!)();
	}) as typeof globalThis.fetch;
	return { fetch, ids, urls };
}
const refusal = (status: number, key: string, details = {}) => () =>
	new Response(toBinary(ErrorBodySchema, create(ErrorBodySchema, { key, details })), { status });
const lost = () => {
	throw new TypeError('no connection');
};

test('a read has an address, an answer and no command id', async () => {
	const { fetch, ids, urls } = server(note);
	expect((await reads(Notes, fetch).create({ title: 'Shopping' })).title).toBe('Shopping');
	expect([ids, urls]).toEqual([[null], ['/api/notes/Create']]);
});

test('a feature with two words keeps its name in the address', async () => {
	const { fetch, urls } = server(note);
	const orderItems = { ...Notes, typeName: 'foundation.order_items.v1.OrderItems' } as unknown as typeof Notes;
	await reads(orderItems satisfies DescService, fetch).list({}).catch(() => {});
	expect(urls).toEqual(['/api/order_items/List']);
});

test('a write that got no answer is sent again with the same id', async () => {
	const { fetch, ids } = server(lost, refusal(503, 'offline'), note);
	await writes(Notes, { fetch, pauses: [0, 0] }).create({ title: 'Shopping' });
	expect(ids).toHaveLength(3);
	expect(new Set(ids).size).toBe(1);
	expect(ids[0]).toMatch(/^[0-9a-f-]{36}$/);
});

test('two writes have different ids', async () => {
	const { fetch, ids } = server(note);
	const notes = writes(Notes, { fetch });
	await notes.create({});
	await notes.create({});
	expect(new Set(ids).size).toBe(2);
});

test('a refusal is not sent again, and says which input is wrong', async () => {
	const { fetch, ids } = server(refusal(400, 'title_required', { field: 'title' }));
	const refused = await writes(Notes, { fetch, pauses: [0] }).create({}).catch((error) => error);
	expect(refused).toBeInstanceOf(Refused);
	expect([refused.key, refused.field, ids.length]).toEqual(['title_required', 'title', 1]);
});

test('no connection, and an answer from something in between, become plain reasons', async () => {
	const reason = async (answer: () => Response) =>
		(await reads(Notes, server(answer).fetch).list({}).catch((error) => error)).key;
	expect(await reason(lost)).toBe('offline');
	expect(await reason(() => new Response('<html>Bad gateway', { status: 502 }))).toBe('offline');
	expect(await reason(() => new Response('<html>Oops', { status: 500 }))).toBe('other');
});
