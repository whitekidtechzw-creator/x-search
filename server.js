// x-search server v2
// Serves the site and proxies Brave Search (web, images, news, videos) + free autocomplete.
// Run:  BRAVE_API_KEY=your_key node server.js
const express = require('express');
const path = require('path');
const app = express();
const KEY = process.env.BRAVE_API_KEY || '';

app.disable('x-powered-by');
app.set('trust proxy', 1);
app.use((req, res, next) => {
  res.set({ 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'strict-origin-when-cross-origin' });
  next();
});

// Only these files are public (the old express.static exposed server.js itself).
const send = f => (req, res) => res.sendFile(path.join(__dirname, f));
app.get('/', send('x-search.html'));
app.get('/manifest.webmanifest', send('manifest.webmanifest'));
app.get('/sw.js', (req, res) => { res.set('Service-Worker-Allowed', '/'); res.sendFile(path.join(__dirname, 'sw.js')); });
app.get('/icon.svg', send('icon.svg'));

// tiny per-IP rate limit (60 req / min) and 5-minute cache
const hits = new Map();
app.use('/api', (req, res, next) => {
  const now = Date.now(), k = req.ip, e = hits.get(k);
  if (!e || now - e.t > 60000) hits.set(k, { t: now, n: 1 });
  else if (++e.n > 60) return res.status(429).json({ error: 'slow_down' });
  if (hits.size > 5000) hits.clear();
  next();
});
const cache = new Map();
const cget = k => { const c = cache.get(k); return c && Date.now() - c.t < 300000 ? c.v : null; };
const cset = (k, v) => { if (cache.size > 500) cache.clear(); cache.set(k, { t: Date.now(), v }); };

const EP = { web: 'web/search', images: 'images/search', news: 'news/search', videos: 'videos/search' };
const num = v => { v = parseFloat(v); return isFinite(v) ? v : null; };

function norm(type, x) {
  const mu = x.meta_url || {};
  const o = {
    title: x.title || '', url: x.url || '', desc: x.description || '',
    thumb: (x.thumbnail && x.thumbnail.src) || '', host: mu.hostname || '', fav: mu.favicon || '', age: x.age || ''
  };
  if (type === 'images') {
    o.img = (x.properties && x.properties.url) || o.thumb;
    o.source = x.source || '';
    o.w = x.properties && x.properties.width; o.h = x.properties && x.properties.height;
  }
  if (type === 'videos') o.dur = (x.video && x.video.duration) || '';
  return o;
}

app.get('/api/search', async (req, res) => {
  if (!KEY) return res.status(503).json({ error: 'no_key' });
  const type = EP[req.query.type] ? req.query.type : 'web';
  const q = String(req.query.q || '').trim().slice(0, 300);
  if (!q) return res.json({ results: [] });
  const offset = Math.min(9, Math.max(0, parseInt(req.query.offset) || 0));
  const lat = num(req.query.lat), lon = num(req.query.lon);
  const ck = [type, q, offset, lat, lon].join('|');
  const hit = cget(ck);
  if (hit) return res.json(hit);

  const p = new URLSearchParams({ q, count: type === 'images' ? '60' : '15', safesearch: 'moderate' });
  if (type !== 'images') p.set('offset', String(offset));
  const headers = { Accept: 'application/json', 'X-Subscription-Token': KEY };
  if (lat !== null && lon !== null) { headers['X-Loc-Lat'] = String(lat); headers['X-Loc-Long'] = String(lon); }
  try {
    const r = await fetch('https://api.search.brave.com/res/v1/' + EP[type] + '?' + p, { headers });
    if (!r.ok) return res.status(502).json({ error: 'upstream_' + r.status });
    const j = await r.json();
    const raw = type === 'web' ? ((j.web && j.web.results) || []) : (j.results || []);
    const out = { results: raw.map(x => norm(type, x)) };
    cset(ck, out);
    res.json(out);
  } catch (e) {
    res.status(500).json({ error: 'search_failed' });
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

app.listen(process.env.PORT || 3000, () => console.log('x-search running' + (KEY ? '' : ' (no BRAVE_API_KEY set, live results off)')));
