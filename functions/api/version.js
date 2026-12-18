import { latestRelease } from '../_lib/release.js';

export async function onRequestGet(context) {
  try {
    const data = await latestRelease(context.env, context);
    return Response.json(data, { headers: { 'Cache-Control': 'public, max-age=300' } });
  } catch {
    return Response.json({ error: 'upstream unavailable' }, { status: 502 });
  }
}
