// ==UserScript==
// @name         Sinema Modu
// @description  Oynatıcının dışını karartır
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
var shades = [], on = false, target = null, button = null;

function biggest() {
  var best = null, area = 40000;
  document.querySelectorAll('video, iframe').forEach(function (el) {
    var r = el.getBoundingClientRect(), a = r.width * r.height;
    if (a > area) { best = el; area = a; }
  });
  return best;
}

// Oynatıcının üstüne, altına, soluna ve sağına karartma koyar.
function draw() {
  if (!on || !target) return;
  var r = target.getBoundingClientRect(), w = window.innerWidth, h = window.innerHeight;
  var top = Math.max(r.top, 0), bottom = Math.min(Math.max(r.bottom, 0), h);
  var boxes = [
    [0, 0, w, top],
    [0, bottom, w, h - bottom],
    [0, top, Math.max(r.left, 0), bottom - top],
    [r.right, top, w - r.right, bottom - top]
  ];
  boxes.forEach(function (b, i) {
    shades[i].style.cssText = 'position:fixed;pointer-events:none;background:rgba(0,0,0,.94);z-index:2147483646;left:' +
      b[0] + 'px;top:' + b[1] + 'px;width:' + Math.max(b[2], 0) + 'px;height:' + Math.max(b[3], 0) + 'px';
  });
}

function toggle() {
  on = !on;
  if (on) {
    target = biggest();
    for (var i = 0; i < 4; i++) shades.push(document.body.appendChild(document.createElement('div')));
    draw();
  } else {
    shades.forEach(function (s) { s.remove(); });
    shades = [];
  }
  button.textContent = on ? 'Işıkları aç' : 'Sinema';
}

setInterval(function () {
  if (!button && biggest()) {
    button = document.createElement('button');
    button.textContent = 'Sinema';
    button.style.cssText = 'position:fixed;left:12px;bottom:20px;z-index:2147483647;padding:11px 16px;border:0;border-radius:24px;background:#1d1f2a;color:#fff;font:bold 14px sans-serif';
    button.onclick = toggle;
    document.body.appendChild(button);
  }
  draw();
}, 800);
window.addEventListener('scroll', draw, true);
window.addEventListener('resize', draw);
