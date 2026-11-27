// ==UserScript==
// @name         Afiş Vitrini
// @description  Film sitesindeki afişleri vitrinde gösterir; afişe basınca videoyu açmayı dener
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
var cards = [], seen = {}, kinds = {}, nextPage = null, loading = false, onlyFav = false, query = '';
var host = null, root = null, grid = null, status = null;
var favorites = Black.get('fav', []);

function absolute(value, base) {
  try {
    var u = new URL(value, base);
    return /^https?:$/.test(u.protocol) ? u : null;
  } catch (e) { return null; }
}

// Tembel yüklenen resimlerin gerçek adresi çoğunlukla data- özniteliklerindedir.
function imageUrl(img, base) {
  var names = ['data-src', 'data-lazy-src', 'data-original', 'data-srcset', 'srcset', 'src'];
  for (var i = 0; i < names.length; i++) {
    var v = (img.getAttribute(names[i]) || '').trim().split(',')[0].split(' ')[0];
    if (v && v.indexOf('data:') !== 0 && !/(blank|placeholder|lazy)\.(gif|png|svg)/i.test(v)) {
      var u = absolute(v, base);
      if (u) return u.href;
    }
  }
  return null;
}

function portrait(img) {
  var r = img.getBoundingClientRect();
  var w = r.width || +img.getAttribute('width'), h = r.height || +img.getAttribute('height');
  if (!w || !h) { w = img.naturalWidth; h = img.naturalHeight; }
  return w >= 60 && h / w >= 1.2 && h / w <= 1.9;
}

function linkOf(img) {
  var a = img.closest('a[href]');
  if (a) return a;
  // Bazı sitelerde link, resmin yanındaki kardeş öğededir.
  var box = img.parentElement;
  for (var i = 0; box && i < 2; i++, box = box.parentElement) {
    var links = box.querySelectorAll('a[href]');
    if (links.length === 1) return links[0];
  }
  return null;
}

function kind(img) { return img.className + '|' + (img.parentElement ? img.parentElement.className : ''); }

// live: açık sayfa (boyutlar ölçülür). Sonraki sayfalarda aynı türden resimler alınır.
function collect(doc, base, live) {
  var added = [];
  doc.querySelectorAll('img').forEach(function (img) {
    if (live ? !portrait(img) : !kinds[kind(img)]) return;
    var a = linkOf(img), poster = imageUrl(img, base);
    if (!a || !poster) return;
    var url = absolute(a.getAttribute('href'), base);
    if (!url || url.host !== location.host || url.pathname === '/') return;
    url.hash = '';
    if (seen[url.href]) return;
    var title = (a.getAttribute('title') || img.getAttribute('alt') || a.textContent || '').replace(/\s+/g, ' ').trim();
    if (!title) title = decodeURIComponent(url.pathname.replace(/\/$/, '').split('/').pop()).replace(/[-_]+/g, ' ');
    var card = { url: url.href, img: poster, title: title.slice(0, 90) };
    seen[card.url] = true;
    if (live) kinds[kind(img)] = true;
    cards.push(card);
    added.push(card);
  });
  return added;
}

function findNext(doc, base) {
  var el = doc.querySelector('link[rel=next], a[rel=next], a.next, .next > a, a.nextpostslink');
  if (!el) el = Array.prototype.filter.call(doc.querySelectorAll('a[href]'), function (a) {
    return /^(sonraki( sayfa)?|ileri|next( page)?|»|›)\s*[»›→]?$/i.test(a.textContent.trim());
  })[0];
  var u = el && absolute(el.getAttribute('href'), base);
  return u && u.host === location.host && u.href !== base ? u.href : null;
}

function make(tag, text, css, click) {
  var e = document.createElement(tag);
  if (text) e.textContent = text;
  if (css) e.style.cssText = css;
  if (click) e.onclick = click;
  return e;
}

function isFavorite(url) { return favorites.some(function (f) { return f.url === url; }); }

function open(card) {
  try { sessionStorage.setItem('black-vitrin', String(Date.now())); } catch (e) {}
  location.href = card.url;
}

function render() {
  grid.textContent = '';
  var list = (onlyFav ? favorites : cards).filter(function (c) {
    return c.title.toLocaleLowerCase('tr').indexOf(query) >= 0;
  });
  list.forEach(function (c) {
    var item = make('div', '', 'position:relative;min-width:0', function () { open(c); });
    var img = make('img', '', 'display:block;width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:12px;background:#1d1f2a;border:1px solid #2c2f3d');
    img.loading = 'lazy';
    img.src = c.img;
    img.alt = '';
    item.appendChild(img);
    item.appendChild(make('div', c.title, 'font-size:12px;line-height:1.3;margin-top:6px;height:31px;overflow:hidden'));
    item.appendChild(make('button', isFavorite(c.url) ? '♥' : '♡', 'position:absolute;top:6px;right:6px;width:34px;height:34px;border:0;border-radius:17px;background:rgba(0,0,0,.65);font-size:18px;color:' + (isFavorite(c.url) ? '#ff4d6d' : '#fff'), function (e) {
      e.stopPropagation();
      favorites = isFavorite(c.url) ? favorites.filter(function (f) { return f.url !== c.url; }) : [c].concat(favorites);
      Black.set('fav', favorites);
      render();
    }));
    grid.appendChild(item);
  });
  status.textContent = !list.length ? (onlyFav ? 'Henüz favori yok' : 'Sonuç yok') : list.length + ' içerik';
}

