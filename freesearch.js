// Keyless search sources: YouTube videos, DuckDuckGo web/news, Wikimedia images.
// Used by server.js first for videos, and as a fallback for everything when no API key is set or a quota is hit.
const UA = 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36';
const favOf = h => h ? 'https://www.google.com/s2/favicons?domain=' + encodeURIComponent(h) + '&sz=64' : '';
const clean = s => String(s || '').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#x27;|&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/\s+/g, ' ').trim();

// ---------- YouTube ----------
function ytNorm(id, o) {
  return { id, title: o.title || '', url: 'https://www.youtube.com/watch?v=' + id, desc: o.desc || '',
    thumb: 'https://i.ytimg.com/vi/' + id + '/hqdefault.jpg', host: 'youtube.com', fav: favOf('youtube.com'),
    age: o.age || '', dur: o.dur || '', channel: o.channel || '', views: o.views || '' };
}
function ytFromData(data) {
  const out = [], seen = new Set();
  (function walk(n, d) {
    if (!n || typeof n !== 'object' || d > 40) return;
    if (Array.isArray(n)) { for (const x of n) walk(x, d + 1); return; }
    const v = n.videoRenderer;
    if (v && /^[\w-]{11}$/.test(v.videoId || '') && !seen.has(v.videoId)) {
      seen.add(v.videoId);
      const t = x => x && (x.simpleText || (x.runs || []).map(r => r.text).join('')) || '';
      const sn = (v.detailedMetadataSnippets && v.detailedMetadataSnippets[0] && v.detailedMetadataSnippets[0].snippetText) || v.descriptionSnippet;
      out.push(ytNorm(v.videoId, { title: t(v.title), desc: t(sn), age: t(v.publishedTimeText), dur: t(v.lengthText),
        channel: t(v.ownerText) || t(v.longBylineText), views: t(v.shortViewCountText) || t(v.viewCountText) }));
      return;
    }
    for (const k in n) walk(n[k], d + 1);
  })(data, 0);
  return out;
}
function ytParseHtml(html) {
  const m = /ytInitialData\s*=\s*(\{[\s\S]*?\});\s*<\/script>/.exec(html) || /ytInitialData"\]\s*=\s*(\{[\s\S]*?\});\s*<\/script>/.exec(html);
  if (!m) return [];
  try { return ytFromData(JSON.parse(m[1])); } catch (e) { return []; }
}
const fmtDur = s => { s = +s || 0; const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = s % 60; return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(x).padStart(2, '0'); };
async function ytAlt(q) {
  // public Piped / Invidious mirrors, only used if YouTube's own page can't be read
  const hosts = ['https://pipedapi.kavin.rocks', 'https://pipedapi.adminforge.de', 'https://api.piped.private.coffee'];
  for (const b of hosts) {
    try {
      const r = await fetch(b + '/search?filter=videos&q=' + encodeURIComponent(q), { signal: AbortSignal.timeout(5000), headers: { 'User-Agent': UA } });
      if (!r.ok) continue;
      const j = await r.json();
      const l = (j.items || []).map(x => { const id = (/[?&]v=([\w-]{11})/.exec(x.url || '') || [])[1]; return id ? ytNorm(id, { title: x.title, desc: x.shortDescription, age: x.uploadedDate || '', dur: x.duration > 0 ? fmtDur(x.duration) : '', channel: x.uploaderName, views: x.views > 0 ? Intl.NumberFormat('en', { notation: 'compact' }).format(x.views) + ' views' : '' }) : null; }).filter(Boolean);
      if (l.length) return l;
    } catch (e) {}
  }
  return [];
}
async function youtube(q) {
  try {
    const r = await fetch('https://www.youtube.com/results?hl=en&gl=US&sp=EgIQAQ%253D%253D&search_query=' + encodeURIComponent(q), {
      signal: AbortSignal.timeout(8000),
      headers: { 'User-Agent': UA, 'Accept-Language': 'en-US,en;q=0.9', Cookie: 'CONSENT=YES+1; SOCS=CAI' } });
    if (r.ok) { const l = ytParseHtml(await r.text()); if (l.length) return l; }
  } catch (e) {}
  return ytAlt(q);
}

