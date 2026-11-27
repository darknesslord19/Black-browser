// ==UserScript==
// @name         Katman Temizleyici
// @description  Sayfayı kaplayan pencere çıkınca kaldırma düğmesi gösterir
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
function covers() {
  var w = window.innerWidth, h = window.innerHeight;
  return Array.prototype.filter.call(document.querySelectorAll('body *'), function (el) {
    var s = getComputedStyle(el);
    if (s.position !== 'fixed' || s.display === 'none' || s.visibility === 'hidden' || s.pointerEvents === 'none') return false;
    if ((parseInt(s.zIndex, 10) || 0) < 10) return false;
    var r = el.getBoundingClientRect();
    if (r.width * r.height < w * h * 0.6) return false;
    // Video ve giriş formu içeren kutulara dokunulmaz.
    return !el.querySelector('video, input[type=password]');
  });
}

var button = document.createElement('button');
button.textContent = '✕ Katmanı kaldır';
button.style.cssText = 'display:none;position:fixed;left:50%;transform:translateX(-50%);top:10px;z-index:2147483647;padding:11px 18px;border:0;border-radius:24px;background:#ff5c6c;color:#fff;font:bold 14px sans-serif';
button.onclick = function () {
  covers().forEach(function (el) { if (el !== button) el.remove(); });
  [document.documentElement, document.body].forEach(function (el) {
    el.style.setProperty('overflow', 'auto', 'important');
  });
  button.style.display = 'none';
};
document.body.appendChild(button);
setInterval(function () { button.style.display = covers().length ? 'block' : 'none'; }, 1500);
