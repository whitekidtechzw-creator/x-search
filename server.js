// x-search server v2
// Serves the site and proxies Google Programmable Search (or Brave) + free autocomplete.
// Run:  GOOGLE_API_KEY=your_key node server.js   (optional GOOGLE_CX; or BRAVE_API_KEY as fallback)
const express = require('express');
const path = require('path');
const app = express();
const BKEY = process.env.BRAVE_API_KEY || '';

app.disable('x-powered-by');
app.set('trust proxy', 1);
app.use((req, res, next) => {
  res.set({ 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'strict-origin-when-cross-origin' });
  next();
});

// Only these files are public (the old express.static exposed server.js itself).
const send = f => (req, res) => res.sendFile(path.join(__dirname, f));
app.get('/healthz', (req, res) => res.json({ ok: true, live: !!(GKEY || BKEY) }));
app.get('/', send('x-search.html'));
app.get('/manifest.webmanifest', send('manifest.webmanifest'));
app.get('/sw.js', (req, res) => { res.set('Service-Worker-Allowed', '/'); res.sendFile(path.join(__dirname, 'sw.js')); });
app.get('/icon.svg', send('icon.svg'));
// Lets Android verify the app owns this site's links, so they open straight in the app.
app.get('/.well-known/assetlinks.json', (req, res) => res.json([{
  relation: ['delegate_permission/common.handle_all_urls'],
  target: { namespace: 'android_app', package_name: 'com.whitekid.xsearch', sha256_cert_fingerprints: ['5F:C9:01:A6:5E:B8:8A:1C:D4:09:65:F0:0D:1A:04:35:E4:F4:DA:85:BE:9A:A7:39:1F:3B:F7:82:00:D8:A7:84'] }
}]));

// ---------- logo proxy: real app icons (Google Play) and site logos, fetched by the server and cached ----------
// Fixed upstream hosts only, so this can't be used to reach other servers.
const UA = 'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36';
const icache = new Map();
const okDom = d => /^(?=.{3,100}$)([a-z0-9-]+\.)+[a-z]{2,}$/i.test(d);
const okPkg = p => /^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$/i.test(p) && p.length < 100;
async function grab(url, ms = 6000) {
  const r = await fetch(url, { redirect: 'follow', signal: AbortSignal.timeout(ms), headers: { 'User-Agent': UA, Accept: 'image/*,*/*;q=0.8' } });
  if (!r.ok) return null;
  const ct = (r.headers.get('content-type') || '').split(';')[0].trim();
  if (!/^image\//.test(ct)) return null;
  const b = Buffer.from(await r.arrayBuffer());
  return b.length < 150 || b.length > 700000 ? null : { ct, b };
}
async function playIcon(p) {
  try {
    const r = await fetch('https://play.google.com/store/apps/details?id=' + encodeURIComponent(p) + '&hl=en&gl=US', { signal: AbortSignal.timeout(7000), headers: { 'User-Agent': UA, 'Accept-Language': 'en-US,en;q=0.9' } });
    if (!r.ok) return null;
    const html = await r.text();
    const m = /<meta property="og:image" content="([^"]+)"/.exec(html) || /itemprop="image"[^>]*src="([^"]+)"/.exec(html) || /src="(https:\/\/play-lh\.googleusercontent\.com\/[^"]+)"[^>]*itemprop="image"/.exec(html);
    if (!m) return null;
    const u = m[1].replace(/&amp;/g, '&');
    if (!/^https:\/\/(play-lh|lh3)\.googleusercontent\.com\//.test(u)) return null;
    return await grab(u.replace(/=[sw]\d.*$/, '') + '=s192');
  } catch (e) { return null; }
}
async function siteIcon(d) {
  const list = [
    'https://t2.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=' + encodeURIComponent('https://' + d) + '&size=128',
    'https://icons.duckduckgo.com/ip3/' + d + '.ico',
    'https://www.google.com/s2/favicons?domain=' + encodeURIComponent(d) + '&sz=128'
  ];
  for (const u of list) { try { const g = await grab(u); if (g) return g; } catch (e) {} }
  return null;
}
app.get('/api/icon', async (req, res) => {
  const d = String(req.query.d || '').toLowerCase().replace(/^www\./, ''), p = String(req.query.p || '');
  if (!(p && okPkg(p)) && !(d && okDom(d))) return res.status(400).end();
  const key = (p && okPkg(p) ? 'p:' + p : '') + '|' + (okDom(d) ? d : '');
  let g = icache.get(key);
  if (g === undefined) {
    g = (p && okPkg(p) ? await playIcon(p) : null) || (okDom(d) ? await siteIcon(d) : null) || false;
    if (icache.size > 400) icache.clear();
    icache.set(key, g);
  }
  if (!g) return res.status(404).end();
  res.set({ 'Content-Type': g.ct, 'Cache-Control': 'public, max-age=604800' });
  res.send(g.b);
});

