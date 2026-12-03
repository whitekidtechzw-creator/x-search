'use strict';
// Small server helpers: installable apps (Aptoide catalogue) and Bing's daily wallpaper.
async function j(url, ms = 9000) {
    const ac = new AbortController(), t = setTimeout(() => ac.abort(), ms);
    try {
        const r = await fetch(url, { signal: ac.signal, headers: { 'user-agent': 'Mozilla/5.0 (x-search)', accept: 'application/json' } });
        if (!r.ok) throw new Error('HTTP ' + r.status);
        return await r.json();
    } finally { clearTimeout(t); }
}
const memo = new Map();
const cached = (k, ttl) => { const h = memo.get(k); return h && Date.now() - h.at < ttl ? h.v : null; };
const keep = (k, v) => { if (memo.size > 300) memo.clear(); memo.set(k, { at: Date.now(), v }); return v; };
const https = u => (typeof u === 'string' ? u.replace(/^http:\/\//i, 'https://') : '');

// GET /api/apps?q=whatsapp  → apps with a direct .apk link the Android app can download and install
async function appsRoute(req, res) {
    const q = String(req.query.q || '').trim().slice(0, 60);
    if (q.length < 2) return res.json({ apps: [] });
    const n = Math.max(1, Math.min(30, parseInt(req.query.n, 10) || 6));
    const hit = cached('apps|' + n + '|' + q.toLowerCase(), 3600000);
    if (hit) return res.json(hit);
    try {
        const d = await j('https://ws75.aptoide.com/api/7/apps/search/query=' + encodeURIComponent(q) + '/limit=' + (n + 4));
        const list = (d && d.datalist && d.datalist.list) || [];
        const apps = list.map(a => {
            const f = a.file || {};
            return { name: a.name || '', pkg: a.package || '', icon: https(a.icon), size: a.size || f.filesize || 0, ver: f.vername || '', updated: a.updated || '',
                downloads: (a.stats && a.stats.downloads) || 0, rating: (a.stats && a.stats.rating && a.stats.rating.avg) || 0,
                url: https(f.path || f.path_alt), rank: String((f.malware && f.malware.rank) || 'UNKNOWN').toUpperCase(), store: (a.store && a.store.name) || '' };
        }).filter(a => a.name && a.url && a.rank !== 'CRITICAL').slice(0, n);
        res.json(keep('apps|' + n + '|' + q.toLowerCase(), { apps }));
    } catch (e) { res.status(502).json({ error: 'apps_unavailable' }); }
}

// GET /api/wallpaper → today's Bing image of the day
async function wallpaperRoute(req, res) {
    const hit = cached('wall', 10800000);
    if (hit) return res.json(hit);
    try {
        const d = await j('https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=en-US');
        const i = d && d.images && d.images[0];
        if (!i || !i.url) throw new Error('none');
        res.json(keep('wall', { img: 'https://www.bing.com' + i.url, title: i.title || '', copyright: i.copyright || '', link: i.copyrightlink || '' }));
    } catch (e) { res.status(502).json({ error: 'wallpaper_unavailable' }); }
}
module.exports = { appsRoute, wallpaperRoute };
