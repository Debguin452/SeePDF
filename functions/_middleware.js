const cors = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
  'Access-Control-Max-Age': '86400'
};

export async function onRequest(context) {
  const { method } = context.request;
  if (method === 'OPTIONS') return new Response(null, { status: 204, headers: cors });
  if (method !== 'GET') return Response.json({ error: 'method not allowed' }, { status: 405, headers: { ...cors, Allow: 'GET, OPTIONS' } });
  const response = await context.next();
  const out = new Response(response.body, response);
  const extra = { ...cors, 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer' };
  for (const [name, value] of Object.entries(extra)) out.headers.set(name, value);
  return out;
}
