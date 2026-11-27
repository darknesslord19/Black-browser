// ==UserScript==
// @name         Video Bulucu
// @description  Sayfadaki doğrudan video linkini film oynatıcıda açar
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
var pattern = /\.(m3u8|mpd|mp4|mkv|webm|m4v)(\?|#|$)/i;

function find() {
  var urls = [];
  document.querySelectorAll('video, video source, a[href]').forEach(function (el) {
    var u = el.tagName === 'A' ? el.href : (el.currentSrc || el.src);
    if (u && /^https?:/.test(u) && pattern.test(u)) urls.push(u);
  });
  return urls[0];
}

var button = document.createElement('button');
button.textContent = '▶ Videoyu aç';
button.style.cssText = 'display:none;position:fixed;left:12px;bottom:132px;z-index:2147483647;padding:11px 16px;border:0;border-radius:24px;background:#1fa971;color:#fff;font:bold 14px sans-serif';
button.onclick = function () { var u = find(); if (u) Black.play(u); };
document.body.appendChild(button);
setInterval(function () { button.style.display = find() ? 'block' : 'none'; }, 1500);
