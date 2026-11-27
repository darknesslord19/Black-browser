// ==UserScript==
// @name         Yukarı Çık
// @description  Aşağı inince sayfa başına dönme düğmesi gösterir
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
var button = document.createElement('button');
button.textContent = '↑';
button.style.cssText = 'display:none;position:fixed;right:12px;bottom:210px;z-index:2147483647;width:46px;height:46px;border:0;border-radius:23px;background:#7C6CFF;color:#fff;font:bold 20px sans-serif';
button.onclick = function () { window.scrollTo({ top: 0, behavior: 'smooth' }); };
document.body.appendChild(button);
window.addEventListener('scroll', function () { button.style.display = window.scrollY > 600 ? 'block' : 'none'; });