// ---------- DuckDuckGo (web + news fallback) ----------
function ddgParse(html) {
  const out = [];
  const blocks = html.split(/<div[^>]+class="[^"]*\bresult\b[^"]*"/).slice(1);
  for (const b of blocks) {
    const a = /<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/.exec(b);
    if (!a) continue;
    let u = a[1].replace(/&amp;/g, '&');
    const mm = /[?&]uddg=([^&]+)/.exec(u);
    if (mm) { try { u = decodeURIComponent(mm[1]); } catch (e) { continue; } }
    if (u.startsWith('//')) u = 'https:' + u;
    if (!/^https:\/\//i.test(u) || /duckduckgo\.com\/y\.js/.test(u)) continue;
    const sn = /<a[^>]+class="result__snippet"[^>]*>([\s\S]*?)<\/a>/.exec(b);
    let host = ''; try { host = new URL(u).hostname.replace(/^www\./, ''); } catch (e) { continue; }
    out.push({ title: clean(a[2]), url: u, desc: sn ? clean(sn[1]) : '', thumb: '', host, fav: favOf(host), age: '', dur: '' });
  }
  return out;
}
async function ddg(q, page, news, safe) {
  const p = new URLSearchParams({ q: news ? q + ' news' : q, kl: 'wt-wt', kp: safe ? '1' : '-2' });
  if (page) p.set('s', String(page * 30)), p.set('dc', String(page * 30 + 1));
  const r = await fetch('https://html.duckduckgo.com/html/', { method: 'POST', signal: AbortSignal.timeout(8000),
    headers: { 'User-Agent': UA, 'Content-Type': 'application/x-www-form-urlencoded', 'Accept-Language': 'en-US,en;q=0.9' }, body: p });
  if (!r.ok) throw new Error('ddg_' + r.status);
  return ddgParse(await r.text());
}

// ---------- Wikimedia Commons (image fallback) ----------
async function commonsImages(q) {
  const p = new URLSearchParams({ action: 'query', generator: 'search', gsrnamespace: '6', gsrlimit: '40', gsrsearch: q + ' filetype:bitmap', prop: 'imageinfo', iiprop: 'url|size', iiurlwidth: '400', format: 'json', origin: '*' });
  const r = await fetch('https://commons.wikimedia.org/w/api.php?' + p, { signal: AbortSignal.timeout(8000), headers: { 'User-Agent': 'x-search/1.0' } });
  if (!r.ok) return [];
  const j = await r.json();
  return Object.values((j.query && j.query.pages) || {}).sort((a, b) => a.index - b.index).map(pg => {
    const i = pg.imageinfo && pg.imageinfo[0]; if (!i) return null;
    return { title: String(pg.title || '').replace(/^File:/, '').replace(/\.\w+$/, ''), url: i.descriptionurl || i.url, desc: '', thumb: i.thumburl || i.url, img: i.url,
      host: 'commons.wikimedia.org', fav: favOf('commons.wikimedia.org'), age: '', source: 'Wikimedia Commons', w: i.width, h: i.height };
  }).filter(Boolean);
}

// ---------- Stock quotes (Stooq daily CSV, no key) ----------
function parseStooq(csv) {
  const rows = String(csv).trim().split(/\r?\n/).slice(1).map(l => l.split(',')).filter(c => c.length >= 5 && /^\d{4}-\d\d-\d\d$/.test(c[0]) && isFinite(+c[4]))
    .map(c => ({ d: c[0], o: +c[1], h: +c[2], l: +c[3], c: +c[4], v: +c[5] || 0 }));
  if (rows.length < 1) return null;
  const last = rows[rows.length - 1], prev = rows[rows.length - 2] || last;
  return { date: last.d, close: last.c, open: last.o, high: last.h, low: last.l, volume: last.v, prev: prev.c,
    change: +(last.c - prev.c).toFixed(4), pct: prev.c ? +((last.c - prev.c) / prev.c * 100).toFixed(2) : 0, series: rows.slice(-30).map(r => r.c) };
}
const stockCache = new Map();
async function stockRoute(req, res) {
  const raw = String(req.query.s || '').toLowerCase().replace(/[^a-z0-9.^_-]/g, '').slice(0, 12);
  if (!raw) return res.status(400).json({ error: 'bad_symbol' });
  const hit = stockCache.get(raw);
  if (hit && Date.now() - hit.t < 300000) return res.json(hit.v);
  const tries = raw.includes('.') ? [raw] : [raw + '.us', raw];
  const d2 = new Date(), d1 = new Date(Date.now() - 60 * 864e5), f = d => d.toISOString().slice(0, 10).replace(/-/g, '');
  for (const sym of tries) {
    try {
      const r = await fetch('https://stooq.com/q/d/l/?s=' + encodeURIComponent(sym) + '&i=d&d1=' + f(d1) + '&d2=' + f(d2), { signal: AbortSignal.timeout(7000), headers: { 'User-Agent': UA } });
      if (!r.ok) continue;
      const p = parseStooq(await r.text());
      if (p) { const v = Object.assign({ symbol: sym.replace(/\.us$/, '').toUpperCase(), market: /\.us$/.test(sym) ? 'US' : sym.split('.')[1] ? sym.split('.')[1].toUpperCase() : '' }, p); if (stockCache.size > 300) stockCache.clear(); stockCache.set(raw, { t: Date.now(), v }); return res.json(v); }
    } catch (e) {}
  }
  res.status(404).json({ error: 'not_found' });
}


// ---------- more keyless web sources (so one blocked engine never means "Couldn't load results") ----------
function hostOfUrl(u) { try { return new URL(u).hostname.replace(/^www\./, ''); } catch (e) { return ''; } }
function mk(title, u, desc) { const host = hostOfUrl(u); return { title: clean(title), url: u, desc: clean(desc), thumb: '', host, fav: favOf(host), age: '', dur: '' }; }
function bingParse(html) {
  const out = [];
  for (const b of html.split(/<li class="b_algo[^"]*"/).slice(1)) {
    const a = /<h2[^>]*>\s*<a[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/.exec(b); if (!a) continue;
    let u = a[1].replace(/&amp;/g, '&');
    const m = /[?&]u=a1([^&]+)/.exec(u);
    if (m) { try { u = Buffer.from(m[1], 'base64url').toString('utf8'); } catch (e) { continue; } }
    if (!/^https:\/\//i.test(u)) continue;
    const sn = /<p[^>]*>([\s\S]*?)<\/p>/.exec(b);
    out.push(mk(a[2], u, sn ? sn[1] : ''));
  }
  return out;
}
async function bing(q, page, news) {
  const r = await fetch('https://www.bing.com/search?setlang=en&cc=us&first=' + (page * 10 + 1) + '&q=' + encodeURIComponent(news ? q + ' news' : q), { signal: AbortSignal.timeout(8000), headers: { 'User-Agent': UA, 'Accept-Language': 'en-US,en;q=0.9' } });
  if (!r.ok) throw new Error('bing_' + r.status);
  return bingParse(await r.text());
}
function mojeekParse(html) {
  const out = [];
  for (const b of html.split(/<li[\s>]/).slice(1)) {
    const a = /<a[^>]*class="[^"]*\btitle\b[^"]*"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/.exec(b) || /<a[^>]*href="([^"]+)"[^>]*class="[^"]*\btitle\b[^"]*"[^>]*>([\s\S]*?)<\/a>/.exec(b);
    if (!a) continue;
    const u = a[1].replace(/&amp;/g, '&'); if (!/^https:\/\//i.test(u)) continue;
    const sn = /<p class="s"[^>]*>([\s\S]*?)<\/p>/.exec(b);
    out.push(mk(a[2], u, sn ? sn[1] : ''));
  }
  return out;
}
async function mojeek(q, page, news) {
  const r = await fetch('https://www.mojeek.com/search?q=' + encodeURIComponent(news ? q + ' news' : q) + (page ? '&s=' + (page * 10 + 1) : ''), { signal: AbortSignal.timeout(8000), headers: { 'User-Agent': UA } });
  if (!r.ok) throw new Error('mojeek_' + r.status);
  return mojeekParse(await r.text());
}
function ddgLiteParse(html) {
  const out = [], re = /<a\s([^>]*class=['"]result-link['"][^>]*)>([\s\S]*?)<\/a>/g; let m;
  while ((m = re.exec(html))) {
    let u = ((/href=['"]([^'"]+)['"]/.exec(m[1]) || [])[1] || '').replace(/&amp;/g, '&');
    const mm = /[?&]uddg=([^&]+)/.exec(u); if (mm) { try { u = decodeURIComponent(mm[1]); } catch (e) { continue; } }
    if (u.startsWith('//')) u = 'https:' + u;
    if (!/^https:\/\//i.test(u)) continue;
    const sn = /<td[^>]*class=['"]result-snippet['"][^>]*>([\s\S]*?)<\/td>/.exec(html.slice(m.index + m[0].length, m.index + m[0].length + 1500));
    out.push(mk(m[2], u, sn ? sn[1] : ''));
  }
  return out;
}
async function ddgLite(q, page, news) {
  const p = new URLSearchParams({ q: news ? q + ' news' : q, kl: 'wt-wt' });
  const r = await fetch('https://lite.duckduckgo.com/lite/', { method: 'POST', signal: AbortSignal.timeout(8000), headers: { 'User-Agent': UA, 'Content-Type': 'application/x-www-form-urlencoded' }, body: p });
  if (!r.ok) throw new Error('lite_' + r.status);
  return ddgLiteParse(await r.text());
}
async function wikiWeb(q) {
  const r = await fetch('https://en.wikipedia.org/w/api.php?action=query&list=search&srlimit=10&format=json&srsearch=' + encodeURIComponent(q), { signal: AbortSignal.timeout(7000), headers: { 'User-Agent': 'x-search/1.0' } });
  if (!r.ok) return [];
  const j = await r.json();
  return ((j.query && j.query.search) || []).map(x => mk(x.title + ' - Wikipedia', 'https://en.wikipedia.org/wiki/' + encodeURIComponent(String(x.title).replace(/ /g, '_')), x.snippet));
}
async function bingImages(q, page) {
  const r = await fetch('https://www.bing.com/images/async?q=' + encodeURIComponent(q) + '&first=' + (page * 35 + 1) + '&count=35&mmasync=1&setlang=en', { signal: AbortSignal.timeout(8000), headers: { 'User-Agent': UA } });
  if (!r.ok) return [];
  const html = await r.text(), out = [], re = /\sm="(\{[^"]+\})"/g; let m;
  while ((m = re.exec(html))) {
    try {
      const j = JSON.parse(m[1].replace(/&quot;/g, '"').replace(/&amp;/g, '&'));
      if (!/^https:\/\//.test(j.murl || '')) continue;
      const host = hostOfUrl(j.purl || j.murl);
      out.push({ title: clean(j.t || ''), url: j.purl || j.murl, desc: '', thumb: j.turl || j.murl, img: j.murl, host, fav: favOf(host), age: '', source: host });
    } catch (e) {}
  }
  return out;
}
// runs the sources side by side and returns the first one that gives results ([] if none do)
function firstGood(fns) {
  return new Promise(res => {
    let left = fns.length; if (!left) return res([]);
    const miss = () => { if (--left === 0) res([]); };
    fns.forEach(f => Promise.resolve().then(f).then(r => { if (r && r.length) res(r); else miss(); }, miss));
  });
}
async function webAny(q, page, news, safe) {
  const r = await firstGood([() => ddg(q, page, news, safe), () => bing(q, page, news), () => mojeek(q, page, news), () => ddgLite(q, page, news)]);
  if (r.length || page) return r;
  return wikiWeb(q).catch(() => []);
}

module.exports = { webAny, bingImages, bing, mojeek, ddgLite, wikiWeb, bingParse, mojeekParse, ddgLiteParse, firstGood, stockRoute, parseStooq, youtube, ddg, commonsImages, ytParseHtml, ytFromData, ddgParse };
