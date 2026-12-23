// Stands in for node-webkit and the Steam plugin. Loaded before any of the game's own scripts.
(function () {
  'use strict';
  var B = window.TRBridge, ROOT = '/game';
  // The game and mods are offline, and older WebViews ignore the CSP webrtc rule.
  delete window.RTCPeerConnection; delete window.webkitRTCPeerConnection;

  // Saves live in files: WebView's own localStorage is too small for this game.
  // Android's bridge turns a Java null into undefined, so always test bridge strings with == null.
  var raw = B.savesLoad();
  if (raw == null) { document.documentElement.innerHTML = '<p style="color:#fff">Could not read your saves. Close the app and try again.</p>'; throw new Error('saves unreadable'); }
  var data = new Map(Object.entries(JSON.parse(raw)));
  var api = {
    getItem: function (k) { k = String(k); return data.has(k) ? data.get(k) : null; },
    setItem: function (k, v) { k = String(k); v = String(v); if (data.get(k) === v) return; if (!B.savePut(k, v)) throw new Error('Could not write save (storage full?)'); data.set(k, v); },
    removeItem: function (k) { k = String(k); if (data.delete(k)) B.saveRemove(k); },
    clear: function () { Array.from(data.keys()).forEach(api.removeItem); },
    key: function (i) { return Array.from(data.keys())[i] || null; }
  };
  var storage = new Proxy(api, {
    get: function (t, k) { if (k === 'length') return data.size; if (k in t) return t[k]; return data.has(k) ? data.get(k) : undefined; },
    set: function (t, k, v) { api.setItem(k, v); return true; },
    deleteProperty: function (t, k) { api.removeItem(k); return true; },
    has: function (t, k) { return k in t || data.has(k); },
    ownKeys: function () { return Array.from(data.keys()); },
    getOwnPropertyDescriptor: function (t, k) { return data.has(k) ? { value: data.get(k), enumerable: true, configurable: true, writable: true } : undefined; }
  });
  Object.defineProperty(window, 'localStorage', { configurable: true, get: function () { return storage; } });

  function norm(p) {
    p = String(p).replace(/\\/g, '/').replace(/^file:\/\//, '').replace(/^\/*https?:\/+[^\/]+/, '');
    if (p[0] !== '/') p = ROOT + '/' + p;
    var out = [];
    p.split('/').forEach(function (s) { if (s === '..') out.pop(); else if (s && s !== '.') out.push(s); });
    return '/' + out.join('/');
  }
  function fail(code, p) { var e = new Error(code + ': ' + p); e.code = code; throw e; }
  function must(ok, p, code) { if (!ok) fail(code || 'EIO', p); }
  var fs = {
    existsSync: function (p) { return B.kind(norm(p)) !== 0; },
    readFileSync: function (p, o) { var s = B.read(norm(p), String((o && o.encoding) || o || 'utf8').toLowerCase().replace('-', '')); if (s == null) fail('ENOENT', p); return s; },
    readdirSync: function (p) { var s = B.list(norm(p)); if (s == null) fail('ENOENT', p); return JSON.parse(s); },
    statSync: function (p) { var k = B.kind(norm(p)); if (!k) fail('ENOENT', p); return { isDirectory: function () { return k === 2; }, isFile: function () { return k === 1; } }; },
    writeFileSync: function (p, d) { must(B.write(norm(p), String(d)), p); },
    mkdirSync: function (p) { p = norm(p); if (B.kind(p)) fail('EEXIST', p); must(B.mkdir(p), p, 'ENOENT'); },
    unlinkSync: function (p) { must(B.remove(norm(p)), p, 'ENOENT'); },
    rmdirSync: function (p) { must(B.remove(norm(p)), p, 'ENOTEMPTY'); },
    renameSync: function (a, b) { must(B.rename(norm(a), norm(b)), a); }
  };
  fs.lstatSync = fs.statSync;
  ['readFile', 'readdir', 'stat', 'lstat', 'writeFile', 'mkdir', 'unlink', 'rmdir', 'rename'].forEach(function (n) {
    fs[n] = function () {
      var a = [].slice.call(arguments), cb = typeof a[a.length - 1] === 'function' ? a.pop() : null, err = null, res;
      try { res = fs[n + 'Sync'].apply(fs, a); } catch (e) { err = e; }
      if (cb) setTimeout(function () { cb(err, res); });
    };
  });
  fs.exists = function (p, cb) { setTimeout(function () { cb(fs.existsSync(p)); }); };
  var path = {
    sep: '/', resolve: function () { return norm([].reduce.call(arguments, function (r, a) { a = String(a); return a[0] === '/' ? a : r ? r + '/' + a : a; }, '')); },
    join: function () { return norm([].join.call(arguments, '/')); },
    dirname: function (p) { return p.replace(/\/[^\/]*$/, '') || '/'; },
    basename: function (p, x) { p = p.split('/').pop(); return x && p.endsWith(x) ? p.slice(0, -x.length) : p; },
    extname: function (p) { var m = /.\.[^.\/]*$/.exec(p); return m ? m[0].slice(1) : ''; }
  };
  var noop = function () {};
  var win = { on: noop, once: noop, isFullscreen: true, toggleFullscreen: noop, enterFullscreen: noop, leaveFullscreen: noop, maximize: noop, minimize: noop, show: noop, focus: noop, showDevTools: noop, setAlwaysOnTop: noop, reload: function () { location.reload(); }, close: function () { B.quit(); } };
  var gui = { Window: { get: function () { return win; } }, Shell: { openExternal: function (u) { B.openUrl(String(u)); } }, App: { argv: [], manifest: {}, closeAllWindows: function () { B.quit(); }, quit: function () { B.quit(); } } };

  // No Steam yet. "Cloud" reads return the local save, so the game never sees a conflict.
  // An achievement is confirmed only once Steam has it. Until then the game keeps it and sends it again when a save is loaded.
  // Marked by name: when the game sends several at once, its own callbacks all mark the last of them.
  var achieved = {};
  window.__achieved = function (id) { var f = achieved[id], A = window.Achievements; delete achieved[id]; if (A && A.achievedOnSteam) A.achievedOnSteam(id); else if (f) f(); };
  var steam = {
    initAPI: function () { return true; }, getSteamId: function () { return { isValid: 0, accountId: 0 }; }, getCurrentGameLanguage: function () { return 'english'; },
    activateAchievement: function (id, ok) { achieved[id] = ok; B.achieve(String(id)); },
    saveTextToFile: function (f, t, ok) { setTimeout(function () { if (ok) ok(); }); },
    readTextFromFile: function (f, ok, err) { setTimeout(function () { var v = api.getItem(f); if (v !== null) ok(v); else if (f === 'general') ok('{}'); else if (err) err('No such file'); }); },
    isCloudEnabled: function () { return false; }, isCloudEnabledForUser: function () { return false; }, enableCloud: noop, getCloudQuota: noop,
    // Must fail, never return an empty list: the game deletes every Workshop mod missing from a successful reply.
    ugcSynchronizeItems: function (dir, ok, err) { setTimeout(function () { err('Offline'); }); },
    ugcGetItems: function (a, b, ok, err) { if (err) err('Offline'); }, ugcGetUserItems: function (a, b, c, ok, err) { if (err) err('Offline'); },
    ugcPublish: function (a, b, c, d, ok, err) { if (err) err('Offline'); }, ugcPublishUpdate: function (a, b, c, d, e, ok, err) { if (err) err('Offline'); },
    ugcUnsubscribe: function (a, ok, err) { if (err) err('Offline'); }, ugcShowOverlay: function (id) { B.openUrl(id ? 'https://steamcommunity.com/sharedfiles/filedetails/?id=' + id : 'https://steamcommunity.com/app/239820/workshop/'); },
    Utils: { createArchive: function (a, b, c, d, ok, err) { if (err) err('Not supported'); }, extractArchive: function (a, b, c, ok, err) { if (err) err('Not supported'); } }
  };

  window.global = window;
  window.process = { platform: 'win32', execPath: ROOT + '/nw.exe', env: {}, argv: [], versions: { node: '0.10.22', 'node-webkit': '0.8.6' }, on: noop, cwd: function () { return ROOT; }, umask: function () { return 18; }, nextTick: function (f) { setTimeout(f); } };
  window.require = function (n) {
    if (n === 'fs') return fs; if (n === 'path') return path; if (n === 'nw.gui') return gui; if (/greenworks-win$/.test(n)) return steam;
    if (/^(\.{0,2}\/|file:)/.test(n) && !/greenworks/.test(n)) {
      var f = norm(n); if (B.kind(f) !== 1) f += '.js';
      if (B.kind(f) === 1) {
        var src = fs.readFileSync(f).replace(/^\uFEFF/, ''); if (/\.json$/i.test(f)) return JSON.parse(src);
        var m = { exports: {} }; new Function('module', 'exports', 'require', src)(m, m.exports, window.require); return m.exports;
      }
    }
    throw new Error("Cannot find module '" + n + "'");
  };

  // Mods build file:// and "/https://..." URLs. Point them back at the game folder.
  function fix(v) { v = String(v); if (!/^(file:\/\/|\/+https?:)/.test(v)) return v; try { v = decodeURI(v); } catch (e) {} return encodeURI(norm(v)); }
  [[HTMLScriptElement, 'src'], [HTMLImageElement, 'src'], [HTMLLinkElement, 'href'], [HTMLMediaElement, 'src']].forEach(function (t) {
    var d = Object.getOwnPropertyDescriptor(t[0].prototype, t[1]);
    Object.defineProperty(t[0].prototype, t[1], { configurable: true, enumerable: true, get: d.get, set: function (v) { d.set.call(this, fix(v)); } });
  });
  var setAttr = Element.prototype.setAttribute; Element.prototype.setAttribute = function (k, v) { return setAttr.call(this, k, k === 'src' || k === 'href' ? fix(v) : v); };
  var open = XMLHttpRequest.prototype.open; XMLHttpRequest.prototype.open = function () { arguments[1] = fix(arguments[1]); return open.apply(this, arguments); };

  // The Exit button calls window.close(), which a WebView ignores.
  window.close = function () { B.quit(); };

  // A resize while scripts are still loading makes the game show an error popup. It sizes itself on startup anyway.
  window.addEventListener('resize', function (e) { if (!window.CanvasManager || !CanvasManager.updateCanvasSizes) e.stopImmediatePropagation(); }, true);

  function note(s) { try { console.log('[runner] ' + s); } catch (e) {} }

  // The whole game runs from one requestAnimationFrame loop that dies if a frame throws or never arrives.
  // Fall back to a timer when no frame comes, and carry on after an error. GameActivity pauses timers in the background.
  var nativeRaf = window.requestAnimationFrame.bind(window), nativeCancel = window.cancelAnimationFrame.bind(window);
  var frames = { native: 0, timer: 0, errors: 0 }, pending = new Map(), nextId = 1;
  window.requestAnimationFrame = function (f) {
    var id = nextId++, p = {};
    function run(kind, t) {
      if (!pending.delete(id)) return;
      nativeCancel(p.raf); clearTimeout(p.timer); frames[kind]++;
      if (kind === 'timer' && frames.timer === 1) note('no animation frame for 100 ms, using timer; visibility=' + document.visibilityState);
      var before = nextId;
      try { f(t); } catch (e) {
        if (frames.errors++ < 20) note('error in frame: ' + (e && e.stack || e));
        if (nextId === before) setTimeout(function () { window.requestAnimationFrame(f); }, 50);
      }
    }
    pending.set(id, p);
    p.raf = nativeRaf(function (t) { run('native', t); });
    p.timer = setTimeout(function () { run('timer', performance.now()); }, 100);
    return id;
  };
  window.cancelAnimationFrame = function (id) { var p = pending.get(id); if (p) { pending.delete(id); nativeCancel(p.raf); clearTimeout(p.timer); } };

  // Message boxes type their text out and only then enable the button. If typing makes no progress, finish it.
  window.addEventListener('load', function () {
    var $ = window.jQuery, original = $ && $.fn.typewrite; if (!original) { note('typewrite not found'); return; }
    $.fn.typewrite = function (o) {
      if (!o || o.type === 'return-tween' || !o.callback) return original.apply(this, arguments);
      var el = this, cb = o.callback, done = false, last = -1, idle = 0;
      function finish() { if (done) return; done = true; clearInterval(timer); cb.apply(this, arguments); }
      function shown() { return el.find('span span').filter(function () { return this.style.opacity === '1'; }).length; }
      function state(why) {
        var g = window.GameManager || {}, u = window.UI || {}, r = el[0] ? el[0].getBoundingClientRect() : {};
        note(why + ' ' + JSON.stringify({ shown: shown(), of: el.find('span span').length, attached: !!el[0] && document.contains(el[0]), w: Math.round(r.width), h: Math.round(r.height), frames: frames, vis: document.visibilityState, focus: document.hasFocus(), mod: g._timeModifier, sys: g.systemPause, transition: u.isTransitionVisible, ach: u._achievementsActiveTimeModifier }));
      }
      var timer = setInterval(function () {
        if (!el[0] || !document.contains(el[0])) { if (++idle > 5) clearInterval(timer); return; }
        var n = shown(); if (n !== last) { last = n; idle = 0; return; }
        if (++idle < 5) return; // 2.5 s without a new letter; the game's own pauses are shorter
        state('typing stalled, finishing it'); el.find('span').css('opacity', 1); finish();
      }, 500);
      setTimeout(function () { state('text box after 2 s'); }, 2000);
      return original.call(this, $.extend({}, o, { callback: finish }));
    };
  });

  window.__setViewport = function (w) { var m = document.querySelector('meta[name=viewport]'); if (m) m.content = 'width=' + w + ',user-scalable=no'; };

  // ---- gamepad helpers, called from GameActivity ----
  function hitTest(e) { var r = e.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height / 2; if (r.width < 8 || r.height < 8 || r.width * r.height > innerWidth * innerHeight * .3 || x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) return null; var h = document.elementFromPoint(x, y); return h && (e.contains(h) || h.contains(e) && h.parentNode === e.parentNode) ? { x: x, y: y } : null; }
  function clickable(e) { if (/^(BUTTON|INPUT|SELECT|TEXTAREA|A)$/.test(e.tagName) || e.onclick || /Button|ui-slider-handle|clickable/i.test(e.getAttribute('class') || '')) return true; var ev = window.jQuery && jQuery._data && jQuery._data(e, 'events'); return !!(ev && ev.click); }
  window.__nav = function (dx, dy, fx, fy) {
    var x = fx * innerWidth, y = fy * innerHeight, best = null, score = Infinity;
    [].forEach.call(document.body.getElementsByTagName('*'), function (e) {
      if (!clickable(e)) return; var c = hitTest(e); if (!c) return;
      var along = (c.x - x) * dx + (c.y - y) * dy, across = Math.abs((c.x - x) * dy) + Math.abs((c.y - y) * dx);
      if (along < 6) return; var s = along + across * 2; if (s < score) { score = s; best = c; }
    });
    if (!best) best = { x: x + dx * 60, y: y + dy * 60 };
    return [best.x / innerWidth, best.y / innerHeight];
  };
  window.__menu = function () { try { UI.toggleMainMenu(); } catch (e) {} };
  window.__back = function () {
    var c = [].filter.call(document.querySelectorAll('[class*=closeDialogButton],[class*=closeButton],[class*=CloseButton]'), hitTest).pop();
    if (c) c.click(); else window.__menu();
  };
  window.__room = function (k) { var e = new KeyboardEvent('keyup', { bubbles: true, keyCode: k, which: k }); document.dispatchEvent(e); };
})();
