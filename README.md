# OX Kasa

**Sunucusuz, uçtan uca şifreli parola kasası.** Kasan bu cihazda doğar, hiçbir sunucuya
bağlanmaz; şifreli kasa dosyası yalnız senin elinde kalır. Sürüm **1.4.0** (Android 8+).

- 🔐 **AES-256-GCM** (her yazımda rastgele 96 bit nonce, 128 bit etiket, AAD ile başlığa bağlı)
- 🧂 **Argon2id** ana parola → anahtar (64 MiB, t=3, p=4; Bouncy Castle, saf Java)
- 🌱 **HKDF-SHA256** alt anahtar türetme; rastgele 256 bit DEK ile kasa içeriği şifreli
- 🗝 **Kurtarma anahtarı** (120 bit, denetim haneli, tek kullanımlık gösterilir)
- 📴 **Sıfır ağ**: kasa, parolalar, TOTP sırları cihazdan çıkmaz. Tek ağ isteği güncelleme denetimi
- ⛔ **Zorunlu güncelleme**: yeni sürüm yayımlanınca uygulama güncellenene kadar kilitlenir
- 📵 `FLAG_SECURE` (ekran görüntüsü/video yok), ekran kapanınca anında kilit, otomatik kilit süresi
- 📋 Panoya kopyalanan sır, ayarlanan süre sonra panodan silinir
- 🔢 **TOTP** (RFC 6238) üretici · 🎲 **Parola üretici** (sınıf dengesi zorunlu) · güç ölçer
- 📎 **Dosya kasası**: fotoğraf, video, belge, ses… her tür dosya şifrelenip saklanır
  (1 MiB parçalı AES-256-GCM; dosya adları dahil her şey şifreli, diskte düz metin yok)
- 👆 **Parmak iziyle kilit açma**: DEK, donanım Android Keystore anahtarıyla sarılı; anahtar
  "her kullanımda kullanıcı doğrulaması" ister, parmak izi doğrulanmadan kullanılamaz
- 💾 Şifreli **yedek** (`.oxkasa`, yalnız kayıtlar) ve **tam yedek** (`.zip`, kasa + bütün dosyalar)
  kaydet / geri yükle · parola değiştirme · kasa silme
- 💥 **İmha parolası** (isteğe bağlı): kilit ekranına bu parola girilirse kasa yine açılır, ama
  **içindeki bütün dosyalar kalıcı olarak silinir**; parola kayıtları, notlar, kartlar ve TOTP
  kodları aynen kalır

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
| `imha` | (varsa) `DEK`'in imha parolasından türeyen anahtarla sarılmış hâli (AAD = sürüm, id, "imha") |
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

## 1.4.0 — imha parolası (dosyaları silen ikinci parola)

- Ayarlar → **İmha parolası**: ana paroladan farklı ikinci bir parola belirlenir (en az 8 karakter,
  ana parolayla aynı olamaz; ana parola da imha parolası yapılamaz).
- **Aynı kilit ekranına** yazılır: bu parola girilince kasa **açılır**, ancak **bütün dosyalar**
  (`dosyalar/*.oxf` + dosya meta listesi) **kalıcı olarak silinir**. Parola kayıtları, notlar,
  kartlar, TOTP kodları ve kasa ayarları **aynen kalır**. Sonuç: "Kasa açıldı · imha parolası:
  N dosya silindi (kayıtlar duruyor)" bildirimi.
- Kripto: `MK --Argon2id(imha tuzu)--> HKDF("oxkasa|v1|imha")` → 32B anahtar, `DEK` bu anahtarla
  AES-256-GCM sarılır (`kasa.oxd` → `imha:{kdf,kutu}`, AAD = `oxkasa|1|<id>|imha`). Ana parola
  değişse ya da kurtarma anahtarı kullanılsa da `DEK` aynı kaldığı için imha kutusu geçerli kalır.
- Yerel dosya deposu dizini silinmez, boşaltılır: imha sonrası yeni dosya eklenebilir.
- Bilinen sınır: daha önce kaydedilmiş **tam yedek (zip)** dosyaları bu işlemden etkilenmez;
  imha parolası `imhaKaldir` ile kaldırılabilir, 1.1.0+ biyo kaydı aynen çalışır.
- Testler: JVM **145/145** (+22 imha), UI **130/130** (+13).

## 1.3.3 — güncelleme APK'sı kurulumdan sonra silinir

- **Önce:** `Guncelleme.indir` APK'yı `files/guncelleme.apk`'ya yazıyordu, `guncellemeKur` sistem kurulum
  ekranını açıyordu ve dosya **hiç silinmiyordu** — her güncellemeden sonra uygulama verisinde ~2 MB
  eski APK kalıyordu (bir sonraki güncellemede üzerine yazılsa da arada duruyordu).
