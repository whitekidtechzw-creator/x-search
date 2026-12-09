'use strict';
// Team cards like Google's ("Real Madrid": standing, last result with scorers, next matches, table, squad).
// Data: ESPN's public JSON (no key). It is unofficial, so every part is read defensively: if a part is missing the card just skips it.
const BASE = 'https://site.api.espn.com/apis';
const LEAGUES = ['eng.1', 'esp.1', 'ger.1', 'ita.1', 'fra.1', 'por.1', 'ned.1', 'sco.1', 'bel.1', 'tur.1', 'usa.1', 'bra.1', 'arg.1', 'mex.1', 'rsa.1'];

async function j(url, ms = 9000) {
    const ac = new AbortController(), t = setTimeout(() => ac.abort(), ms);
    try {
        const r = await fetch(url, { signal: ac.signal, headers: { 'user-agent': 'Mozilla/5.0 (x-search)', accept: 'application/json' } });
        if (!r.ok) throw new Error('HTTP ' + r.status);
        return await r.json();
    } finally { clearTimeout(t); }
}

const norm = s => String(s || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/&/g, ' and ').replace(/[^a-z0-9]+/g, ' ').trim();
const STOP = new Set(['fc', 'cf', 'afc', 'club', 'football', 'team', 'news', 'live', 'score', 'scores', 'result', 'results', 'fixture', 'fixtures', 'table', 'squad', 'matches', 'match', 'standings', 'today', 'tonight', 'latest', 'game', 'games', 'schedule', 'stats', 'players', 'lineup', 'the']);
const clean = q => norm(q).split(' ').filter(w => w && !STOP.has(w)).join(' ');
const ALIAS = { 'man utd': 'manchester united', 'man united': 'manchester united', 'man city': 'manchester city', spurs: 'tottenham hotspur', tottenham: 'tottenham hotspur',
    barca: 'barcelona', psg: 'paris saint germain', bayern: 'bayern munich', inter: 'internazionale', 'inter milan': 'internazionale', atletico: 'atletico madrid', 'atletico de madrid': 'atletico madrid',
    juve: 'juventus', gunners: 'arsenal', wolves: 'wolverhampton wanderers', 'real': 'real madrid', 'newcastle': 'newcastle united', 'west ham': 'west ham united', 'leicester': 'leicester city',
    'dortmund': 'borussia dortmund', 'bvb': 'borussia dortmund', 'leverkusen': 'bayer leverkusen', 'milan': 'ac milan', 'sporting': 'sporting cp', 'benfica': 'benfica', 'porto': 'porto', 'kaizer chiefs': 'kaizer chiefs', 'orlando pirates': 'orlando pirates',
    city: 'manchester city', united: 'manchester united', utd: 'manchester united', 'man u': 'manchester united', mancity: 'manchester city', manutd: 'manchester united',
    atleti: 'atletico madrid', pool: 'liverpool', reds: 'liverpool', toffees: 'everton', villa: 'aston villa', brighton: 'brighton and hove albion', palace: 'crystal palace',
    'real madrid': 'real madrid', madrid: 'real madrid', barcelona: 'barcelona', 'fc barcelona': 'barcelona', napoli: 'napoli', roma: 'as roma', lazio: 'lazio', ajax: 'ajax', celtic: 'celtic', rangers: 'rangers' };

let dir = null, dirAt = 0, dirP = null;
async function directory() {
    if (dir && Date.now() - dirAt < 864e5) return dir;
    if (dirP) return dirP;
    dirP = (async () => {
        const out = [];
        await Promise.all(LEAGUES.map(async (lg, idx) => {
            try {
                const d = await j(`${BASE}/site/v2/sports/soccer/${lg}/teams?limit=100`);
                const L = d && d.sports && d.sports[0] && d.sports[0].leagues && d.sports[0].leagues[0];
                for (const x of (L && L.teams) || []) {
                    const t = x.team; if (!t || !t.id) continue;
                    out.push({ id: String(t.id), league: lg, idx, leagueName: L.name || lg, name: t.displayName || '', short: t.shortDisplayName || '', nick: t.name || '', loc: t.location || '', logo: (t.logos && t.logos[0] && t.logos[0].href) || '' });
                }
            } catch { /* that league is skipped */ }
        }));
        out.sort((a, b) => a.idx - b.idx);
        if (out.length) { dir = out; dirAt = Date.now(); }
        dirP = null;
        return out;
    })();
    return dirP;
}

function find(list, raw) {
    let q = clean(raw);
    if (q.length < 3 || q.split(' ').length > 4 || /\bvs?\b/.test(norm(raw))) return null;
    q = ALIAS[q] || q;
    let m = list.filter(t => clean(t.name) === q || clean(t.short) === q);
    if (m.length) return m[0];
    m = list.filter(t => q.length >= 5 && (clean(t.nick) === q || clean(t.loc) === q));
    return m.length === 1 ? m[0] : null;
}

