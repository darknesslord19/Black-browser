// ==UserScript==
// @name         Yazı Büyütücü
// @description  Sayfayı büyüten düğme; seçimin site için hatırlanır
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
var steps = [100, 115, 130, 150];
var index = Black.get('step', 0);
var button = document.createElement('button');
function apply() {
  document.body.style.zoom = steps[index] + '%';
  button.style.zoom = (10000 / steps[index]) + '%';
  button.textContent = 'A ' + steps[index] + '%';
}
button.style.cssText = 'position:fixed;right:12px;bottom:150px;z-index:2147483647;padding:10px 13px;border:0;border-radius:22px;background:#1d1f2a;color:#fff;font:bold 13px sans-serif';
button.onclick = function () { index = (index + 1) % steps.length; Black.set('step', index); apply(); };
document.body.appendChild(button);
apply();
