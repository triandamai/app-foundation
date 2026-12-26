#!/usr/bin/env node
// Tries a running server the way an app would, with the generated TypeScript and real emails:
//   docker compose -f infra/compose.yml up -d --wait
//   cd backend && cp .env.example .env && cargo run
//   node --experimental-transform-types scripts/smoke.mjs
import assert from 'node:assert/strict';
import { create, fromBinary, toBinary } from '../proto/node_modules/@bufbuild/protobuf/dist/esm/index.js';
import { ErrorBodySchema } from '../proto/gen/typescript/common_pb.ts';
import { Accounts } from '../proto/gen/typescript/accounts_pb.ts';
import { Role, Workspaces } from '../proto/gen/typescript/workspaces_pb.ts';

const SERVER = process.env.SERVER_URL ?? 'http://localhost:8090';
const MAILBOX = process.env.MAILBOX_URL ?? 'http://localhost:8026';
const run = Date.now();

/** One function per method, for one signed-in or signed-out person. */
function client(service, token) {
  const feature = service.typeName.split('.').at(-1).toLowerCase();
  return Object.fromEntries(
    service.methods.map((method) => [
      method.localName,
      async (request = {}) => {
        const response = await fetch(`${SERVER}/api/${feature}/${method.name}`, {
          method: 'POST',
          headers: token ? { authorization: `Bearer ${token}` } : {},
          body: toBinary(method.input, create(method.input, request)),
        });
        const bytes = new Uint8Array(await response.arrayBuffer());
        if (!response.ok) throw new Error(`${feature}/${method.name}: ${fromBinary(ErrorBodySchema, bytes).key}`);
        return fromBinary(method.output, bytes);
      },
    ]),
  );
}

async function lastEmail(address) {
  const query = encodeURIComponent(`to:"${address}"`);
  const { messages } = await (await fetch(`${MAILBOX}/api/v1/search?query=${query}&limit=1`)).json();
  assert.ok(messages.length, `no email to ${address}`);
  return messages[0].Subject;
}

async function signUp(name) {
  const email = `${name}.${run}@example.com`.toLowerCase();
  const accounts = client(Accounts);
  await accounts.sendCode({ email, language: 'en' });
  const code = (await lastEmail(email)).match(/\d{6}/)[0];
  const device = { name: 'Smoke test', platform: 'linux' };
  const session = await accounts.signUp({ email, code, name, password: `${name} password ${run}`, device });
  return { email, session, accounts: client(Accounts, session.accessToken), workspaces: client(Workspaces, session.accessToken) };
}

const ayu = await signUp('Ayu');
const budi = await signUp('Budi');
const shop = await ayu.workspaces.create({ name: 'Toko' });
await ayu.workspaces.invite({ workspaceId: shop.id, email: budi.email, role: Role.MEMBER, language: 'en' });
assert.match(await lastEmail(budi.email), /Toko/);
const { items: invitations } = await budi.workspaces.myInvitations();
await budi.workspaces.acceptInvitation({ invitationId: invitations[0].id });
assert.equal((await ayu.workspaces.members({ workspaceId: shop.id })).items.length, 2);

const refreshed = await client(Accounts).refresh({ refreshToken: ayu.session.refreshToken });
assert.equal((await client(Accounts, refreshed.accessToken).me()).name, 'Ayu');
await budi.accounts.signOut();
await assert.rejects(budi.workspaces.list(), /signed_out/);
console.log('The server works: sign-up by email, shared workspace, refresh and sign-out.');