function loadMore() {
  if (loading || !nextPage || onlyFav) return;
  loading = true;
  status.textContent = 'Yükleniyor…';
  var address = nextPage;
  nextPage = null;
  fetch(address, { credentials: 'include' }).then(function (r) {
    if (!r.ok) throw new Error(r.status);
    return r.text();
  }).then(function (html) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var added = collect(doc, address, false);
    nextPage = added.length ? findNext(doc, address) : null;
    loading = false;
    render();
  }).catch(function () {
    nextPage = address;
    loading = false;
    status.textContent = 'Sonraki sayfa alınamadı';
  });
}

var CHIP = 'border:0;border-radius:20px;padding:10px 16px;font:bold 13px sans-serif;color:#fff;';

function showcase() {
  collect(document, location.href, true);
  if (!nextPage && !loading) nextPage = findNext(document, location.href);
  host = make('div', '', 'position:fixed;inset:0;z-index:2147483647');
  root = host.attachShadow({ mode: 'closed' });
  var screen = make('div', '', 'position:absolute;inset:0;overflow-y:auto;background:#0e0f14;color:#eef0f6;font:14px sans-serif;text-align:left');
  var top = make('div', '', 'position:sticky;top:0;z-index:2;background:#15161e;padding:12px');
  var line = make('div', '', 'display:flex;align-items:center;gap:8px');
  line.appendChild(make('b', 'Vitrin', 'font-size:18px;flex:1'));
  var tab = make('button', 'Favoriler', CHIP + 'background:#2c2f3d', function () {
    onlyFav = !onlyFav;
    tab.textContent = onlyFav ? 'Tümü' : 'Favoriler';
    render();
  });
  line.appendChild(tab);
  line.appendChild(make('button', '✕', CHIP + 'background:#2c2f3d', function () {
    host.remove();
    host = null;
    document.documentElement.style.overflow = '';
  }));
  top.appendChild(line);
  var search = make('input', '', 'box-sizing:border-box;width:100%;margin-top:10px;padding:11px 16px;border-radius:22px;border:1px solid #2c2f3d;background:#0e0f14;color:#fff;font-size:15px');
  search.placeholder = 'Yüklenen içeriklerde ara';
  search.value = query;
  search.oninput = function () { query = search.value.toLocaleLowerCase('tr'); render(); };
  top.appendChild(search);
  screen.appendChild(top);
  grid = make('div', '', 'display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;padding:12px');
  screen.appendChild(grid);
  status = make('div', '', 'text-align:center;color:#8a8fa3;padding:8px');
  screen.appendChild(status);
  screen.appendChild(make('button', 'Daha fazla yükle', CHIP + 'display:block;margin:8px auto 28px;background:#7c6cff', loadMore));
  screen.onscroll = function () {
    if (screen.scrollTop + screen.clientHeight > screen.scrollHeight - 500) loadMore();
  };
  root.appendChild(screen);
  document.documentElement.style.overflow = 'hidden';
  document.body.appendChild(host);
  onlyFav = false;
  render();
}

var button = make('button', '🎬 Vitrin', 'display:none;position:fixed;right:12px;bottom:270px;z-index:2147483646;' + CHIP + 'background:#e8365d;box-shadow:0 4px 16px rgba(0,0,0,.4)', showcase);
document.body.appendChild(button);
setInterval(function () {
  if (host) return;
  var count = Array.prototype.filter.call(document.images, function (i) { return portrait(i) && linkOf(i); }).length;
  button.style.display = count >= 6 || favorites.length ? 'block' : 'none';
}, 1500);

// Vitrinden gelindiyse sayfadaki videoyu bulup oynatıcıda açar.
var from = 0;
try { from = +sessionStorage.getItem('black-vitrin'); sessionStorage.removeItem('black-vitrin'); } catch (e) {}
if (from && Date.now() - from < 60000) {
  var VIDEO = /\.(m3u8|mpd|mp4|mkv|webm|m4v)$/i, tries = 0;
  var SKIP = /(trailer|fragman|preroll|reklam|\/ads?\/)/i;
  var timer = setInterval(function () {
    var urls = [];
    function add(v) {
      var u = v && absolute(v, location.href);
      if (u && VIDEO.test(u.pathname) && !SKIP.test(u.href)) urls.push(u.href);
    }
    document.querySelectorAll('video, video source').forEach(function (v) { add(v.currentSrc || v.getAttribute('src')); });
    if (window.performance) performance.getEntriesByType('resource').forEach(function (r) { add(r.name); });
    document.querySelectorAll('script:not([src])').forEach(function (s) {
      (s.textContent.replace(/\\\//g, '/').match(/https?:\/\/[^\s"'<>\\]+\.(m3u8|mpd|mp4)[^\s"'<>\\]*/gi) || []).forEach(add);
    });
    if (urls.length) {
      clearInterval(timer);
      urls.sort(function (a, b) { return (/\.m3u8|\.mpd/i.test(b) ? 1 : 0) - (/\.m3u8|\.mpd/i.test(a) ? 1 : 0); });
      Black.play(urls[0]);
    } else if (++tries >= 10) {
      clearInterval(timer);
      Black.toast('Videoyu başlat, sonra "Oynatıcıda aç" düğmesine bas');
    }
  }, 1000);
}
