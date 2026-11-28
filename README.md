# Black Browser

Android için reklam engelleyicili, film oynatıcılı, eklenti destekli ve Claude'a bağlanabilen tarayıcı.

## APK alma
1. Bu dosyaları GitHub deposunun `main` dalına yükle (`.github` klasörü dahil).
2. **Actions** sekmesinde "APK derle" işinin bitmesini bekle.
3. **Releases > latest** içinden `black-browser.apk` dosyasını indirip kur.

`app/debug.keystore` herkese açık bir test imzasıdır; güncellemeler üstüne kurulabilsin diye depodadır.
Depo herkese açıksa bu anahtarla başkası da imza atabilir: APK'yı yalnızca kendi Releases sayfandan indir.
Uygulamayı dağıtacaksan gizli bir imza anahtarına geç.

## Özellikler
- **Gezinme:** sekmeler (yeni sekme sekmeler panelinden açılır), ana/yeni sekme sayfası, geçmiş (arama, silme), kayıtlı linkler, indirme, masaüstü görünümü
- **Reklam engelleme:** yerleşik liste + StevenBlack, Peter Lowe ve AdGuard Türkçe listeleri, açılır pencere engelleme, boş reklam kutusu gizleme, site bazında kapatma. Her reklamı yakalamaz.
- **Film oynatıcı:** HLS, DASH, MP4/MKV/WebM; kaldığın yerden devam, çift dokunarak 10 sn sarma, hız, altyazı, görüntü sığdırma, PiP.
  Sayfada videoyu başlat, **▶ Oynatıcıda aç** düğmesine bas. DRM korumalı yayınlar ve adresi uzantısız videolar bulunmayabilir.
- **Sayfada bul:** **☰ > Sayfada bul** ya da arama kutusundan; eşleşmeleri vurgular, ‹ › ile gezinir.
- **Gizli sekme:** **Sekmeler > 🕶 Gizli sekme** ya da **☰ > Gizli sekme aç**. Geçmişe yazmaz. Not: Android WebView'de çerez alanı tüm sekmelerle ortaktır; bu VPN ya da tam bir izolasyon değildir.
- **Uygulama kilidi:** **☰ > Uygulama kilidi**'nden bir PIN belirle. Açıkken uygulama arka plandan her dönüşünde PIN sorar (oynatıcı, yazdırma ve dosya kaydetme gibi uygulama içi geçişler sormaz).

## Hazır eklentiler
Hepsi kapalı gelir; **☰ > Eklentiler** içinden açıp sayfayı yenile.
Sinema Modu, İntro Atla, Katman Temizleyici, Çerez Uyarısı Gizle, Video Bulucu, Yazı Büyütücü, Yukarı Çık, Karanlık Mod, Video Hız Düğmesi.

**☰ > Eklentiler > 🏪 Eklenti galerisi** ayrıca şu eklentileri listeler, tek dokunuşla indirir (kod kaydedilmeden önce gösterilir): Video Sniffer, Afiş Vitrini, YouTube Reklam Atlatıcı (normal/hızlı). Galeri listesi `plugins/manifest.json`'dan okunur; yeni bir eklentiyi galeriye eklemek için o dosyayı ve `.user.js`'i `plugins/` klasörüne ekleyip reponun `main` dalına gönder.

## Sayfa kaydetme ve video linkleri
- **☰ > Sayfayı indir:** sayfanın o anki HTML kodu (özgün sunucu yanıtı değil; iframe içerikleri dahil değil) ya da yazdırma ekranından PDF.
- **☰ > Video linkleri:** yakalanan linkleri gösterir; oynat, kopyala, paylaş.

## Güvenli DNS
**☰ > Güvenli DNS** içinden Cloudflare, Google ya da özel bir DoH adresi seç. Tarayıcı ve film oynatıcı kullanır; sistem indirme yöneticisi kullanmaz.
VPN değildir: IP adresini gizlemez, IP ya da site adı (SNI) düzeyindeki engelleri aşmaz. Sunucuya ulaşılamazsa sayfalar açılmaz; menüden kapat.

## Eklenti yazma
```js
// ==UserScript==
// @name         Örnek
// @description  Üst bandı gizler
// @match        https://ornek.com/*
// @run-at       document-end
// ==/UserScript==
Black.hide('.ust-bant');
```
| API | İş |
|---|---|
| `Black.url` | Sayfa adresi |
| `Black.toast(metin)` | Kısa bildirim |
| `Black.play(videoLinki)` | Linki film oynatıcıda açar |
| `Black.css(metin)` / `Black.hide(seçici)` | Stil ekler / öğe gizler |
| `Black.get(anahtar, varsayılan)` / `Black.set(anahtar, değer)` | Siteye özel kayıt |

Eklentiler ana sayfa çerçevesinde çalışır (iframe içinde çalışmaz). `document-start` en iyi çaba düzeyindedir.
Eklenti, açık sayfadaki her şeye erişebilir; yalnızca kodunu okuduğun eklentileri aç.

## Claude bağlantısı
1. `relay/` sunucusunu yayınla (Render'da **New > Blueprint** ile bu depoyu seç; `TOKEN` kendiliğinden üretilir).
2. Adresin: `https://<render-adresin>/mcp/<TOKEN>`
3. Uygulamada **☰ > Claude bağlantısı** içine yapıştır.
4. claude.ai ayarlarında özel bağlayıcı olarak aynı adresi ekle.

Claude'a "şu siteyi gizleyen bir eklenti yaz ve tarayıcıma kaydet" diyebilirsin. Claude'un kaydettiği eklenti **kapalı** gelir; inceleyip sen açarsın.
Bu adresi bilen kişi tarayıcını (açık oturumların dahil) yönetebilir. Gizli tut.
