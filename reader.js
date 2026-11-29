'use strict';
// Safe page reader for "Summarize this page": fetches a public web page and returns its readable text.
// SSRF protection: only http(s) on ports 80/443, every connection is checked at connect time (so DNS tricks can't
// reach localhost / private networks / cloud metadata), redirects are re-checked, size and time are capped.
const http = require('http'), https = require('https'), dns = require('dns'), net = require('net');

function privateIp(ip) {
    if (net.isIPv6(ip)) {
        const l = ip.toLowerCase();
        const m = l.match(/^::ffff:(\d+\.\d+\.\d+\.\d+)$/);
        if (m) return privateIp(m[1]);
        return l === '::1' || l === '::' || /^f[cd]/.test(l) || /^fe[89ab]/.test(l) || l.startsWith('ff');
    }
    const p = ip.split('.').map(Number);
    if (p.length !== 4 || p.some(n => !(n >= 0 && n <= 255))) return true;
    const [a, b] = p;
    return a === 0 || a === 10 || a === 127 || a >= 224 || (a === 100 && b >= 64 && b <= 127) || (a === 169 && b === 254) ||
        (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) || (a === 192 && b === 0) || (a === 198 && (b === 18 || b === 19));
}

function safeLookup(host, opts, cb) {
    if (typeof opts === 'function') { cb = opts; opts = {}; }
    dns.lookup(host, { all: true }, (err, list) => {
        if (err) return cb(err);
        const ok = (list || []).filter(a => !privateIp(a.address));
        if (!ok.length || ok.length !== list.length) return cb(Object.assign(new Error('blocked address'), { code: 'blocked' }));
        if (opts && opts.all) return cb(null, ok);
        cb(null, ok[0].address, ok[0].family);
    });
}

function fetchOnce(u, timeout) {
    return new Promise((resolve, reject) => {
        const lib = u.protocol === 'https:' ? https : http;
        const req = lib.get(u, {
            lookup: safeLookup, timeout,
            headers: { 'user-agent': 'Mozilla/5.0 (compatible; x-search-reader)', accept: 'text/html,text/plain;q=0.9,*/*;q=0.1', 'accept-language': 'en' }
        }, res => {
            const loc = res.headers.location;
            if (res.statusCode >= 300 && res.statusCode < 400 && loc) { res.resume(); return resolve({ redirect: new URL(loc, u).toString() }); }
            if (res.statusCode !== 200) { res.resume(); return reject(Object.assign(new Error('HTTP ' + res.statusCode), { code: 'http' })); }
            const type = String(res.headers['content-type'] || '').toLowerCase();
            if (!/text\/html|text\/plain|application\/xhtml/.test(type)) { res.resume(); return reject(Object.assign(new Error('not a web page'), { code: 'type' })); }
            const chunks = []; let n = 0;
            res.on('data', c => { n += c.length; if (n > 1500000) { req.destroy(Object.assign(new Error('too big'), { code: 'big' })); return; } chunks.push(c); });
            res.on('end', () => resolve({ html: Buffer.concat(chunks).toString('utf8'), plain: /text\/plain/.test(type) }));
            res.on('error', reject);
        });
        req.on('timeout', () => req.destroy(Object.assign(new Error('timeout'), { code: 'timeout' })));
        req.on('error', reject);
    });
}

const ENT = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', ndash: '-', mdash: '-', hellip: '...', rsquo: "'", lsquo: "'", rdquo: '"', ldquo: '"' };
const decode = s => s.replace(/&(#x?[0-9a-f]+|[a-z]+);/gi, (m, e) => {
    if (e[0] === '#') { const c = e[1].toLowerCase() === 'x' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10); return c > 0 && c < 0x10ffff ? String.fromCodePoint(c) : ' '; }
    return ENT[e.toLowerCase()] ?? ' ';
});

function extract(html, plain) {
    if (plain) return { title: '', text: html.replace(/\s+/g, ' ').trim() };
    const t = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
    let b = html.replace(/<!--[\s\S]*?-->/g, ' ').replace(/<(script|style|noscript|svg|iframe|form|nav|footer|header|aside)\b[\s\S]*?<\/\1>/gi, ' ');
    const main = b.match(/<article\b[\s\S]*?<\/article>/i) || b.match(/<main\b[\s\S]*?<\/main>/i);
    if (main && main[0].length > 800) b = main[0];
    b = b.replace(/<\/(p|div|li|h[1-6]|tr|br|section)>|<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, ' ');
    const text = decode(b).split('\n').map(l => l.replace(/\s+/g, ' ').trim()).filter(l => l.length > 25).join('\n');
    return { title: t ? decode(t[1]).replace(/\s+/g, ' ').trim().slice(0, 200) : '', text };
}

async function readPage(raw) {
    let u;
    try { u = new URL(String(raw).trim()); } catch { throw Object.assign(new Error('bad url'), { code: 'url' }); }
    for (let i = 0; i < 4; i++) {
        if (!/^https?:$/.test(u.protocol) || u.username || u.password || (u.port && u.port !== '80' && u.port !== '443'))
            throw Object.assign(new Error('blocked url'), { code: 'blocked' });
        if (net.isIP(u.hostname.replace(/^\[|\]$/g, '')) && privateIp(u.hostname.replace(/^\[|\]$/g, ''))) throw Object.assign(new Error('blocked address'), { code: 'blocked' });
        const r = await fetchOnce(u, 10000);
        if (r.redirect) { u = new URL(r.redirect); continue; }
        const { title, text } = extract(r.html, r.plain);
        if (text.length < 80) throw Object.assign(new Error('no readable text'), { code: 'empty' });
        return { url: u.toString(), host: u.hostname.replace(/^www\./, ''), title, text: text.slice(0, 3500), chars: text.length };
    }
    throw Object.assign(new Error('too many redirects'), { code: 'redirect' });
}

module.exports = { readPage, privateIp, extract };