const scoreOf = s => (s == null ? null : typeof s === 'object' ? (s.displayValue != null ? s.displayValue : s.value != null ? s.value : null) : s);
const logoOf = t => (t && ((t.logos && t.logos[0] && t.logos[0].href) || t.logo)) || '';
function side(c) {
    const t = c.team || {};
    return { id: String(t.id || c.id || ''), name: t.displayName || t.name || '', logo: logoOf(t), score: scoreOf(c.score), winner: !!c.winner };
}
function parseEvent(e) {
    const c = e && e.competitions && e.competitions[0]; if (!c) return null;
    const comp = c.competitors || [];
    const home = comp.find(x => x.homeAway === 'home') || comp[0], away = comp.find(x => x.homeAway === 'away') || comp[1];
    if (!home || !away) return null;
    const st = (c.status && c.status.type) || (e.status && e.status.type) || {};
    const lg = (e.league && (e.league.name || e.league.shortName)) || (c.league && c.league.name) || (e.season && e.season.displayName) || '';
    return { id: String(e.id), date: e.date || c.date || '', league: lg, slug: (e.league && e.league.slug) || '', state: st.state || '', done: !!st.completed || st.state === 'post', detail: st.shortDetail || st.detail || st.description || '', home: side(home), away: side(away) };
}

function parseDetail(d, home) {
    const det = (d && d.header && d.header.competitions && d.header.competitions[0] && d.header.competitions[0].details) || (d && d.details) || [];
    const arr = det.length ? det : (d && d.keyEvents) || [];
    const out = [];
    for (const x of arr) {
        const ty = String((x.type && (x.type.text || x.type.type)) || x.text || '').toLowerCase();
        let kind = null;
        if (x.redCard || /red card/.test(ty)) kind = 'red';
        else if (x.ownGoal || /own goal/.test(ty)) kind = 'og';
        else if (x.penaltyKick || /penalty.*(scored|goal)/.test(ty)) kind = 'pen';
        else if (x.scoringPlay || /^goal/.test(ty)) kind = 'goal';
        if (!kind) continue;
        const a = (x.athletesInvolved && x.athletesInvolved[0]) || (x.participants && x.participants[0] && x.participants[0].athlete) || {};
        out.push({ kind, player: a.displayName || a.shortName || '', min: (x.clock && x.clock.displayValue) || '', home: String((x.team && x.team.id) || '') === home });
    }
    return out;
}

const stat = (e, n) => { const s = (e.stats || []).find(x => x.name === n); return s ? (s.value != null ? s.value : s.displayValue) : null; };
function parseTable(d) {
    const ch = d && (d.children && d.children[0]) || d;
    const ents = (ch && ch.standings && ch.standings.entries) || [];
    return ents.map(e => ({ id: String((e.team && e.team.id) || ''), name: (e.team && (e.team.displayName || e.team.name)) || '', logo: logoOf(e.team),
        rank: stat(e, 'rank'), gf: stat(e, 'pointsFor'), ga: stat(e, 'pointsAgainst'), p: stat(e, 'gamesPlayed'), w: stat(e, 'wins'), d: stat(e, 'ties'), l: stat(e, 'losses'), gd: stat(e, 'pointDifferential'), pts: stat(e, 'points') }))
        .filter(r => r.name).sort((a, b) => (a.rank || 99) - (b.rank || 99));
}
function parseSquad(d) {
    let a = (d && d.athletes) || [];
    if (a.length && a[0] && Array.isArray(a[0].items)) a = a.flatMap(g => g.items);
    return a.map(p => ({ name: p.displayName || p.fullName || '', num: p.jersey || '', pos: (p.position && (p.position.abbreviation || p.position.displayName)) || '', age: p.age || '', pic: (p.headshot && p.headshot.href) || '' })).filter(p => p.name);
}

