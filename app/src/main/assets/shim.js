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

  // ---- typing ----
  // Tapping a text box, or the game selecting one, opens the app's keyboard, which sends its changes back here. GameActivity keeps Android's away unless Settings asks for it.
  var typing = null, closed = null, told = '', NAMES = { gameTitle: 'Game name', releaseGameNameInput: 'Game name', companyName: 'Company name', playerName: 'Your name', engineTitleInput: 'Engine name', consoleName: 'Console name', sharecodeInput: 'Share code' };
  function box(e) { return e && e.nodeType === 1 && !e.readOnly && !e.disabled && (e.tagName === 'TEXTAREA' || e.tagName === 'INPUT' && /^(text|search|email|url|tel|number|password)$/.test(e.type)) ? e : null; }
  /** The colours in use: TAG Mod's, Ultimate Tycoon's dark theme, or the game's own. */
  function look() { var c = document.body.classList; return window.tagMod ? c.contains('dark-mode') ? 'dark' : 'light' : c.contains('utDark') ? 'dark' : 'van'; }
  function own() { return !!(B.keyboard && B.keyboard()); }
  function tell() {
    var e = typing, t = 'null'; if (!e && !told) return;
    if (e && (document.activeElement !== e || !e.offsetWidth)) { closed = e; typing = null; e = null; }
    if (e) {
      var name = NAMES[e.id] || String(e.className).split(' ').map(function (c) { return NAMES[c]; }).filter(Boolean)[0], at = null; try { at = e.selectionEnd; } catch (x) {}
      t = JSON.stringify({ label: name || e.placeholder || 'Text', value: e.type === 'password' ? e.value.replace(/./g, '\u2022') : e.value, caret: at == null ? e.value.length : at, max: e.maxLength > 0 ? e.maxLength : 0, words: !!name && name !== 'Share code', look: look() });
    }
    if (t !== told) { told = t; B.typing(t); } if (t === 'null') told = '';
  }
  // A tap's click can land on the element behind the text box, so go by where the finger went down.
  var tapped = null, tappedAt = 0;
  window.addEventListener('pointerdown', function (ev) { var e = tapped = box(ev.target); tappedAt = Date.now(); if (e) { if (own()) e.setAttribute('inputmode', 'none'); else e.removeAttribute('inputmode'); } }, true);
  window.addEventListener('mousedown', function (ev) { if (tapped && ev.target !== tapped) ev.preventDefault(); }, true); // or the box loses focus
  window.addEventListener('click', function (ev) {
    if (!ev.isTrusted) return; var e = box(ev.target) || (Date.now() - tappedAt < 1500 ? tapped : null); tapped = null; if (!e || !e.offsetWidth) return;
    if (document.activeElement !== e) e.focus(); if (!own()) { if (B.androidKeyboard) B.androidKeyboard(); return; } typing = e; told = ''; tell();
  }, true);
  // The game selects the box when it opens a window. Once closed, the keyboard stays closed until a tap, or until that box goes away.
  // A page without input focus, such as after a touch on the other screen, gets no focusin, so look now and then too.
  function chosen() { var e = box(document.activeElement); if (!e || e === typing || e === closed || !e.offsetWidth || !own()) return; e.setAttribute('inputmode', 'none'); typing = e; told = ''; tell(); }
  window.addEventListener('focusin', chosen, true);
  setInterval(function () { if (typing) tell(); if (closed && !closed.offsetWidth) closed = null; chosen(); }, 200);
  function edit(f) { var e = typing; if (!e) return; if (document.activeElement !== e) e.focus(); f(e); tell(); }
  window.__type = function (t) { edit(function (e) { if (!document.execCommand('insertText', false, t)) { if (e.maxLength > 0 && e.value.length + t.length > e.maxLength) return; e.setRangeText(t, e.selectionStart, e.selectionEnd, 'end'); e.dispatchEvent(new Event('input', { bubbles: true })); } }); };
  window.__erase = function () { edit(function () { document.execCommand('delete'); }); };
  window.__caret = function (at) { edit(function (e) { try { e.setSelectionRange(at, at); } catch (x) {} }); };
  window.__step = function (by) { edit(function (e) { try { var n = Math.max(0, Math.min(e.value.length, e.selectionEnd + by)); e.setSelectionRange(n, n); } catch (x) {} }); };
  window.__typed = function () { var e = typing; closed = e; typing = null; if (e) e.blur(); told = 'x'; tell(); };

  // ---- speed ----
  // The game keeps every sales and backlog animation it ever made and goes through them all on each frame, so it slows down the longer you play.
  // Finished ones do nothing: forget them. This also notes the running ones, so the other screen can show the same movement.
  var CARDS = { addSalesCard: 1, updateSalesCard: 1, addMaintenanceCard: 0, updateMaintenanceCard: 0 }, moving = {}, lists = [], shown = {};
  function follow(name, sales) {
    var f = window.UI && UI[name]; if (!f || f.followed) return;
    var w = function (a) {
      var T = createjs.Tween, get = T.get, own = Object.prototype.hasOwnProperty.call(Array.prototype, 'push') && Array.prototype.push, made = [];
      T.get = function () { var t = get.apply(this, arguments); made.push(t); return t; };
      if (!w.found) Array.prototype.push = function (x) { if (x instanceof T && this !== made && this !== T._tweens && lists.indexOf(this) < 0) { w.found = true; lists[lists.length] = this; } return own.apply(this, arguments); };
      try { return f.apply(this, arguments); } finally {
        T.get = get; Array.prototype.push = own;
        try { if (sales) listed(name, arguments); started(sales ? a : 'm' + (a && a.id), made, sales, name[0] === 'a'); lists.forEach(tidy); } catch (e) { note('cards: ' + e); }
      }
    };
    w.followed = true; UI[name] = w;
  }
  /** Every sales card, as mods add some for things the game itself doesn't list. */
  function listed(name, a) {
    var add = name[0] === 'a', c = shown[a[0]] = add || !shown[a[0]] ? { name: String(add ? a[1] : '') } : shown[a[0]];
    c.units = add ? a[4] : a[1]; c.log = add ? a[6] : a[3]; c.console = (add ? a[8] : a[4]) === Sales.consoleUnitPrice; c.rank = a[5];
  }
  function gone() { var f = UI.removeSalesCard; if (!f || f.followed) return; UI.removeSalesCard = function (id) { delete shown[id]; return f.apply(this, arguments); }; UI.removeSalesCard.followed = true; }
  function tidy(l) { if (l.length < 100) return; var n = 0; for (var i = 0; i < l.length; i++) if (!l[i]._paused) l[n++] = l[i]; l.length = n; }
  /** The new bar is the longest animation, sometimes after a wait. Older bars take half a second to make room. */
  function started(id, made, sales, added) {
    var bar = null, units = null;
    made.forEach(function (t) { if (sales && t._target && t._target.card) units = t; else if (!bar || t.duration > bar.duration) bar = t; });
    if (!bar) { if (added) delete moving[id]; return; }
    var was = moving[id], from = units && units._target.unitsSold, to = units && units._curQueueProps.unitsSold, said = null;
    if (units) { said = []; for (var i = 0; i <= 48; i++) said.push(short(Math.floor(from + (to - from) * i / 48))); }
    moving[id] = { t: units || bar, e: (units || bar).duration, d: bar.duration, w: bar._steps.length > 1 ? bar._steps[0].d : 0, u: said, n: (was ? was.n : 0) + 1 };
    if (showing) setTimeout(share);
  }
  window.addEventListener('load', function () {
    var S = window.createjs && createjs.Stage, update = S && S.prototype.update; if (!update) return;
    // Graphs that are showing on the other screen needn't be painted here as well.
    S.prototype.update = function () { var c = this.canvas; if (showing && c && /gameSalesCardCanvas|consoleMainCardGroupCanvas/.test(c.className)) { if (unpainted.indexOf(this) < 0) unpainted.push(this); return; } return update.apply(this, arguments); };
    quickSounds();
  });
  var unpainted = [];
  function paint() { unpainted.splice(0).forEach(function (s) { if (document.contains(s.canvas)) s.update(); }); }

  // Every point that appears or lands makes a sound, and the game's audio elements reload the file for many of them. Decode those eight once instead.
  function quickSounds() {
    var S = window.Sound, C = window.AudioContext || window.webkitAudioContext, original = S && S.playSoundOnce; if (!original || !C) return;
    var ctx, clips = {}, playing = {}; try { ctx = new C(); } catch (e) { return; }
    ['design', 'research', 'tech', 'bug'].forEach(function (k) { [k + 'Spawn', k + 'SpawnEnd'].forEach(function (id) {
      var x = new XMLHttpRequest(); x.open('GET', ROOT + '/audio/ogg/' + id + '.ogg'); x.responseType = 'arraybuffer';
      x.onload = function () { if (x.status === 200) ctx.decodeAudioData(x.response, function (b) { clips[id] = b; }, noop); }; x.send();
    }); });
    S.playSoundOnce = function (id, volume, delay) {
      var clip = clips[id], master = createjs.Sound; if (!clip || delay) return original.apply(this, arguments);
      if (ctx.state !== 'running') { ctx.resume(); return original.apply(this, arguments); }
      if (window.SOUND_DISABLED || !S.getFxAllowed() || master.getMute()) return;
      var now = playing[id] = playing[id] || [], n = ctx.createBufferSource(), g = ctx.createGain();
      if (now.length >= 4) now.shift().stop(); // as many at once as the game allows
      n.buffer = clip; g.gain.value = (volume || 1) * master.getVolume(); n.connect(g); g.connect(ctx.destination); now.push(n);
      n.onended = function () { var i = now.indexOf(n); if (i >= 0) now.splice(i, 1); g.disconnect(); }; n.start();
    };
  }

  // The frame rate, for the setting that shows it.
  var meter = null;
  window.__fps = function (on) {
    if (meter) { clearInterval(meter.timer); meter.remove(); meter = null; } if (!on) return;
    meter = document.createElement('div'); meter.style.cssText = 'position:fixed;left:6px;top:6px;z-index:2147483647;pointer-events:none;background:#000;color:#57d68d;font:14px/1 monospace;padding:4px 6px;border-radius:4px'; meter.textContent = '-- fps';
    var n = frames.native, t = performance.now(); meter.timer = setInterval(function () { var m = frames.native, now = performance.now(); meter.textContent = Math.round((m - n) * 1000 / (now - t)) + ' fps'; n = m; t = now; }, 1000);
    document.body.appendChild(meter);
  };
  window.addEventListener('load', function () { if (B.fps && B.fps()) __fps(true); });

  // ---- game info on the other screen ----
  // While the app shows these panels on a second screen (info.html), they are hidden here. If that screen goes away, they come back.
  var hide = document.createElement('style'), sent = null, showing = false;
  hide.textContent = '#gameSalesContainer,#trendContainer,#consoleMaintenanceContainer,.hwCard,.rndCard,#gameSalesContainer *,.hwCard *,.rndCard *{visibility:hidden!important}#gameSalesContainer,#trendContainer{height:0!important;min-height:0!important;margin:0!important;padding:0!important;border:0!important;overflow:hidden!important}#utDeskPanel,#utGameReports{position:fixed!important;pointer-events:none!important}#utDeskPanel,#utDeskPanel *,#utGameReports,#utGameReports *{visibility:hidden!important}';
  function short(v) { return UI.getShortNumberString(v); }
  function cash(v) { return (v < 0 ? '-' : '') + short(Math.abs(v)); }
  function plus(v) { return (v < 0 ? '-' : '+') + short(Math.abs(v)); }
  function local(u) { try { u = String(u); if (/^data:image\//.test(u)) return u; var a = new URL(fix(u), document.baseURI); return a.origin === location.origin ? a.pathname : null; } catch (e) { return null; } }
  function report(id) { return [].filter.call(document.querySelectorAll('#gameSalesContainer .btn-generate-report'), function (b) { return b.getAttribute('data-id') === id; })[0]; }
  /** The count on the card runs ahead of the game's own number, to where it will be at the end of the week. */
  function units(id, n) { var m = moving[id]; return m && m.u ? m.u[48] : short(n); }
  function number(a) { return (a || []).slice(-40).map(function (v) { return Math.round(v) || 0; }); }
  function info() {
    var G = window.GameManager, c = G && G.company; if (!c || !c.gameLog || !window.UI) return null;
    var tag = window.tagMod, sheet = tag && [].filter.call(document.querySelectorAll('link[href*="/css/hud.css"]'), function (l) { return /TAG/i.test(l.href); })[0], art = sheet ? local(sheet.href).replace(/css\/hud\.css$/, 'Img/icon-svgs/grey/') : null;
    var consoles = (c.licencedPlatforms || []).filter(function (p) { return p.isCustom === true && p.nextSalesCash > 0 && (p.salesCashLog || []).length; });
    var games = c.gameLog.filter(function (g) { return g.currentSalesCash < g.totalSalesCash && (g.salesCashLog || []).length; });
    var sales = games.reverse().map(function (g) {
      var rev = g.revenue || g.currentSalesCash, cost = g.costs || 0, b = report(g.id), r = g.reviews || [], sum = r.reduce(function (n, x) { return n + x.score; }, 0);
      var stats = [['Units', units(g.id, g.unitsSold), ''], ['Profit', cash(rev - cost), rev < cost ? 'rt' : 'gt'], ['Revenue', cash(rev), ''], ['Cost', cash(cost), 'rt'], ['Fans', plus(g.fansChanged || 0), g.fansChanged < 0 ? 'rt' : 'gt'], ['Hype', plus(Math.floor(g.hypePoints || 0)), 'yt']];
      return { id: g.id, name: g.title, about: [g.topic && g.topic.name, [g.genre && g.genre.name, g.secondGenre && g.secondGenre.name].filter(Boolean).join('-')].filter(Boolean).join(' / '), score: r.length ? Math.round(sum / r.length * 100) / 100 : null, rank: g.currentSalesRank, report: b ? b.classList.contains('disabledButton') ? -1 : 1 : 0, sales: number(g.salesCashLog), upkeep: g.flags && g.flags.mmo ? number(g.maintenanceLog) : null, stats: stats };
    }).concat(consoles.map(function (p) {
      var stats = [['Units', units(p.id, p.currentUnitsSold || 0), '']], cost = tag && tag.getConsoleCost ? tag.getConsoleCost(p) : null, rev = p.currentSalesCash; // only TAG works out what a console cost
      if (cost != null) stats.push(['Profit', cash(rev - cost), rev < cost ? 'rt' : 'gt']); stats.push(['Revenue', cash(rev), '']); if (cost != null) stats.push(['Cost', cash(cost), 'rt']);
      return { id: p.id, console: true, name: p.name, about: 'Console' + (p.version ? ', generation ' + p.version : ''), icon: local(p.iconUri), rank: 0, sales: number(p.salesCashLog), upkeep: null, stats: stats };
    }));
    var names = [].map.call(document.querySelectorAll('#gameSalesContainer .gameNameLabel,.hwCard .gameNameLabel'), function (e) { return e.textContent; });
    for (var id in shown) if (!sales.some(function (x) { return x.id === id; })) { var x = shown[id], pl = (c.licencedPlatforms || []).filter(function (p) { return p.id === id; })[0]; if (!x.log || !x.log.length || names.indexOf(x.name) < 0 || pl && pl.nextSalesCash !== undefined || c.gameLog.some(function (g) { return g.id === id; })) continue; // the game's own were dealt with above
      sales.push({ id: id, console: x.console, name: x.name, about: '', icon: pl && pl.iconUri ? local(pl.iconUri) : null, score: null, rank: x.rank > 0 ? x.rank : 0, sales: number(x.log), upkeep: null, stats: [['Units', units(id, x.units || 0), '']] }); }
    function lab(cls, zone, budget, project, icon) {
      var i = document.querySelector(cls + ' .projectIcon');
      return { icon: art && art + icon, budget: Math.round(100 * (budget || 0)), cost: short(G.getLabCostPerMonth(zone)), project: project ? { name: project.name, icon: i && local(i.src), progress: project.progress || 0, points: String(Math.max(0, Math.round(project.startPoints - project.remainingPoints))).replace(/\B(?=(\d{3})+$)/g, ',') } : null };
    }
    var big = c.currentLevel === 4, hw = big && c.flags.hwLabUnlocked ? lab('.hwCard', 0, c.flags.hwBudget, G.currentHwProject, 'console-gray.svg') : null;
    if (hw) hw.repairs = consoles.filter(function (p) { return p.currentSalesCash > 0 && (p.maintenanceLog || []).length; }).map(function (p) { var s = p.satisFaction == null ? 1 : p.satisFaction; return { id: 'm' + p.id, name: p.name, points: p.maintenancePoints, log: number(p.maintenanceLog), fixed: number(p.repairPointsLog), mood: s <= .33 ? 'Bad' : s <= .66 ? 'Okay' : 'Good' }; });
    var trend = c.flags.trends && c.flags.trends.currentTrend;
    return { look: look() + (window.UT && /\but(Theme|Colours)\b/.test(document.body.className) ? ' ut' : ''), tint: tint(), panels: panels(), trend: trend && trend.label || '', sales: sales, hw: hw, rnd: big && c.flags.rndLabUnlocked ? lab('.rndCard', 2, c.flags.rndBudget, G.currentRnDProject, 'research_grey_no_circle.svg') : null,
      past: c.gameLog.filter(function (g) { return games.indexOf(g) < 0; }).slice(-8).reverse().map(function (g) { var r = g.reviews || []; return [g.title, r.length ? (r.reduce(function (n, x) { return n + x.score; }, 0) / r.length).toFixed(1) : '']; }) };
  }
  /** Ultimate Tycoon can colour the game's cards: its Modern theme, or colours of your own. */
  function tint() {
    var c = document.body.classList, e = window.UT && (c.contains('utColours') || c.contains('utTheme') && !c.contains('utDark')) && document.querySelector('#gameSalesContainer .gameSalesCard'); if (!e) return null;
    var s = getComputedStyle(e), solid = function (v) { var m = /^rgba?\((\d+), (\d+), (\d+)/.exec(v); return m ? 'rgb(' + m.slice(1).join() + ')' : ''; }; return [solid(s.backgroundColor), solid(s.color), solid(s.borderTopColor)];
  }
  // Ultimate Tycoon's own panels of information, copied with the look they have in the game. A tap on the copy goes to the real one.
  var PANELS = ['utDeskPanel', 'utGameReports'], copies = {};
  var INHERITED = ['color', 'font-size', 'font-weight', 'font-style', 'line-height', 'text-align', 'text-transform', 'letter-spacing', 'white-space'];
  var OWN = ['background-color', 'background-image', 'border-top', 'border-right', 'border-bottom', 'border-left', 'border-radius', 'padding', 'margin', 'justify-content', 'align-items', 'flex-direction', 'flex-wrap', 'flex-grow', 'gap', 'opacity', 'text-decoration-line'];
  var DRAWN = ['viewBox', 'x', 'y', 'x1', 'y1', 'x2', 'y2', 'cx', 'cy', 'r', 'rx', 'ry', 'points', 'd', 'width', 'height', 'transform', 'text-anchor', 'preserveAspectRatio'];
  function panels() {
    var dark = look() === 'dark', theme = document.body.className + (document.getElementById('utColourOverrides') || {}).textContent;
    return PANELS.map(function (id) {
      var e = document.getElementById(id); if (!e || !e.offsetWidth) return null; var html = theme + e.outerHTML; if (copies[id] && copies[id].html === html) return copies[id].copy;
      var count = 0, copy = { id: id, root: node(e, null, true) }; copies[id] = { html: html, copy: copy }; return copy;
      function node(e, parent, root) {
        var n = count++, c = getComputedStyle(e), svg = e.namespaceURI === 'http://www.w3.org/2000/svg', css = '', kids = [], out; if (c.display === 'none' || n > 600) { count += e.getElementsByTagName('*').length; return null; }
        for (var k = e.firstChild; k; k = k.nextSibling) { if (k.nodeType === 3) { if (k.data) kids.push(k.data); } else if (k.nodeType === 1) { var x = node(k, c); if (x) kids.push(x); } }
        out = { n: n, tap: c.cursor === 'pointer' ? 1 : 0, kids: kids };
        if (svg) { out.svg = e.tagName; out.at = {}; DRAWN.forEach(function (a) { if (e.hasAttribute(a)) out.at[a] = e.getAttribute(a); }); ['fill', 'stroke', 'stroke-width', 'stroke-dasharray', 'opacity', 'font-size'].forEach(function (a) { var v = c.getPropertyValue(a); if (v && !/url/.test(v)) out.at[a] = v; }); return out; }
        INHERITED.forEach(function (p) { var v = c.getPropertyValue(p); if (root || v !== parent.getPropertyValue(p)) css += p + ':' + v + ';'; });
        if (!root) { OWN.forEach(function (p) { var v = c.getPropertyValue(p); if (!v || /url/.test(v) || /^(0px|none|normal|0|rgba\(0, 0, 0, 0\)|row|nowrap|0px none.*)$/.test(v) || p === 'opacity' && v === '1') return;
            if (p === 'background-color' && dark && kids.length) { var m = v.match(/\d+/g).map(Number); if (Math.max(m[0], m[1], m[2]) < 90 && Math.max(m[0], m[1], m[2]) - Math.min(m[0], m[1], m[2]) < 16) return; } // greys become the black of the other cards
            css += p + ':' + v + ';'; });
          if (c.display !== 'inline') css += 'display:' + c.display + ';'; if (!kids.length && c.display !== 'inline') { var w = e.offsetWidth, of = e.parentNode.clientWidth; css += 'height:' + e.offsetHeight + 'px;width:' + (of ? Math.round(1000 * w / of) / 10 : 100) + '%;'; } }
        if (e.tagName === 'IMG') out.img = local(e.src); out.css = css; return out;
      }
    }).filter(Boolean);
  }
  window.__panel = function (id, n, text) {
    if (PANELS.indexOf(id) < 0 || document.querySelector('.simplemodal-data,.ui-dialog:not([style*="display: none"])')) return; var p = document.getElementById(id), e = p && (n ? p.getElementsByTagName('*')[n - 1] : p);
    if (e && e.textContent.slice(0, 60) === text) { e.click(); share(); }
  };
  // Where each moving bar is, and how fast time runs: the game can pause or speed up. The other screen carries on by itself until this says otherwise.
  var guess = null;
  function beat(ids) {
    var now = performance.now(), at = {}, off = !guess, run = 0, any = false;
    for (var id in moving) { var m = moving[id], x = m.t._paused ? m.e : m.t.position || 0; if (ids && ids.indexOf(id) < 0) { delete moving[id]; continue; } at[id] = x; any = any || x < m.e; }
    if (guess) for (id in at) { if (!(id in guess.at)) { off = true; continue; } var d = moving[id].e; if (at[id] < d || guess.at[id] < d) run = Math.max(run, (at[id] - guess.seen[id]) / Math.max(1, now - guess.last)); if (Math.abs(Math.min(d, guess.at[id] + guess.rate * (now - guess.t)) - at[id]) > 150) off = true; }
    var usual = 2 * (window.GameManager && GameManager._timeModifier || 0); if (!guess || Math.abs(run - usual) < usual * .3 || !any) run = usual;
    if (!off) { guess.seen = at; guess.last = now; return null; }
    guess = { t: now, last: now, at: at, seen: at, rate: run };
    var out = { rate: run, at: {} }; for (id in at) out.at[id] = { p: Math.round(at[id]), e: moving[id].e, d: moving[id].d, w: moving[id].w, n: moving[id].n, u: moving[id].u }; return out;
  }
  function share() {
    for (var k in CARDS) follow(k, CARDS[k]); if (window.UI) gone();
    var on = !!(B.infoOn && B.infoOn()), t, d;
    if (on) try { d = info(); t = JSON.stringify(d); } catch (e) { if (sent !== 'failed') note('info: ' + (e && e.stack || e)); sent = 'failed'; on = false; } // a mod changed something: leave the panels where they are
    if (on !== showing) { showing = on; if (on) { document.head.appendChild(hide); sent = null; } else { hide.remove(); paint(); } }
    if (on && t !== sent) { sent = t; guess = null; var ids = []; if (d) { d.sales.forEach(function (g) { ids.push(g.id); }); ((d.hw || {}).repairs || []).forEach(function (r) { ids.push(r.id); }); d.live = beat(ids); } B.info(JSON.stringify(d)); }
  }
  window.__again = function () { sent = null; share(); };
  setInterval(function () { if (!showing || !B.beat) return; try { var b = beat(); if (b) B.beat(JSON.stringify(b)); } catch (e) { guess = null; } }, 100);
  setInterval(share, 500);
  window.__budget = function (lab, v) { var c = window.GameManager && GameManager.company; if (!c) return; c.flags[lab === 'hw' ? 'hwBudget' : 'rndBudget'] = Math.max(0, Math.min(100, v)) / 100; VisualsManager.updateProjectStatusCards(); share(); };
  window.__report = function (id) { var b = report(id); if (b) b.click(); };
  // The game's own menu for a card, such as "Take off market", in the middle of the game screen.
  window.__card = function (id) { if (document.querySelector('.simplemodal-data,.ui-dialog:not([style*="display: none"])')) return; UI.salesContainerClick({ screenX: innerWidth / 2, screenY: innerHeight / 2 }, id); };
})();
