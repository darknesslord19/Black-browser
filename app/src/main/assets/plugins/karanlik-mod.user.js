// ==UserScript==
// @name         Karanlık Mod
// @description  Sayfaları koyu renge çevirir
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
Black.css('html{filter:invert(.92) hue-rotate(180deg);background:#fff}img,video,iframe,picture{filter:invert(1) hue-rotate(180deg)}');
