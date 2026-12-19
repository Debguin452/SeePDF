const cors = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
  'Access-Control-Max-Age': '86400'
};

// Local (per-IP) and global request caps, enforced on every route under
// functions/. Uses the Cache API as a lightweight counter so no extra
// Cloudflare resource (KV/Durable Objects) is needed — the trade-off is
// that it's "best effort": concurrent requests can race on the
// read-increment-write and slightly under-count under heavy concurrency.
// That's an acceptable trade for an update-check endpoint with modest
// traffic. For a hardened, properly atomic limit, also enable Cloudflare's
// native Rate Limiting Rules (dashboard: Security > WAF > Rate limiting) —
// those apply at the edge before this code even runs and don't have this
// race, and the two layers complement each other.
const RATE = {
  perIp: { limit: 20, windowMs: 60_000 },
  global: { limit: 300, windowMs: 60_000 }
};

async function withinLimit(key, limit, windowSeconds) {
  const cache = caches.default;
  const cacheKey = new Request(`https://ratelimit.internal/${encodeURIComponent(key)}`);
  const hit = await cache.match(cacheKey);
  let count = 0;
  if (hit) {
    count = Number((await hit.json()).count) || 0;
  }
  count += 1;
  const stored = new Response(JSON.stringify({ count }), {
    headers: { 'Cache-Control': `max-age=${windowSeconds}` }
  });
  // Don't block the request on the write completing.
  cache.put(cacheKey, stored);
  return count <= limit;
}

export async function onRequest(context) {
  const { method, headers } = context.request;
  if (method === 'OPTIONS') return new Response(null, { status: 204, headers: cors });
  if (method !== 'GET') return Response.json({ error: 'method not allowed' }, { status: 405, headers: { ...cors, Allow: 'GET, OPTIONS' } });

  const ip = headers.get('cf-connecting-ip') || 'unknown';
  const bucket = Math.floor(Date.now() / RATE.global.windowMs); // rotates every window, so old counters just age out
  const windowSeconds = Math.ceil(RATE.global.windowMs / 1000);

  const [okIp, okGlobal] = await Promise.all([
    withinLimit(`ip:${ip}:${bucket}`, RATE.perIp.limit, windowSeconds),
    withinLimit(`global:${bucket}`, RATE.global.limit, windowSeconds)
  ]);

  if (!okIp || !okGlobal) {
    return Response.json(
      { error: 'rate limited', retryAfter: windowSeconds },
      { status: 429, headers: { ...cors, 'Retry-After': String(windowSeconds) } }
    );
  }

  const response = await context.next();
  const out = new Response(response.body, response);
  const extra = { ...cors, 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer' };
  for (const [name, value] of Object.entries(extra)) out.headers.set(name, value);
  return out;
}
