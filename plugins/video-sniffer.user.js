// ==UserScript==
// @name         Video Sniffer
// @description  Sayfadaki video linkini yakalar ve kendi oynatıcında açmayı önerir
// @version      1.1
// @match        *
// @run-at       document-start
// ==/UserScript==
var VIDEO = /\.(m3u8|mpd|mp4|mkv|webm|m4v)(\?|#|$)/i;
var IN_TEXT = /https?:(?:\\?\/){2}[^\s"'<>]+?\.(?:m3u8|mpd|mp4|mkv|webm|m4v)(?:\?[^\s"'<>\\]*)?(?=["'\s<>\\]|$)/gi;
var found = [], dismissed = 0, expanded = true, host = null, root = null, drawn = '';

function add(raw) {
  if (!raw || typeof raw !== 'string') return;
  var u;
  try { u = new URL(raw, location.href).href; } catch (e) { return; }
  if (!/^https?:/.test(u) || !VIDEO.test(u.split('?')[0].split('#')[0]) || found.indexOf(u) >= 0) return;
  if (found.length < 30) found.push(u);
}

// 1) Sayfanın yaptığı istekler
try {
  var realFetch = window.fetch;
  if (realFetch) window.fetch = function (input) {
    try { add(typeof input === 'string' ? input : input && (input.url || input.href)); } catch (e) {}
    return realFetch.apply(this, arguments);
  };
  var realOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (method, url) {
    try { add(String(url)); } catch (e) {}
    return realOpen.apply(this, arguments);
  };
} catch (e) {}

// 2) Video etiketleri, linkler, yüklenen kaynaklar ve sayfa içi betikler
function scan() {
  document.querySelectorAll('video, video source, a[href]').forEach(function (el) {
    add(el.tagName === 'A' ? el.href : (el.currentSrc || el.src));
  });
  if (window.performance && performance.getEntriesByType) {
    performance.getEntriesByType('resource').forEach(function (r) { add(r.name); });
  }
  document.querySelectorAll('script:not([src])').forEach(function (s) {
    (s.textContent.match(IN_TEXT) || []).forEach(function (u) { add(u.replace(/\\\//g, '/')); });
  });
}

// Gömülü oynatıcı: içine erişilemez, ama kendi sayfası olarak açılabilir.
function frame() {
  var best = null, area = 40000;
  document.querySelectorAll('iframe[src^="http"]').forEach(function (f) {
    var r = f.getBoundingClientRect(), a = r.width * r.height;
    if (a > area) { best = f.src; area = a; }
  });
  return best;
}

function rank(u) {
  if (/master/i.test(u)) return 0;
  return /\.(m3u8|mpd)/i.test(u) ? 1 : 2;
}

function name(u) {
  var x = new URL(u);
  return (x.pathname.split('/').pop() || 'video') + ' · ' + x.host;
}

function el(tag, text, css, click) {
  var e = document.createElement(tag);
  if (text) e.textContent = text;
  if (css) e.style.cssText = css;
  if (click) e.onclick = click;
  return e;
}

var BTN = 'border:0;border-radius:22px;padding:12px 16px;font:bold 14px sans-serif;color:#fff;';

function copy(u) {
  var t = el('textarea', '', 'position:fixed;opacity:0');
  t.value = u;
  document.body.appendChild(t);
  t.select();
  var ok = document.execCommand('copy');
  t.remove();
  Black.toast(ok ? 'Link kopyalandı' : 'Kopyalanamadı');
}

function draw() {
  if (!document.body) return;
  var list = found.slice().sort(function (a, b) { return rank(a) - rank(b); });
  var embed = list.length ? null : frame();
  var count = list.length || (embed ? 1 : 0);
  var state = list.join('|') + embed + expanded + dismissed;
  if (state === drawn && host && host.isConnected) return;
  drawn = state;
  if (!host || !host.isConnected) {
    // Gölge DOM: sitenin stilleri kartı bozamaz.
    host = el('div', '', 'position:fixed;left:10px;right:10px;bottom:84px;z-index:2147483647');
    root = host.attachShadow ? host.attachShadow({ mode: 'closed' }) : host;
    document.body.appendChild(host);
  }
  root.textContent = '';
  // Kapatılan kart, yeni bir video bulunana kadar geri gelmez.
  if (!count || count <= dismissed) return;

  var card = el('div', '', 'background:#15161e;border:1px solid #2c2f3d;border-radius:20px;padding:14px;box-shadow:0 8px 28px rgba(0,0,0,.6);color:#eef0f6;font:14px sans-serif;max-height:55vh;overflow:auto');
  var head = el('div', '', 'display:flex;align-items:center;justify-content:space-between');
  head.appendChild(el('b', list.length ? 'Video bulundu (' + list.length + ')' : 'Gömülü oynatıcı bulundu', 'font-size:15px'));
  head.appendChild(el('button', '✕', BTN + 'background:transparent;padding:4px 8px', function () { dismissed = count; draw(); }));
  card.appendChild(head);
  card.appendChild(el('div', list.length ? name(list[0]) : 'Ayrı sayfada açıp videoyu başlat', 'color:#8a8fa3;font-size:12px;margin:6px 0 12px;word-break:break-all'));

  var row = el('div', '', 'display:flex;gap:8px');
  if (list.length) {
    row.appendChild(el('button', '▶ Kendi oynatıcında aç', BTN + 'background:#7c6cff;flex:1', function () { Black.play(list[0]); }));
    row.appendChild(el('button', expanded ? 'Gizle' : 'Linkler', BTN + 'background:#2c2f3d', function () { expanded = !expanded; draw(); }));
  } else {
    row.appendChild(el('button', 'Oynatıcı sayfasını aç', BTN + 'background:#7c6cff;flex:1', function () { location.href = embed; }));
  }
  card.appendChild(row);

  if (expanded && list.length > 1) card.appendChild(el('button', 'Tümünü kopyala', BTN + 'background:#2c2f3d;width:100%;margin-top:8px', function () { copy(list.join('\n')); }));
  if (expanded) list.forEach(function (u) {
    var line = el('div', '', 'display:flex;gap:6px;align-items:center;margin-top:8px;background:#1d1f2a;border-radius:14px;padding:8px');
    var info = el('div', '', 'flex:1;min-width:0;word-break:break-all');
    info.appendChild(el('div', name(u), 'font-size:12px;font-weight:bold'));
    // Linkin tamamı; basılı tutarak da seçilebilir.
    info.appendChild(el('div', u, 'font-size:11px;color:#8a8fa3;margin-top:3px;user-select:text;-webkit-user-select:text'));
    line.appendChild(info);
    line.appendChild(el('button', '▶', BTN + 'background:#7c6cff;padding:9px 13px', function () { Black.play(u); }));
    line.appendChild(el('button', 'Kopyala', BTN + 'background:#2c2f3d;padding:9px 11px;font-size:12px', function () { copy(u); }));
    card.appendChild(line);
  });
  root.appendChild(card);
}

setInterval(function () {
  if (!document.body) return;
  scan();
  draw();
}, 1200);