- **Şimdi:** `Guncelleme.temizle(Context)` → `guncelleme.apk` + yarım kalmış `guncelleme.indiriliyor`
  silinir. Çağrıldığı yerler: `MainActivity.onCreate` (yeni sürüm ilk açılışta eski APK'yı siler) ve
  `onResume` (`Guncelleme.engel == false` iken). Engelli ekran açıkken (kurulum yapılmadan) APK korunur,
  böylece kullanıcı "İndir ve kur"a tekrar basabilir.
- **Yan düzeltme (1.3.2 kaynaklı risk):** sistem kurulum ekranı açıldığında `ApkProvider` bizim
  sürecimizde APK'yı okur; 1.3.2'deki "çıkışta süreç kapat" `onStop` → ~1,1 sn sonra `killProcess`
  nedeniyle kurulum yarıda kesilebiliyordu. `Guncelleme.kur` artık `MainActivity.kurulumEkraniAcildi()`
  çağırıp `disaGoruntule` bayrağını kaldırıyor: kurulum ekranı dönene/kurulum bitene kadar süreç
  yaşar, kasa kilitlenmez. Kurulum tamamlanınca zaten yeni sürüm sıfırdan açılır ve `onCreate`
  eski APK'yı siler; kullanıcı iptal ederse `onResume` bayrağı düşürür ve engel ekranı yeniden gelir.

## 1.3.2 — çıkışta süreç kapatma (BFU'ya en yakın hâl)

- **Çıkışta süreç kapat** (Ayarlar, varsayılan **açık**): uygulamadan çıkınca (arka plana atılma ya da
  otomatik kilit) önce kasa kilitlenir (DEK `Arrays.fill(dek, 0)` + `dek = null` + açık kayıtlar `null`,
  WebView önbelleği, `cache/acik`, pano), arayüz kilit ekranını çizer, ~0,9 sn sonra görev
  `finishAndRemoveTask()` ile kapatılır ve ~0,25 sn sonra `Process.killProcess(myPid())` çağrılır.
  Böylece **Java `String` kalıntıları, sayfa önbelleği ve ART heap'i** süreçle birlikte bırakılır;
  bir sonraki açılış sıfırdan olur (parola / parmak izi sorulur).
  Gecikme penceresinde kullanıcı uygulamaya dönerse kapatma iptal edilir (`arkaPlanda` denetimi).
- Kapitülasyon değil, tercih: kapatma yalnız çıkış nedenlerinde (`uygulamadan-cikildi`, `otomatik`)
  yapılır; ekran kapanması (`ekran-kapandi`) ve dış uygulamadan dönüş (`dis-uygulamadan-donus`)
  süreci kapatmaz — hızlı parmak izi açılışı çalışsın diye.
- Ayarlar → "Parmak iziyle aç" satırı, **zayıf (sınıf 2) sensör** kullanılıyorsa artık
  "⚠ Zayıf (sınıf 2) sensör: anahtar kullanıcı doğrulaması istemez, onay uygulamada istenir…"
  uyarısını gösterir.
- **BFU/AFU notu:** BFU/AFU cihaz seviyesidir (yeniden başlatma + ilk kilit açma). Bu ayar cihazı BFU
  yapmaz; uygulama katmanında anahtar/veri kalıntısını en aza indirir.

## 1.3.1 — parmak izi `IllegalArgumentException` düzeltmesi

- **Kök neden:** framework `android.hardware.biometrics.BiometricPrompt.authenticate(...)` her iki
  aşırı yüklemesinde de **null `CancellationSignal` kabul etmez**
  (`IllegalArgumentException("Must supply a cancellation signal")`). 1.2.0'da `sorBp` şu çağrıları
  yapıyordu: `authenticate(crypto, null, executor, cb)` ve `authenticate(null, executor, cb)` (ikincisi
  3 argümanlı `authenticate(CancellationSignal, Executor, Callback)` aşırı yüklemesine çözülüyor ve
  `cancel = null` oluyor) → etkinleştirme her denemede IAE ile düşüyordu. (AndroidX `BiometricPrompt`
  ile karıştırılmamalı: 3 argümanlı `authenticate(CryptoObject, Executor, Callback)` framework
  sınıfında **yok**.)
- **Düzeltme:** `sorBp` artık gerçek bir `CancellationSignal` üretip `authenticate(crypto, iptal, ...)`
  ve `authenticate(iptal, ...)` çağırıyor. "Vazgeç" düğmesi ve `Biyo.iptalEt()` (kilitlenme / çıkış)
  bu sinyali iptal ediyor.
- **Yedek mod:** "guclu" modda anahtar oluşturma, cipher kurma ya da istem açma herhangi bir nedenle
  çökerse etkinleştirme otomatik olarak "zayif" moda (Keystore anahtarı kullanıcı doğrulaması istemez,
  onay `BiometricPrompt` ile uygulama tarafından istenir) düşüyor. DEK yine donanım keystore'undaki
  AES-256 anahtarla sarılı.
- Hata mesajları artık istisna sınıfını ve `getMessage()` ayrıntısını içeriyor
  ("Parmak izi ekranı açılamadı: IllegalArgumentException: …").

## 1.3.0 — "Taşı" artık gerçekten siliyor

1.2.0'da orijinaller cihazda kalıyordu; nedeni: `ACTION_OPEN_DOCUMENT`'ın döndürdüğü SAF URI'lerinde
yazma izni istenmemişti ve galeri öğeleri (`*.media.documents`) MediaStore URI'sine çevrilmeden
`ContentResolver.delete` ile silinmeye çalışılıyordu — hiçbiri silinmiyordu.

- Seçici artık `FLAG_GRANT_WRITE_URI_PERMISSION` da istiyor (SAF silme için şart).
- **Galeri/medya** (`*.media.documents`, `com.android.providers.media.documents`, `content://media`):
  `MediaStore.getMediaUri` (API 29+) ya da docId (`image:123`, `video:45`, `audio:7`) ayrıştırmasıyla
  MediaStore URI'sine çevrilir → API 30+ `MediaStore.createDeleteRequest` ile **sistem onay penceresi**
  açılır (kullanıcı onaylayınca dosyalar cihazdan kalıcı silinir).
- **Belgeler** (Downloads, Internal/External storage, sürücü belgeleri): `DocumentsContract.deleteDocument`
  (yazma izniyle), olmazsa `ContentResolver.delete`.
- **Doğrulama**: silme sonrası her URI yeniden sorgulanır (`query`), gerçekten gitmeyen varsa
  "X silindi, Y silinemedi (adlar…)" mesajı hem toast hem de kalıcı uyarı kutusu (`#tasindi-uyari`)
  olarak gösterilir. Sistem onayı reddedilirse "onay verilmedi, orijinaller kaldı" denir.
- `disari` sayacı: seçici → ekleme → sistem onayı zinciri boyunca akışı tutar, onay dönüşünde
  (`onActivityResult 104`) düşer; onay penceresi kurulamazsa doğrudan silmeye düşer.

## 1.2.0 — "taşı", doğrulama, uygulama içi görüntüleyici, anında kilit

- **Taşı (varsayılan açık)**: dosya seçilip şifrelenerek kasaya alındıktan sonra cihazdaki
  **orijinali silinir**. API 30+ MediaStore öğeleri için sistem onay penceresi
  (`MediaStore.createDeleteRequest`) açılır; diğer sağlayıcılar doğrudan silinir.
  Ayarlar → "Dosya eklerken orijinali sil" (Açık/Kapalı) ile kapatılabilir.
- **Veri bozulmaz**: `dosyaEkle` yazdıktan sonra dosyayı baştan sona çözüp SHA-256'yı
  karşılaştırır; tutmazsa `.oxf` silinir ve ekleme reddedilir. Ayarlar → "Kasa bütünlüğünü
  denetle" bütün dosyaları parça parça çözüp SHA-256 ile karşılaştırır, bozukları adıyla bildirir.
- **Uygulama içi fotoğraf/video/ses görüntüleyici**: tam ekran, kaydırmalı (‹ › ve yatay çekme),
  video `m/<id>` üzerinden **HTTP Range** ile şifre çözülerek akıtılır (parça sınırından itibaren
  yalnız gerekli parçalar çözülür). Dış oynatıcıya çıkmadan izlenir.
- **Açık kopya bırakmaz**: "Aç" (başka uygulama) `DosyaProvider` boru (pipe) üzerinden akıtır —
  cache'e dosya yazılmaz. 1.1.0'dan kalan `cache/acik` dosyaları açılışta silinir.
- **Anında kilit**: "Uygulamadan çıkınca kilitle" varsayılanı **Hemen**. Uygulamadan çıkınca
  DEK bellekten sıfırlanır, WebView önbelleği (`clearCache`) + geçici dosyalar + pano temizlenir,
  görüntüleyici kapatılır. Dosya seçici / dış uygulamada açma / kaydetme sürerken kilit geciktirilir
  (sayaç + `disaGoruntule` bayrağı), akış bitince ya da geri dönünce kilitlenir.
- **Parmak izi düzeltmeleri**: işlemler artık **eşzamansız** (köprü havuzu kilitlenmez, JS zaman
  aşımına düşmez; sonuç `biyoSonuc` olayıyla gelir). API 30+ `BiometricPrompt`, API 28-29
  `FingerprintManager` (framework BiometricPrompt'un bilinen hataları atlanır). Zayıf (sınıf-2)
  sensörlü cihazlarda **"zayif" mod**: anahtar kullanıcı doğrulaması istemez ama DEK yine donanım
  keystore'unda sarılıdır, açmadan önce BiometricPrompt onayı istenir. Ayarlarda sebep metni
  ("Telefon ayarlarında kayıtlı parmak izi yok" vb.) gösterilir; tüm hata kodları Türkçe mesaja çevrilir.
- Tam yedek zip'i artık `cache` yerine uygulama özel dizinine yazılır ve kaydedildikten sonra silinir.

## Dosya kasası (1.1.0)

- Her dosya 1 MiB'lik parçalara bölünür; her parça ayrı rastgele 96 bit nonce ile AES-256-GCM
  şifrelenir. AAD (parça başına): `oxkasa|dosya|<dosyaId>|<parçaNo>`.
  Anahtar: `HKDF(DEK, "oxkasa|v1|dosya|<kasaId>")` — DEK yoksa dosyalar açılamaz.
- `.oxf` biçimi: `"OXF1" | sürüm | parça boyu | açık toplam | [uzunluk|nonce|ct]…`
  Başlıktaki toplam uzunluk + parça etiketleri sayesinde **kesilmiş ya da kurcalanmış dosya reddedilir**.
- Meta (ad, mime, boyut, sha256, tarih) kasa içeriğinde, yani zaten DEK ile şifreli; diskte
  yalnız `<id>.oxf` görünür (ad yok).
- **Gösterme**: resimler uygulama içinde `http://127.0.0.1:<jeton>/m/<id>` üzerinden, parça parça
  şifresi çözülerek gösterilir (geçici dosya yazılmaz). Video/belge gibi türler **Aç** ile
  `cache/acik/` altına çözülüp `content://dev.obrix.oxkasa.dosya/...` grant'i ile sistem
  uygulamasına verilir; bu geçici dosyalar kilitlenince/açılışta silinir.
- **Dışa aktar**: seçilen konuma şifresi çözülerek yazılır (`ACTION_CREATE_DOCUMENT`).
- **Tam yedek**: kasa dosyası + bütün `.oxf` dosyaları tek `.zip`'te (içerik yine şifreli).
  Geri yükleme zip'i algılar, kasa + depoyu değiştirir, biyo kaydını sıfırlar ve kilitlenir.

## Parmak iziyle açma (1.1.0)

- Koşul: Android 9+ (API 28) · kayıtlı parmak izi · ekran kilidi (device secure).
- Etkinleştirince: Android Keystore'da `oxkasa-biyo` takma adıyla AES-256 anahtar üretilir
  (`setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`,
  kullanım başına doğrulama). Bu anahtarla **DEK** sarılır ve `biyo.dat`'a yazılır
  (`{surum,id,iv,ct}`; kasa kimliğine bağlı).
- Açma: `BiometricPrompt` + `CryptoObject(cipher)` → doğrulama başarılıysa Keystore anahtarı
  DEK'i çözer → `Kasa.biyoIleAc(dek)` DEK'i `veri` kutusunu açarak doğrular.
  Parmak izi iptal/başarısız/kilitleme durumlarında DEK hiç açığa çıkmaz.
- Cihaza yeni parmak izi eklenirse Android anahtarı kalıcı geçersiz kılar
  (`KeyPermanentlyInvalidatedException`) → `biyo.dat` silinir, ana parolayla açıp yeniden etkinleştirilir.
- Ayarlar → "Parmak iziyle aç" düğmesi (Açık/Kapalı). Kapatınca Keystore anahtarı ve kayıt silinir.
- Kasa silinince / tam yedek geri yüklenince `biyo.dat` de silinir.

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
  MainActivity.java   WebView + yerel sunucu + FLAG_SECURE + otomatik kilit + dosya seçici/açma
  DosyaDepo.java      şifreli dosya deposu (parçalı AES-256-GCM, .oxf)
  DosyaProvider.java  boru (pipe) ile şifre çözüp dış uygulamaya akıtan content provider
  Biyo.java           parmak izi: Android Keystore + BiometricPrompt (CryptoObject)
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
