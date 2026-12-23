# OX Kasa

**Sunucusuz, uçtan uca şifreli parola kasası.** Kasan bu cihazda doğar, hiçbir sunucuya
bağlanmaz; şifreli kasa dosyası yalnız senin elinde kalır. Sürüm **1.0.0** (Android 8+).

- 🔐 **AES-256-GCM** (her yazımda rastgele 96 bit nonce, 128 bit etiket, AAD ile başlığa bağlı)
- 🧂 **Argon2id** ana parola → anahtar (64 MiB, t=3, p=4; Bouncy Castle, saf Java)
- 🌱 **HKDF-SHA256** alt anahtar türetme; rastgele 256 bit DEK ile kasa içeriği şifreli
- 🗝 **Kurtarma anahtarı** (120 bit, denetim haneli, tek kullanımlık gösterilir)
- 📴 **Sıfır ağ**: kasa, parolalar, TOTP sırları cihazdan çıkmaz. Tek ağ isteği güncelleme denetimi
- ⛔ **Zorunlu güncelleme**: yeni sürüm yayımlanınca uygulama güncellenene kadar kilitlenir
- 📵 `FLAG_SECURE` (ekran görüntüsü/video yok), ekran kapanınca anında kilit, otomatik kilit süresi
- 📋 Panoya kopyalanan sır, ayarlanan süre sonra panodan silinir
- 🔢 **TOTP** (RFC 6238) üretici · 🎲 **Parola üretici** (sınıf dengesi zorunlu) · güç ölçer
- 💾 Şifreli **yedek** (`.oxkasa`) kaydet / geri yükle · parola değiştirme · kasa silme

## Güvenlik tasarımı

```
parola ──Argon2id(64MiB,t=3,p=4,tuz16)──► MK ──HKDF("oxkasa|v1|kek")──► KEK
kurtarma anahtarı (15B rastgele + 2B denetim, base32) ──HKDF──► RK_KEK
DEK (256 bit, rastgele) ◄── KEK / RK_KEK ile AES-256-GCM sarılı
kasa içeriği (kayıtlar) ◄── DEK ile AES-256-GCM (AAD = başlık alanları)
```

Kasa dosyası `kasa.oxd` (JSON, tüm alanlar şifreli kutular):

| Alan | İçerik |
|---|---|
| `kdf` | Argon2id parametreleri + tuz |
| `kek` | `DEK`'in KEK ile sarılmış hâli (AAD = başlık: sürüm, id, kdf) |
| `kurtarma` | `DEK`'in RK_KEK ile sarılmış hâli (AAD = sürüm, id, "kurtarma") |
| `veri` | Kayıtların DEK ile şifreli hâli (AAD = başlık) |

- Parolalar, kullanıcı adları, notlar, TOTP sırları **hiçbir zaman düz metin** olarak diske yazılmaz.
- Kasa dosyası yazımı atomiktir: önce geçici dosya + `fsync`, sonra yeniden adlandırma; eski dosya
  `kasa.oxd.bak` olarak korunur (bozulmada yedekten açılır).
- Başlık alanları (id, KDF parametreleri, sürüm) AAD'ye bağlanır: dosya kurcalanırsa çözme reddedilir.
- Kilitliyken bellek `Arrays.fill` ile sıfırlanır (en iyi çaba; JVM taşıması garantisiz).
- Android yedekleme kapalı (`allowBackup=false`, `dataExtractionRules` ile bulut/cihaz transferi hariç).
- Arayüz yalnız `127.0.0.1` üzerinde rastgele portlu, rastgele jetonlu bir yerel sunucudan yüklenir;
  dış gezinme kapalı (`shouldOverrideUrlLoading` engeli), `file://` erişimi yok.

### Bilinen sınırlar (bilinçli tercihler)
- **Kurtarma yoksa geri dönüş yoktur.** Ana parola da kurtarma anahtarı da kaybolursa kasa açılamaz.
- Zaman aşımı/kötüye kullanım kilidi yok (hobi kullanımı; cihazın kendi şifrelemesi taban).
- Passkey/Credential Manager entegrasyonu bu sürümde yok (yol haritası).
- P2P/WebDAV senkron yok; yedekleme dosya ile taşınır.

## Güncelleme

- Uygulama açılışta ve ön plana gelişte (5 dk'dan seyrek) GitHub Releases'in son sürümünü denetler:
  `https://api.github.com/repos/Obrix-rgb/ox-kasa/releases/latest`
- Sürüm damgası `vX.Y.Z` → versionCode `X*10000 + Y*100 + Z`.
- Yeni sürüm varsa **tam ekran engelleyici** açılır; "İndir ve kur" APK'yı indirir ve sistem
  kurulum ekranını açar. Köprü (`Kopru`) güncelleme engeli açıkken de durum/güncelleme dışındaki
  tüm metotları reddeder; arayüz de engel ekranını kapatamaz (`__geri` engeli yok sayar).
- Ağ yoksa/denetim başarısızsa uygulama çalışmaya devam eder.

## Derleme

Gradle yok: `aapt2 + javac + D8 + zipalign + apksigner`.

```sh
./build.sh                 # → /home/agora/APK/OX-Kasa-1.0.0.apk
```

Testler:

```sh
node tools/ui_test.js      # arayüz duman testi (mini DOM)
# JVM testi (kripto + kasa motoru; Android gerektirmez)
javac -cp android.jar:app/libs/bcprov.jar -d yap/test app/src/.../Kripto.java ... tools/TestKasa.java
java  -cp yap/test:app/libs/bcprov.jar:android.jar dev.obrix.oxkasa.TestKasa
```

## Yapı

```
app/AndroidManifest.xml
app/src/dev/obrix/oxkasa/
  MainActivity.java   WebView + yerel sunucu + FLAG_SECURE + otomatik kilit + dosya seçici
  Kopru.java          WebView ↔ Java köprüsü (JSON-RPC benzeri)
  Kasa.java           kasa motoru: kur/ac/kilit/kayıt/yedek/kurtarma/parola değiştir
  Kripto.java         Argon2id, HKDF, AES-256-GCM, base64/base32/hex
  Totp.java           RFC 6238
  Uretici.java        parola üretici + zayıf parola sezgisi + entropi
  Guncelleme.java     GitHub Releases denetimi + zorunlu güncelleme
  YerelSunucu.java    yalnız 127.0.0.1 arayüz sunucusu
  Ayarlar.java        otomatik kilit / pano süresi
  Pano.java           panoya kopyala + süreli temizle
  Json.java           bağımlılıksız JSON
app/assets/ui/        index.html · stil.css · uygulama.js (çerçevesiz)
app/libs/bcprov.jar   Bouncy Castle 1.78.1 (Argon2id)
tools/                simge.py · TestKasa.java · ui_test.js
```

## Lisans
AGPL-3.0-or-later (`LICENSE`), üçüncü taraf bileşenler için `TELIF.md`.
