// ==UserScript==
// @name         YouTube Reklam Atlatıcı
// @description  Video reklamlarını geçmeyi dener, sponsorlu kartları gizler
// @version      1.0
// @match        https://m.youtube.com/*
// @match        https://www.youtube.com/*
// @run-at       document-start
// ==/UserScript==
var AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams'];

function prune(data) {
  if (data && typeof data === 'object') {
    [data, data.playerResponse].forEach(function (o) {
      if (o) AD_KEYS.forEach(function (k) { if (k in o) delete o[k]; });
    });
  }
  return data;
}

// 1) Reklam bilgisini oynatıcı okumadan ayıklamayı dener.
try {
  var parse = JSON.parse;
  JSON.parse = function () { return prune(parse.apply(this, arguments)); };
  var json = Response.prototype.json;
  Response.prototype.json = function () { return json.apply(this, arguments).then(prune); };
  prune(window.ytInitialPlayerResponse);
} catch (e) {}

// 2) Sponsorlu kartlar
var HIDE = [
  'ytm-companion-ad-renderer', 'ytm-companion-slot', 'ytm-promoted-sparkles-web-renderer',
  'ytm-promoted-sparkles-text-search-renderer', 'ytm-promoted-video-renderer', 'ad-slot-renderer',
  'ytm-ad-slot-renderer', 'ytd-ad-slot-renderer', 'ytd-promoted-sparkles-web-renderer',
  'ytd-companion-slot-renderer', '#player-ads', '#masthead-ad', '.ytp-ad-overlay-container'
].join(',') + '{display:none!important}';

function style() {
  if (document.getElementById('black-yt') || !document.documentElement) return;
  var s = document.createElement('style');
  s.id = 'black-yt';
  s.textContent = HIDE;
  (document.head || document.documentElement).appendChild(s);
}

// 3) Reklam yine de başlarsa: sessize al, sonuna sar, "Geç" düğmesine bas.
var saved = null;

function tick() {
  style();
  var ad = document.querySelector('.html5-video-player.ad-showing, .html5-video-player.ad-interrupting');
  if (ad) {
    var v = ad.querySelector('video') || document.querySelector('video');
    if (v) {
      if (!saved) saved = { video: v, muted: v.muted, rate: v.playbackRate };
      v.muted = true;
      try { v.playbackRate = 16; } catch (e) {}
      if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.3) v.currentTime = v.duration - 0.1;
    }
    document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button')
      .forEach(function (b) { b.click(); });
  } else if (saved) {
    // Asıl videoda ses ve hız eski haline döner.
    saved.video.muted = saved.muted;
    saved.video.playbackRate = saved.rate;
    saved = null;
  }
}

setInterval(tick, 300);
