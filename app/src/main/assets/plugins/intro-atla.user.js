// ==UserScript==
// @name         İntro Atla
// @description  Oynayan videoyu 90 saniye ileri alır (iframe içindeki videoda çalışmaz)
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
var button = document.createElement('button');
button.textContent = '+90 sn';
button.style.cssText = 'display:none;position:fixed;left:12px;bottom:76px;z-index:2147483647;padding:11px 16px;border:0;border-radius:24px;background:#7C6CFF;color:#fff;font:bold 14px sans-serif';

function current() {
  var list = Array.prototype.slice.call(document.querySelectorAll('video'));
  return list.filter(function (v) { return !v.paused; })[0] || list.filter(function (v) { return v.currentTime > 0; })[0];
}

button.onclick = function () {
  var v = current();
  if (!v) return;
  var end = isFinite(v.duration) ? v.duration : Infinity;
  v.currentTime = Math.min(v.currentTime + 90, end);
};
document.body.appendChild(button);
setInterval(function () { button.style.display = current() ? 'block' : 'none'; }, 800);
