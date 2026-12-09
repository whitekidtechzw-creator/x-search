/* x-search inside the Android app: team cards, league tables and stock quotes run right here in the page,
   so no server is needed. Web requests go through the phone (XSApp.httpGet), which has no CORS limits.
   sports.js and freesearch.js (wrapped by the build into sports-local.js / freesearch-local.js) provide the routes. */
(function () {
  var pend = {};
  /* the phone answers here: status code and body text */
  window.__nf = function (id, status, body) {
    var r = pend[id];
    if (r) { delete pend[id]; r(status, body); }
  };
  /* a small stand-in for fetch(url) that the phone fulfils */
  window.__nativeFetch = function (url) {
    return new Promise(function (res, rej) {
      if (!(window.XSApp && window.XSApp.httpGet)) { rej(new Error('no-native')); return; }
      var id = Math.random().toString(36).slice(2);
      var t = setTimeout(function () { delete pend[id]; rej(new Error('timeout')); }, 14000);
      pend[id] = function (status, body) {
        clearTimeout(t);
        res({
          ok: status >= 200 && status < 300, status: status,
          text: function () { return Promise.resolve(body); },
          json: function () { try { return Promise.resolve(JSON.parse(body)); } catch (e) { return Promise.reject(e); } }
        });
      };
      try { window.XSApp.httpGet(id, String(url)); } catch (e) { clearTimeout(t); delete pend[id]; rej(e); }
    });
  };
  function run(route, query) {
    var out = { code: 200, v: null };
    var res = { status: function (c) { out.code = c; return res; }, json: function (v) { out.v = v; return res; } };
    return Promise.resolve(route({ query: query }, res)).then(function () { return out; });
  }
  var ROUTES = { match: ['sports', 'matchRoute'], team: ['sports', 'teamRoute'], league: ['sports', 'leagueRoute'], stock: ['free', 'stockRoute'] };
  /* same shape as fetch(): resolves to { ok, status, json() }; returns null when this is not the app (then use the network) */
  window.XSLocal = {
    get: function (path) {
      var m = /^\/api\/(team|league|stock|match)\?(.*)$/.exec(path);
      if (!m || !(window.XSApp && window.XSApp.httpGet) || !window.__mods) return null;
      var spec = ROUTES[m[1]], mod = window.__mods[spec[0]];
      if (!mod || !mod[spec[1]]) return null;
      var q = {};
      new URLSearchParams(m[2]).forEach(function (v, k) { q[k] = v; });
      return run(mod[spec[1]], q).then(function (o) {
        return { ok: o.code >= 200 && o.code < 300, status: o.code, json: function () { return Promise.resolve(o.v); } };
      });
    }
  };
})();
