const API = 'https://api.github.com/repos/Debguin452/SeePDF/releases/latest';

export async function latestRelease(env, context) {
  const cache = caches.default;
  const key = new Request(API);
  const hit = await cache.match(key);
  if (hit) return hit.json();
  const headers = { Accept: 'application/vnd.github+json', 'User-Agent': 'seepdf-update-api' };
  if (env.GITHUB_TOKEN) headers.Authorization = `Bearer ${env.GITHUB_TOKEN}`;
  const response = await fetch(API, { headers });
  if (!response.ok) throw new Error(`GitHub responded ${response.status}`);
  const raw = await response.json();
  const apk = (raw.assets || []).find((asset) => asset.name.endsWith('.apk'));
  const data = {
    version: String(raw.tag_name || '').replace(/^v/i, ''),
    url: raw.html_url,
    apk: apk ? apk.browser_download_url : '',
    notes: String(raw.body || '').slice(0, 600),
    published: raw.published_at
  };
  const stored = new Response(JSON.stringify(data), { headers: { 'Cache-Control': 'public, max-age=600' } });
  context.waitUntil(cache.put(key, stored.clone()));
  return data;
}
