// ==UserScript==
// @name         Video Hız Düğmesi
// @description  Sayfadaki videoların hızını değiştiren yüzen düğme
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
if (document.querySelector('video')) {
  var speeds = [1, 1.25, 1.5, 2], i = 0;
  var b = document.createElement('button');
  b.textContent = '1x';
  b.style.cssText = 'position:fixed;right:12px;bottom:90px;z-index:2147483647;padding:12px 16px;border:0;border-radius:24px;background:#7C6CFF;color:#fff;font-weight:bold';
  b.onclick = function () {
    i = (i + 1) % speeds.length;
    document.querySelectorAll('video').forEach(function (v) { v.playbackRate = speeds[i]; });
    b.textContent = speeds[i] + 'x';
  };
  document.body.appendChild(b);
}