// tiny per-IP rate limit (60 req / min) and 1-hour cache (saves your free daily quota)
const hits = new Map();
app.use('/api', (req, res, next) => {
  const now = Date.now(), k = req.ip, e = hits.get(k);
  if (!e || now - e.t > 60000) hits.set(k, { t: now, n: 1 });
  else if (++e.n > 60) return res.status(429).json({ error: 'slow_down' });
  if (hits.size > 5000) hits.clear();
  next();
});
const cache = new Map();
const cget = (k, ttl = 3600000) => { const c = cache.get(k); return c && Date.now() - c.t < ttl ? c.v : null; };
const cset = (k, v) => { if (cache.size > 500) cache.clear(); cache.set(k, { t: Date.now(), v }); };

const GKEY = process.env.GOOGLE_API_KEY || '';
const GCX = process.env.GOOGLE_CX || 'e196c56516c164959';
const EP = { web: 'web/search', images: 'images/search', news: 'news/search', videos: 'videos/search' };
const num = v => { v = parseFloat(v); return isFinite(v) ? v : null; };
const favOf = h => h ? 'https://www.google.com/s2/favicons?domain=' + encodeURIComponent(h) + '&sz=64' : '';

// ---------- Google Programmable Search (free: 100 queries/day, 10 results each) ----------
function gNorm(type, x) {
  const pm = x.pagemap || {};
  const th = (pm.cse_thumbnail && pm.cse_thumbnail[0] && pm.cse_thumbnail[0].src) || (pm.cse_image && pm.cse_image[0] && pm.cse_image[0].src) || '';
  if (type === 'images') {
    const im = x.image || {};
    return { title: x.title || '', url: im.contextLink || x.link || '', desc: '', thumb: im.thumbnailLink || x.link || '', img: x.link || '',
      host: x.displayLink || '', fav: favOf(x.displayLink), age: '', source: x.displayLink || '', w: im.width, h: im.height };
  }
  return { title: x.title || '', url: x.link || '', desc: (x.snippet || '').replace(/\s+/g, ' '), thumb: /^https:/.test(th) ? th : '',
    host: x.displayLink || '', fav: favOf(x.displayLink), age: '', dur: '' };
}
async function googleSearch(type, q, page, tf) {
  const p = new URLSearchParams({ key: GKEY, cx: GCX, q, num: '10', start: String(page * 10 + 1) });
  if (type === 'images') p.set('searchType', 'image');
  if (type === 'videos') p.set('siteSearch', 'youtube.com');
  if (type === 'news') { p.set('q', q + ' news'); p.set('dateRestrict', 'm1'); p.set('sort', 'date'); }
  if (tf && type !== 'images') p.set('dateRestrict', tf + '1');
  const r = await fetch('https://www.googleapis.com/customsearch/v1?' + p);
  if (r.status === 429 || r.status === 403) { const e = new Error('quota'); e.code = 'quota'; throw e; }
  if (!r.ok) throw new Error('upstream_' + r.status);
  const j = await r.json();
  return (j.items || []).map(x => gNorm(type, x));
}