const cache = new Map();
async function teamData(t) {
    const hit = cache.get(t.id);
    if (hit && Date.now() - hit.at < 300000) return hit.v;
    const get = u => j(u).catch(() => null);
    const [sched, fix, info, stand, roster] = await Promise.all([
        get(`${BASE}/site/v2/sports/soccer/all/teams/${t.id}/schedule`),
        get(`${BASE}/site/v2/sports/soccer/all/teams/${t.id}/schedule?fixture=true`),
        get(`${BASE}/site/v2/sports/soccer/${t.league}/teams/${t.id}`),
        get(`${BASE}/v2/sports/soccer/${t.league}/standings`),
        get(`${BASE}/site/v2/sports/soccer/${t.league}/teams/${t.id}/roster`)
    ]);
    const ev = d => ((d && d.events) || []).map(parseEvent).filter(Boolean);
    const past = ev(sched).filter(e => e.done).sort((a, b) => (a.date < b.date ? 1 : -1));
    const next = ev(fix).filter(e => !e.done).sort((a, b) => (a.date < b.date ? -1 : 1));
    const live = ev(sched).concat(ev(fix)).find(e => e.state === 'in') || null;
    let detail = null;
    const lastE = live || past[0];
    if (lastE) {
        for (const slug of ['all', t.league]) {
            const s = await get(`${BASE}/site/v2/sports/soccer/${slug}/summary?event=${lastE.id}`);
            if (!s) continue;
            const goals = parseDetail(s, lastE.home.id);
            const v = s.videos && s.videos[0];
            detail = { events: goals, video: v ? { title: v.headline || v.description || '', url: (v.links && v.links.web && v.links.web.href) || '', thumb: v.thumbnail || '' } : null };
            if (goals.length || detail.video) break;
        }
    }
    const v = {
        team: { id: t.id, name: t.name, logo: t.logo, league: t.leagueName, standing: (info && info.team && info.team.standingSummary) || '' },
        live, last: past.slice(0, 6), next: next.slice(0, 5), detail, table: parseTable(stand), squad: parseSquad(roster)
    };
    if (cache.size > 200) cache.clear();
    cache.set(t.id, { at: Date.now(), v });
    return v;
}

async function teamRoute(req, res) {
    const q = String(req.query.q || '').slice(0, 80);
    try {
        const list = await directory();
        const t = find(list, q);
        if (!t) return res.json({ team: null });
        const v = await teamData(t);
        if (!v.last.length && !v.next.length && !v.table.length) return res.json({ team: null });
        res.json(v);
    } catch (e) { res.status(502).json({ error: 'sports_unavailable' }); }
}


// ---- league tables: "laliga table", "premier league standings" ... ----
const LEAGUE_ALIASES = [
    [/^(la liga|laliga|spanish league|spain league)$/, 'esp.1', 'LaLiga'],
    [/^(premier league|epl|english premier league|english league|bpl|prem)$/, 'eng.1', 'Premier League'],
    [/^(serie a|italian league|italy league)$/, 'ita.1', 'Serie A'],
    [/^(bundesliga|german league)$/, 'ger.1', 'Bundesliga'],
    [/^(ligue 1|ligue1|french league)$/, 'fra.1', 'Ligue 1'],
    [/^(mls|major league soccer)$/, 'usa.1', 'MLS'],
    [/^(eredivisie|dutch league)$/, 'ned.1', 'Eredivisie'],
    [/^(primeira liga|portuguese league|liga portugal)$/, 'por.1', 'Primeira Liga'],
    [/^(psl|premiership|betway premiership|dstv premiership|south african league)$/, 'rsa.1', 'Betway Premiership'],
    [/^(brasileirao|brazilian league)$/, 'bra.1', 'Brasileirão']
];
const lcache = new Map();
async function leagueRoute(req, res) {
    const q = norm(req.query.q || '').replace(/\b(league table|table|standings|log|position|positions|ranking|rankings|points|current|latest|season)\b/g, ' ').replace(/\s+/g, ' ').trim();
    const hit = LEAGUE_ALIASES.find(a => a[0].test(q));
    if (!hit) return res.json({ league: null });
    const [, code, name] = hit;
    try {
        const c = lcache.get(code);
        if (c && Date.now() - c.at < 300000) return res.json(c.v);
        const d = await j(`${BASE}/v2/sports/soccer/${code}/standings`);
        const table = parseTable(d);
        const v = { league: name, table };
        if (table.length) { lcache.set(code, { at: Date.now(), v }); }
        res.json(v);
    } catch (e) { res.status(502).json({ error: 'sports_unavailable' }); }
}

// ---- "Barca vs City": the most recent meeting (or live / next one) shown like Google: Full-time, score, scorers ----
const VS_NOISE = /\b(live|score|scores|result|results|match|game|fixture|fixtures|today|tonight|last|latest|full\s*time|ft|highlights|prediction|predictions|h2h|head\s*to\s*head|lineup|lineups|stats|time|when|who|won)\b/gi;
function splitVs(raw) {
    const s = String(raw || '').replace(VS_NOISE, ' ').replace(/\s+/g, ' ').trim();
    const m = s.match(/^(.+?)\s+(?:vs\.?|v\.?|versus|against)\s+(.+)$/i);
    if (!m) return null;
    const a = m[1].trim(), b = m[2].trim();
    if (!a || !b || a.split(' ').length > 3 || b.split(' ').length > 3) return null;
    return [a, b];
}
// looser than find(): "city", "barca", "real" and "man utd" all work, and the biggest leagues win ties
function findLoose(list, raw) {
    let q = clean(raw);
    if (q.length < 3 && !ALIAS[q]) return null;
    q = ALIAS[q] || q;
    let best = null, bs = 0;
    for (const t of list) {
        const n = clean(t.name), sh = clean(t.short), ni = clean(t.nick), lo = clean(t.loc);
        let sc = 0;
        if (n === q || sh === q) sc = 5;
        else if (q.length >= 4 && (ni === q || lo === q)) sc = 3;
        else if (q.length >= 4 && (' ' + n + ' ').includes(' ' + q + ' ')) sc = 2;
        else if (q.length >= 4 && n.startsWith(q)) sc = 1;
        if (sc > bs) { bs = sc; best = t; }
    }
    return best;
}

