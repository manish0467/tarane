import { neon } from '@neondatabase/serverless';

const reply = (status) => new Response(null, { status, headers: { 'cache-control': 'no-store' } });

export async function expireMail(env) {
  if (!env.MAIL_DATABASE_URL) return;
  const sql = neon(env.MAIL_DATABASE_URL);
  await sql`select tarane_mail.expire()`;
}

export async function mailRequest(request, env, connect = neon) {
  if (request.method !== 'POST') return reply(405);
  if (request.headers.get('origin') !== new URL(request.url).origin) return reply(403);
  if (request.headers.get('content-type')?.split(';')[0] !== 'application/json') return reply(415);
  if (!env.MAIL_DATABASE_URL || !env.MAIL_LIMIT) return reply(503);
  try {
    const limit = await env.MAIL_LIMIT.limit({ key: request.headers.get('cf-connecting-ip') || 'local' });
    if (!limit.success) return reply(429);
    let body = '';
    if (!request.body) return reply(400);
    for await (const chunk of request.body.pipeThrough(new TextDecoderStream())) {
      body += chunk;
      if (body.length > 1024) return reply(413);
    }
    let data;
    try { data = JSON.parse(body); } catch { return reply(400); }
    if (!data || typeof data !== 'object') return reply(400);
    const sql = connect(env.MAIL_DATABASE_URL);
    if (data.action === 'confirm' || data.action === 'remove') {
      if (typeof data.token !== 'string' ||
          !/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/.test(data.token)) return reply(400);
      const [row] = await sql`select tarane_mail.respond(${data.token}::uuid, ${data.action === 'confirm'}) as ok`;
      return reply(row.ok ? 204 : 410);
    }
    if (data.action !== 'join' || typeof data.email !== 'string' ||
        !['beta', 'stable'].includes(data.topic)) return reply(400);
    const email = data.email.trim().toLowerCase();
    if (email.length > 254 || !/^[a-z0-9_+.'%-]{1,64}@[a-z0-9.-]+\.[a-z]{2,63}$/.test(email))
      return reply(400);
    await sql`select tarane_mail.request(${email}, ${data.topic})`;
    return reply(202); // Same result for repeat submissions; never disclose membership.
  } catch {
    return reply(503); // No DB errors, addresses or confirmation tokens in logs.
  }
}
