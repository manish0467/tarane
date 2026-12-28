import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { runInNewContext } from 'node:vm';
import { PGlite } from '@electric-sql/pglite';
import worker from './src/index.js';
import { mailRequest } from './src/mail.js';

const origin = 'https://example.org';
const post = (body, from = origin) => new Request(origin + '/api/mail', {
  method: 'POST', headers: { origin: from, 'content-type': 'application/json' },
  body: JSON.stringify(body),
});
const env = { MAIL_DATABASE_URL: 'test', MAIL_LIMIT: { limit: () => ({ success: true }) } };
const join = { action: 'join', email: 'Test@example.org', topic: 'beta' };

test('rejects foreign submissions, errors and unavailable or rate-limited registration', async () => {
  assert.equal((await worker.fetch(post(join), {})).status, 503);
  const failed = await mailRequest(post(join), env, () => async () => { throw new Error('database unavailable'); });
  assert.equal(failed.status, 503);
  assert.equal(await failed.text(), '');
  assert.equal((await worker.fetch(post(join, 'https://other.test'), env)).status, 403);
  assert.equal((await worker.fetch(post(join), { ...env, MAIL_LIMIT: { limit: () => ({ success: false }) } })).status, 429);
  for (const invalid of [{ topic: 'ads' }, { email: 'bad' }, { email: 'a\nb@example.net' }, { action: 'remove' }])
    assert.equal((await mailRequest(post({ ...join, ...invalid }), env, () => null)).status, 400);
  assert.equal((await mailRequest(post('x'.repeat(1200)), env)).status, 413);
});

test('the website shows zero, one or several active listeners independently of Jam rooms', async () => {
  const script = await readFile('./public/main.js', 'utf8');
  for (const count of [0, 1, 3]) {
    const fields = { live: {}, now: { hidden: true }, 'now-text': {} };
    runInNewContext(script, {
      document: { getElementById: key => fields[key], querySelectorAll: () => [] },
      fetch: async url => Response.json(url.endsWith('/stats')
        ? { live: { listening: count, rooms: 1, listeners: 5 } } : {}),
    });
    await new Promise(setImmediate);
    assert.equal(fields.now.hidden, false);
    assert.equal(fields['now-text'].textContent, `${count} listener${count === 1 ? '' : 's'} now`);
  }
});

test('independent consent, idempotence, confirmation, expiry and removal in PostgreSQL', async t => {
  const db = new PGlite();
  t.after(() => db.close());
  await db.exec(await readFile('../neon/migrations/20261228000000_release_mail.sql', 'utf8'));
  const connect = () => async (strings, ...values) => {
    const query = strings.reduce((sql, part, i) => `${sql}$${i}${part}`);
    return (await db.query(query, values)).rows;
  };
  const send = async data => (await mailRequest(post(data), env, connect)).status;
  const rows = async () => (await db.query('select * from tarane_mail.requests order by topic')).rows;
  assert.equal(await send(join), 202);
  assert.equal(await send(join), 202);
  assert.equal(await send({ ...join, topic: 'stable' }), 202);
  const entries = await rows();
  assert.equal(entries.length, 2);
  assert.equal(entries[0].email, 'test@example.org');
  const token = entries[0].token;
  assert.equal(await send({ action: 'confirm', token }), 410);
  await db.exec("update tarane_mail.requests set challenge_at=now() where topic='beta'");
  assert.equal(await send({ action: 'confirm', token }), 204);
  assert.equal(await send({ action: 'confirm', token }), 410);
  assert.equal((await rows())[1].confirmed_at, null);
  await db.exec("update tarane_mail.requests set requested_at=now()-interval '8 days'; select tarane_mail.expire()");
  assert.equal((await rows()).length, 1);
  assert.equal(await send({ action: 'remove', token }), 204);
  assert.equal(await send({ action: 'confirm', token }), 410);
  assert.equal((await rows()).length, 0);
});

test('the public update channel offers stable releases only', async t => {
  const previous = globalThis.caches;
  globalThis.caches = { default: { match: async () => undefined, put: async () => {} } };
  t.after(() => { globalThis.caches = previous; });
  let tag = 'v1.4.0-beta.1';
  t.mock.method(globalThis, 'fetch', async url => url.endsWith('/latest')
    ? new Response(null, { status: 302, headers: { location: `/releases/tag/${tag}` } })
    : Response.json({ assets: [] }));
  const update = () => worker.fetch(new Request(origin + '/api/update'), {}, { waitUntil() {} });
  assert.equal((await update()).status, 404);
  tag = 'v1.4.0';
  const data = await (await update()).json();
  assert.equal(data.tag_name, tag);
  assert.ok(data.assets.some(asset => asset.name === 'SHA256SUMS.txt'));
});
