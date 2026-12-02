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
app.get('/healthz', (req, res) => res.json({ ok: true, live: true, ai: true, aiKey: !!process.env.AI_API_KEY }));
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
async function googleSearch(type, q, page, tf, safe) {
  const p = new URLSearchParams({ key: GKEY, cx: GCX, q, num: '10', start: String(page * 10 + 1) });
  if (safe) p.set('safe', 'active');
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
async function braveSearch(type, q, offset, lat, lon, tf, safe) {
  if (type === 'images' && offset > 0) return [];
  const p = new URLSearchParams({ q, count: type === 'images' ? '60' : '15', safesearch: safe ? 'strict' : 'moderate' });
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

const sports = require('./sports'), extras = require('./extras');
app.get('/api/team', sports.teamRoute);
app.get('/api/league', sports.leagueRoute);
app.get('/api/apps', extras.appsRoute);
app.get('/api/wallpaper', extras.wallpaperRoute);
const free = require('./freesearch');
app.get('/api/stock', free.stockRoute);
const PAGE = 10;
// Videos come straight from YouTube (no key needed). Web/news use Google or Brave when a key is set,
// and fall back to DuckDuckGo when there is no key or the daily quota is used up. Images fall back to Wikimedia Commons.
async function keylessSearch(type, q, offset, safe) {
  if (type === 'videos') return (await free.youtube(q)).slice(offset * PAGE, offset * PAGE + PAGE);
  if (type === 'images') {
    const b = await free.bingImages(q, offset).catch(() => []);
    if (b.length || offset) return b;
    return await free.commonsImages(q).catch(() => []);
  }
  return await free.webAny(q, offset, type === 'news', safe);
}
app.get('/api/search', async (req, res) => {
  const type = EP[req.query.type] ? req.query.type : 'web';
  const q = String(req.query.q || '').trim().slice(0, 300);
  if (!q) return res.json({ results: [] });
  const offset = Math.min(9, Math.max(0, parseInt(req.query.offset) || 0));
  const lat = num(req.query.lat), lon = num(req.query.lon);
  const tf = ['d', 'w', 'm', 'y'].includes(req.query.tf) ? req.query.tf : '';
  const safe = req.query.safe === '1';
  const ck = [GKEY ? 'g' : BKEY ? 'b' : 'f', type, q, offset, lat, lon, tf, safe ? 's' : ''].join('|');
  const ttl = type === 'news' ? 3600000 : 21600000; // news 1h, everything else 6h (saves daily quota)
  const hit = cget(ck, ttl);
  if (hit) return res.json(hit);
  const done = results => { const out = { results }; if (results.length) cset(ck, out); return res.json(out); };
  try {
    if (type === 'videos') { const v = await keylessSearch(type, q, offset, safe); if (v.length || offset) return done(v); }
    if (GKEY || BKEY) {
      try { return done(GKEY ? await googleSearch(type, q, offset, tf, safe) : await braveSearch(type, q, offset, lat, lon, tf, safe)); }
      catch (e) { if (type === 'videos') throw e; /* quota or upstream error: try the free source below */ }
    }
    return done(await keylessSearch(type, q, offset, safe));
  } catch (e) {
    res.status(500).json({ error: 'search_failed' });
  }
});

// ---------- home-page news: local Zimbabwe sources by RSS (free, no key), world headlines via the search API ----------
const ZW_FEEDS = [
  ['myzimbabwe.co.zw', 'https://www.myzimbabwe.co.zw/feed/'],
  ['fingaz.co.zw', 'https://fingaz.co.zw/feed/'],
  ['herald.co.zw', 'https://www.herald.co.zw/feed/'],
  ['newsday.co.zw', 'https://www.newsday.co.zw/feed/'],
  ['zimlive.com', 'https://www.zimlive.com/feed/'],
  ['newzimbabwe.com', 'https://www.newzimbabwe.com/feed/'],
  ['chronicle.co.zw', 'https://www.chronicle.co.zw/feed/'],
  ['zimeye.net', 'https://www.zimeye.net/feed/']
];
function xmlDecode(s) {
  return String(s || '').replace(/^\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*$/, '$1')
    .replace(/&#x([0-9a-f]+);/gi, (m, h) => String.fromCodePoint(parseInt(h, 16) || 63))
    .replace(/&#(\d+);/g, (m, d) => String.fromCodePoint(parseInt(d, 10) || 63))
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&');
}
const pickTag = (x, tag) => { const m = x.match(new RegExp('<' + tag + '(?:\\s[^>]*)?>([\\s\\S]*?)</' + tag + '>', 'i')); return m ? xmlDecode(m[1]).trim() : ''; };
function pickImage(item) {
  const cands = [];
  for (const m of item.matchAll(/<(?:media:content|media:thumbnail|enclosure)\b[^>]*>/gi)) {
    const t = m[0], u = (t.match(/\burl=["']([^"']+)["']/i) || [])[1], ty = (t.match(/\btype=["']([^"']+)["']/i) || [])[1] || '';
    if (u && (!ty || /^image\//i.test(ty))) cands.push(xmlDecode(u));
  }
  const body = xmlDecode(pickTag(item, 'content:encoded')) + ' ' + xmlDecode(pickTag(item, 'description'));
  for (const m of body.matchAll(/<img\b[^>]*?\bsrc=["']([^"']+)["']/gi)) cands.push(m[1]);
  return cands.map(u => u.replace(/^http:\/\//i, 'https://')).find(u => /^https:\/\//i.test(u) && !/emoji|gravatar|pixel|1x1|avatar|logo/i.test(u)) || '';
}
function ageStr(ts) {
  if (!ts) return '';
  const m = Math.max(0, Math.round((Date.now() - ts) / 60000));
  if (m < 60) return Math.max(1, m) + 'm ago';
  if (m < 1440) return Math.round(m / 60) + 'h ago';
  if (m < 10080) return Math.round(m / 1440) + 'd ago';
  return new Date(ts).toISOString().slice(0, 10);
}
function parseRss(xml, domain) {
  const out = [];
  for (const m of String(xml).matchAll(/<item\b[\s\S]*?<\/item>/gi)) {
    const it = m[0];
    const title = pickTag(it, 'title').replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
    let link = pickTag(it, 'link') || pickTag(it, 'guid');
    link = link.replace(/^http:\/\//i, 'https://');
    let host = '';
    try { const u = new URL(link); if (u.protocol === 'https:') host = u.hostname.replace(/^www\./, ''); } catch (e) {}
    if (!title || !host || !(host === domain || host.endsWith('.' + domain))) continue;
    const ts = Date.parse(pickTag(it, 'pubDate') || pickTag(it, 'dc:date')) || 0;
    out.push({ title: title.slice(0, 200), url: link, thumb: pickImage(it), host: domain, fav: '', age: ageStr(ts), ts });
  }
  return out;
}
async function zimFeed() {
  const all = await Promise.all(ZW_FEEDS.map(async ([domain, url]) => {
    try {
      const r = await fetch(url, { redirect: 'follow', signal: AbortSignal.timeout(7000), headers: { 'User-Agent': UA, Accept: 'application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.5' } });
      if (!r.ok) return [];
      return parseRss((await r.text()).slice(0, 800000), domain).slice(0, 8);
    } catch (e) { return []; }
  }));
  const seen = new Set(), per = {}, items = [];
  all.flat().sort((a, b) => b.ts - a.ts).forEach(x => {
    if (seen.has(x.url) || (per[x.host] || 0) >= 3 || items.length >= 20) return;
    seen.add(x.url); per[x.host] = (per[x.host] || 0) + 1; items.push(x);
  });
  return items.map(({ ts, ...rest }) => rest);
}
const FEED_Q = { world: 'top news today', sport: 'sports news today', tech: 'technology news today', business: 'business news today', entertainment: 'entertainment news today', health: 'health news today', science: 'science news today' };
const FEED_LABEL = { zw: 'Zimbabwe news', world: 'Top stories', sport: 'Sports', tech: 'Technology', business: 'Business', entertainment: 'Entertainment', health: 'Health', science: 'Science' };
app.get('/api/feed', async (req, res) => {
  const region = FEED_Q[req.query.r] ? req.query.r : 'zw';
  const ck = 'feed:' + region, hit = cget(ck, region === 'zw' ? 900000 : 10800000);
  if (hit) return res.json(hit);
  if (region === 'zw') {
    try { const items = await zimFeed(); if (items.length >= 3) { const out = { results: items, label: FEED_LABEL.zw }; cset(ck, out); return res.json(out); } } catch (e) {}
  }
  if (!GKEY && !BKEY) return res.status(503).json({ error: 'no_key' });
  try {
    const fq = FEED_Q[region] || FEED_Q.world;
    const r = GKEY ? await googleSearch('news', fq, 0) : await braveSearch('news', fq, 0, null, null);
    const out = { results: r.filter(x => x.title && x.url).slice(0, 12), label: FEED_LABEL[region] || 'Top stories' };
    cset(ck, out);
    res.json(out);
  } catch (e) {
    res.status(e.code === 'quota' ? 429 : 500).json({ error: e.code === 'quota' ? 'quota' : 'feed_failed' });
  }
});

// ---------- online AI: your AI_API_KEY first, then free public engines (see ai.js) ----------
const ai = require('./ai');
app.get('/api/ai/models', ai.modelsRoute);
app.post('/api/ai', express.json({ limit: '16kb' }), ai.route);
app.post('/api/summarize', express.json({ limit: '4kb' }), ai.summarizeRoute);
app.use(['/api/ai', '/api/summarize'], (err, req, res, next) => res.status(400).json({ error: 'Bad request.' }));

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