// ---------- Brave (fallback if no Google key) ----------
function bNorm(type, x) {
  const mu = x.meta_url || {};
  const o = { title: x.title || '', url: x.url || '', desc: x.description || '', thumb: (x.thumbnail && x.thumbnail.src) || '', host: mu.hostname || '', fav: mu.favicon || '', age: x.age || '' };
  if (type === 'images') { o.img = (x.properties && x.properties.url) || o.thumb; o.source = x.source || ''; o.w = x.properties && x.properties.width; o.h = x.properties && x.properties.height; }
  if (type === 'videos') o.dur = (x.video && x.video.duration) || '';
  return o;
}
async function braveSearch(type, q, offset, lat, lon, tf) {
  if (type === 'images' && offset > 0) return [];
  const p = new URLSearchParams({ q, count: type === 'images' ? '60' : '15', safesearch: 'moderate' });
  if (type !== 'images') p.set('offset', String(offset));
  if (tf && type !== 'images') p.set('freshness', { d: 'pd', w: 'pw', m: 'pm', y: 'py' }[tf]);
  const headers = { Accept: 'application/json', 'X-Subscription-Token': BKEY };
  if (lat !== null && lon !== null) { headers['X-Loc-Lat'] = String(lat); headers['X-Loc-Long'] = String(lon); }
  const r = await fetch('https://api.search.brave.com/res/v1/' + EP[type] + '?' + p, { headers });
  if (r.status === 429) { const e = new Error('quota'); e.code = 'quota'; throw e; }
  if (!r.ok) throw new Error('upstream_' + r.status);
  const j = await r.json();
  return (type === 'web' ? ((j.web && j.web.results) || []) : (j.results || [])).map(x => bNorm(type, x));
}

app.get('/api/search', async (req, res) => {
  if (!GKEY && !BKEY) return res.status(503).json({ error: 'no_key' });
  const type = EP[req.query.type] ? req.query.type : 'web';
  const q = String(req.query.q || '').trim().slice(0, 300);
  if (!q) return res.json({ results: [] });
  const offset = Math.min(9, Math.max(0, parseInt(req.query.offset) || 0));
  const lat = num(req.query.lat), lon = num(req.query.lon);
  const tf = ['d', 'w', 'm', 'y'].includes(req.query.tf) ? req.query.tf : '';
  const ck = [GKEY ? 'g' : 'b', type, q, offset, lat, lon, tf].join('|');
  const ttl = type === 'news' ? 3600000 : 21600000; // news 1h, everything else 6h (saves daily quota)
  const hit = cget(ck, ttl);
  if (hit) return res.json(hit);
  try {
    const results = GKEY ? await googleSearch(type, q, offset, tf) : await braveSearch(type, q, offset, lat, lon, tf);
    const out = { results };
    cset(ck, out);
    res.json(out);
  } catch (e) {
    if (e.code === 'quota') return res.status(429).json({ error: 'quota' });
    res.status(500).json({ error: 'search_failed' });
  }
});

// home-page "Top stories" feed: one shared query, cached 3 hours so it costs almost nothing
app.get('/api/feed', async (req, res) => {
  if (!GKEY && !BKEY) return res.status(503).json({ error: 'no_key' });
  const hit = cget('feed', 10800000);
  if (hit) return res.json(hit);
  try {
    const r = GKEY ? await googleSearch('news', 'top news today', 0) : await braveSearch('news', 'top news today', 0, null, null);
    const out = { results: r.filter(x => x.title && x.url).slice(0, 12) };
    cset('feed', out);
    res.json(out);
  } catch (e) {
    res.status(e.code === 'quota' ? 429 : 500).json({ error: e.code === 'quota' ? 'quota' : 'feed_failed' });
  }
});

// autocomplete (DuckDuckGo's open suggest endpoint, no key needed)
app.get('/api/suggest', async (req, res) => {
  const q = String(req.query.q || '').trim().slice(0, 100);
  if (!q) return res.json({ s: [] });
  const hit = cget('s|' + q);
  if (hit) return res.json(hit);
  try {
    const r = await fetch('https://duckduckgo.com/ac/?type=list&q=' + encodeURIComponent(q));
    const j = await r.json();
    const out = { s: Array.isArray(j[1]) ? j[1].slice(0, 8) : [] };
    cset('s|' + q, out);
    res.json(out);
  } catch (e) { res.json({ s: [] }); }
});

app.listen(process.env.PORT || 3000, () => console.log('x-search running' + ((GKEY || BKEY) ? '' : ' (no GOOGLE_API_KEY set, live results off)')));
