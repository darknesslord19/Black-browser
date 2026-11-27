// ==UserScript==
// @name         Çerez Uyarısı Gizle
// @description  Yaygın çerez bantlarını onay vermeden gizler
// @version      1.0
// @match        *
// @run-at       document-end
// ==/UserScript==
['#onetrust-consent-sdk', '#CybotCookiebotDialog', '#CybotCookiebotDialogBodyUnderlay', '.cc-window',
 '#cookie-law-info-bar', '.fc-consent-root', '#cookie-notice', '.cookie-banner', '#cookie-banner',
 '#didomi-host', '.qc-cmp2-container'].forEach(function (s) { Black.hide(s); });
Black.css('body.didomi-popup-open,body.fc-consent-open{overflow:auto !important}');