const mcache = new Map();
const seasonNow = () => { const d = new Date(); return d.getMonth() >= 6 ? d.getFullYear() : d.getFullYear() - 1; };
async function matchData(a, b, fresh) {
    const key = a.id + '-' + b.id;
    const hit = mcache.get(key);
    if (!fresh && hit && Date.now() - hit.at < (hit.live ? 25000 : 120000)) return hit.v;
    const get = u => j(u).catch(() => null);
    const Y = seasonNow(), sch = `${BASE}/site/v2/sports/soccer/all/teams/${a.id}/schedule`;
    const [s0, s1, s2, fx, sb] = await Promise.all([
        get(sch), get(sch + '?season=' + Y), get(sch + '?season=' + (Y - 1)), get(sch + '?fixture=true'),
        get(`${BASE}/site/v2/sports/soccer/all/teams/${b.id}/schedule`)
    ]);
    const ev = d => ((d && d.events) || []).map(parseEvent).filter(Boolean);
    const seen = new Set(), all = [];
    for (const e of [].concat(ev(s0), ev(s1), ev(s2), ev(fx))) if (!seen.has(e.id)) { seen.add(e.id); all.push(e); }
    const vs = all.filter(e => (e.home.id === a.id && e.away.id === b.id) || (e.home.id === b.id && e.away.id === a.id));
    const past = vs.filter(e => e.done).sort((x, y) => (x.date < y.date ? 1 : -1));
    const live = vs.find(e => e.state === 'in') || null;
    const next = vs.filter(e => !e.done && e.state !== 'in').sort((x, y) => (x.date < y.date ? -1 : 1))[0] || null;
    // today's game that has not started yet is shown first, like Google; otherwise the last full-time result
    const soon = next && (new Date(next.date) - Date.now() < 36e5 * 36) ? next : null;
    const main = live || soon || past[0] || next || null;
    let detail = null;
    if (main && (main.done || main.state === 'in')) {
        for (const slug of ['all', main.slug || a.league, a.league]) {
            const s = await get(`${BASE}/site/v2/sports/soccer/${slug}/summary?event=${main.id}`);
            if (!s) continue;
            const goals = parseDetail(s, main.home.id);
            const v = s.videos && s.videos[0];
            detail = { events: goals, video: v ? { title: v.headline || v.description || '', url: (v.links && v.links.web && v.links.web.href) || '', thumb: v.thumbnail || '' } : null };
            if (goals.length || detail.video) break;
        }
    }
    const lastOf = d => ev(d).filter(e => e.done).sort((x, y) => (x.date < y.date ? 1 : -1))[0] || null;
    const v = {
        teams: [{ id: a.id, name: a.name, logo: a.logo }, { id: b.id, name: b.name, logo: b.logo }],
        main, isLive: !!live, isNext: !!main && !main.done && main.state !== 'in', detail,
        h2h: past.filter(e => !main || e.id !== main.id).slice(0, 5),
        next: main && main !== next ? next : null,
        fallback: main ? [] : [lastOf(s0) || lastOf(s1), lastOf(sb)].filter(Boolean),
        at: Date.now()
    };
    if (mcache.size > 200) mcache.clear();
    mcache.set(key, { at: Date.now(), live: !!live, v });
    return v;
}

async function matchRoute(req, res) {
    const q = String(req.query.q || '').slice(0, 100);
    const sp = splitVs(q);
    if (!sp) return res.json({ match: null });
    try {
        const list = await directory();
        const a = findLoose(list, sp[0]), b = findLoose(list, sp[1]);
        if (!a || !b || a.id === b.id) return res.json({ match: null });
        const v = await matchData(a, b, !!req.query.fresh);
        if (!v.main && !v.fallback.length) return res.json({ match: null });
        res.json({ match: v });
    } catch (e) { res.status(502).json({ error: 'sports_unavailable' }); }
}

module.exports = { matchRoute, splitVs, findLoose, leagueRoute, teamRoute, find, parseEvent, parseDetail, parseTable, parseSquad, clean };
