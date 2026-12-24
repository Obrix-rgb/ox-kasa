package dev.obrix.oxkasa;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Parmak iziyle kilit açma.
 *
 * İki mod vardır:
 *  - "guclu": DEK, donanım Android Keystore'undaki, her kullanımda kullanıcı doğrulaması isteyen
 *    AES-256 anahtarla sarılır (setUserAuthenticationRequired + CryptoObject). Parmak izi
 *    doğrulanmadan anahtar kullanılamaz. API 30+ BiometricPrompt, API 28-29 FingerprintManager.
 *  - "zayif": Yalnız sınıf-2 (zayif) parmak izi olan cihazlarda (API 30+) CryptoObject mümkün
 *    olmadığı için anahtar kullanıcı-doğrulaması istemez; DEK yine donanım keystore'unda sarılıdır,
 *    açmadan önce BiometricPrompt ile parmak izi onayı uygulama tarafından istenir.
 *
 * İşlemler eşzamansızdır: geri çağrı ana iş parçacığından gelir (Kopru havuzu kilitlenmesin,
 * JS 60 sn zaman aşımına düşmesin).
 */
public final class Biyo {
    public static final String DOSYA = "biyo.dat";
    private static final String ALIAS = "oxkasa-biyo";
    private static volatile CancellationSignal aktifIptal;

    /** Sonuç: {ok, mesaj|hata, mod} */
    public interface Geri {
        void bitti(Map<String, Object> sonuc);
    }

    private Biyo() {}

    public static Map<String, Object> basarili(String mesaj) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("mesaj", mesaj == null ? "" : mesaj);
        return m;
    }

    public static Map<String, Object> hata(String mesaj) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("hata", mesaj == null ? "Parmak izi kullanılamadı" : mesaj);
        return m;
    }

    // ------------------------------------------------------------ yetenek / mod seçimi
    /** Cihaz için uygun mod: "guclu", "zayif" ya da null (kullanılamaz). */
    public static String modSec(Context c) {
        if (Build.VERSION.SDK_INT < 28) return null;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.hardware.biometrics.BiometricManager bm =
                        c.getSystemService(android.hardware.biometrics.BiometricManager.class);
                KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
                if (bm == null || km == null || !km.isDeviceSecure()) return null;
                if (bm.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) return "guclu";
                if (bm.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) return "zayif";
                return null;
            }
            FingerprintManager fm = (FingerprintManager) c.getSystemService(Context.FINGERPRINT_SERVICE);
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            if (fm == null || !fm.isHardwareDetected() || !fm.hasEnrolledFingerprints()) return null;
            if (km == null || !km.isDeviceSecure()) return null;
            return "guclu";
        } catch (Throwable e) {
            return null;
        }
    }

    public static boolean donanimVar(Context c) {
        return modSec(c) != null;
    }

    /** Kullanılamıyorsa nedenini sade bir dille döndürür (tanı için). */
    public static String sebep(Context c) {
        if (Build.VERSION.SDK_INT < 28) return "Android 9 veya üzeri gerekli";
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.hardware.biometrics.BiometricManager bm =
                        c.getSystemService(android.hardware.biometrics.BiometricManager.class);
                KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
                if (km == null || !km.isDeviceSecure()) return "Ekran kilidi (desen/PIN) gerekli";
                if (bm == null) return "Parmak izi servisi yok";
                int r = bm.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK);
                if (r == android.hardware.biometrics.BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
                    return "Telefon ayarlarında kayıtlı parmak izi yok";
                }
                if (r == android.hardware.biometrics.BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE) {
                    return "Bu cihazda parmak izi donanımı yok";
                }
                if (r != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) {
                    return "Parmak izi şu anda kullanılamıyor (kod " + r + ")";
                }
                return "";
            }
            FingerprintManager fm = (FingerprintManager) c.getSystemService(Context.FINGERPRINT_SERVICE);
            if (fm == null || !fm.isHardwareDetected()) return "Bu cihazda parmak izi donanımı yok";
            if (!fm.hasEnrolledFingerprints()) return "Telefon ayarlarında kayıtlı parmak izi yok";
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null || !km.isDeviceSecure()) return "Ekran kilidi (desen/PIN) gerekli";
            return "";
        } catch (Throwable e) {
            return "Parmak izi denetimi yapılamadı";
        }
    }

    // ------------------------------------------------------------ kayıt dosyası
    private static File dosya(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), DOSYA);
    }

    private static Map<String, Object> kayitOku(Context c) {
        try {
            File f = dosya(c);
            if (!f.isFile() || f.length() > 4096) return null;
            Map<String, Object> m = Json.nesneOku(new String(
                    java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (Json.al(m, "id", "").isEmpty() || Json.al(m, "iv", "").isEmpty()
                    || Json.al(m, "ct", "").isEmpty()) return null;
            return m;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void kayitYaz(Context c, String mod, String id, byte[] iv, byte[] ct) throws Exception {
        Map<String, Object> m = Json.nesne("surum", 2, "mod", mod, "id", id,
                "iv", Kripto.b64(iv), "ct", Kripto.b64(ct));
        java.nio.file.Files.write(dosya(c).toPath(), Json.yaz(m).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean anahtarVar() {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            return ks.containsAlias(ALIAS);
        } catch (Throwable e) {
            return false;
        }
    }

    private static void anahtarSil() {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Throwable ignored) {
        }
    }

    private static SecretKey anahtarAl() {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (!ks.containsAlias(ALIAS)) return null;
            return (SecretKey) ks.getKey(ALIAS, null);
        } catch (Throwable e) {
            return null;
        }
    }

    private static SecretKey anahtarOlustur(String mod) throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256);
        if ("guclu".equals(mod)) {
            b.setUserAuthenticationRequired(true);
            b.setInvalidatedByBiometricEnrollment(true);
            if (Build.VERSION.SDK_INT >= 30) {
                b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
            }
        }
        kg.init(b.build());
        return kg.generateKey();
    }

    // ------------------------------------------------------------ durum
    public static Map<String, Object> durum(Context c, Kasa kasa) {
        Map<String, Object> m = basarili("");
        String mod = modSec(c);
        m.put("var", mod != null);
        m.put("sebep", mod != null ? "" : sebep(c));
        m.put("kullanilabilirMod", mod == null ? "" : mod);
        boolean etkin = false;
        String kayitMod = "";
        Map<String, Object> k = kayitOku(c);
        if (k != null && kasa != null) {
            String id = kasa.baslikId();
            etkin = !id.isEmpty() && id.equals(Json.al(k, "id", ""));
            kayitMod = Json.al(k, "mod", "guclu");
            if (etkin && !anahtarVar()) {
                // anahtar kaybolmuş (ör. parmak izi değişti) → kayıt geçersiz
                try {
                    dosya(c).delete();
                } catch (Throwable ignored) {
                }
                etkin = false;
                kayitMod = "";
            }
        }
        m.put("etkin", etkin);
        m.put("mod", etkin ? kayitMod : "");
        return m;
    }

    public static Map<String, Object> kapat(Context c) {
        try {
            dosya(c).delete();
        } catch (Throwable ignored) {
        }
        anahtarSil();
        return basarili("Parmak iziyle açma kapatıldı");
    }

    // ------------------------------------------------------------ etkinleştir (eşzamansız)
    public static void etkinlestirAsync(final Activity a, final Kasa kasa, final Geri geri) {
        final String mod = modSec(a);
        if (mod == null) {
            geri.bitti(hata("Parmak izi kullanılamıyor: " + sebep(a)));
            return;
        }
        if (kasa == null || kasa.kilitli()) {
            geri.bitti(hata("Kasa kilitli"));
            return;
        }
        final byte[] dek = kasa.biyoIcinDek();
        if (dek == null) {
            geri.bitti(hata("Kasa kilitli"));
            return;
        }
        etkinlestirDene(a, kasa, dek, mod, geri, true);
    }

    /**
     * "guclu" mod (Keystore anahtarı kullanıcı doğrulaması ister + CryptoObject) denenir; anahtar
     * oluşturma / istem açma herhangi bir nedenle çökerse otomatik olarak "zayif" moda (anahtar
     * kullanıcı doğrulaması istemez, onay uygulama tarafından istenir) düşülür — DEK yine donanım
     * keystore'undaki anahtarla sarılı kalır.
     */
    private static void etkinlestirDene(final Activity a, final Kasa kasa, final byte[] dek,
                                        final String mod, final Geri geri, final boolean yedekDene) {
        final String kasaId = kasa.baslikId();
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    anahtarSil();
                    final SecretKey anahtar = anahtarOlustur(mod);
                    final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                    cipher.init(Cipher.ENCRYPT_MODE, anahtar);
                    Sorucu s = new Sorucu() {
                        @Override
                        public void bitti(final boolean basarili, final Cipher c, final String mesaj) {
                            if (!basarili) {
                                anahtarSil();
                                if (yedekDene && "guclu".equals(mod) && baslatmaHatasi(mesaj)) {
                                    // sistem istemi açılamadı → uygulama onaylı moda düş
                                    etkinlestirDene(a, kasa, dek, "zayif", geri, false);
                                    return;
                                }
                                Kripto.sifirla(dek);
                                geri.bitti(hata(mesaj == null ? "Parmak izi doğrulanamadı" : mesaj));
                                return;
                            }
                            final Cipher cc = c != null ? c : cipher;
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        byte[] ct = cc.doFinal(dek);
                                        byte[] iv = cc.getIV();
                                        kayitYaz(a, mod, kasaId, iv, ct);
                                        Kripto.sifirla(ct);
                                        Map<String, Object> r = basarili("Parmak iziyle açma etkinleştirildi");
                                        r.put("mod", mod);
                                        geri.bitti(r);
                                    } catch (Exception e) {
                                        anahtarSil();
                                        geri.bitti(hata("Parmak izi kaydedilemedi: " + e.getClass().getSimpleName()));
                                    } finally {
                                        Kripto.sifirla(dek);
                                    }
                                }
                            }, "oxkasa-biyo-kaydet").start();
                        }
                    };
                    if ("guclu".equals(mod)) sorGuclu(a, cipher, "Parmak iziyle açmayı etkinleştir", s);
                    else sorZayif(a, "Parmak iziyle açmayı etkinleştir", cipher, s);
                } catch (Throwable e) {
                    anahtarSil();
                    if (yedekDene && "guclu".equals(mod)) {
                        // anahtar oluşturulamadı / cipher kurulamadı → zayif moda düş
                        etkinlestirDene(a, kasa, dek, "zayif", geri, false);
                        return;
                    }
                    Kripto.sifirla(dek);
                    String ayrinti = e.getMessage() == null ? "" : (": " + e.getMessage());
                    geri.bitti(hata("Parmak izi etkinleştirilemedi (" + e.getClass().getSimpleName()
                            + ayrinti + "); ana parolayla açıp tekrar dene"));
                }
            }
        });
    }

    /** İstem başlatma/şifre nesnesi kaynaklı hata mı (kullanıcı iptali değil)? */
    private static boolean baslatmaHatasi(String mesaj) {
        if (mesaj == null) return false;
        return mesaj.startsWith("Parmak izi ekranı açılamadı")
                || mesaj.startsWith("Parmak izi doğrulandı ama şifre nesnesi gelmedi");
    }

    // ------------------------------------------------------------ kilit aç (eşzamansız)
    public static void acAsync(final Activity a, final Kasa kasa, final Geri geri) {
        if (!donanimVar(a)) {
            geri.bitti(hata("Parmak izi kullanılamıyor: " + sebep(a)));
            return;
        }
        final Map<String, Object> kayit = kayitOku(a);
        if (kayit == null) {
            geri.bitti(hata("Parmak iziyle açma etkin değil"));
            return;
        }
        if (kasa == null || !Json.al(kayit, "id", "").equals(kasa.baslikId())) {
            geri.bitti(hata("Parmak izi kaydı bu kasaya ait değil"));
            return;
        }
        final String mod = Json.al(kayit, "mod", "guclu");
        final String ivB64 = Json.al(kayit, "iv", "");
        final String ctB64 = Json.al(kayit, "ct", "");
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    final SecretKey anahtar = anahtarAl();
                    if (anahtar == null) {
                        dosya(a).delete();
                        geri.bitti(hata("Parmak izi anahtarı bulunamadı; ana parolayla açıp parmak izini yeniden etkinleştir"));
                        return;
                    }
                    final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                    cipher.init(Cipher.DECRYPT_MODE, anahtar,
                            new GCMParameterSpec(128, Kripto.b64c(ivB64)));
                    Sorucu s = new Sorucu() {
                        @Override
                        public void bitti(boolean basarili, Cipher c, String mesaj) {
                            if (!basarili) {
                                geri.bitti(hata(mesaj == null ? "Parmak izi doğrulanamadı" : mesaj));
                                return;
                            }
                            final Cipher cc = c != null ? c : cipher;
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    byte[] dek = null;
                                    try {
                                        dek = cc.doFinal(Kripto.b64c(ctB64));
                                        Map<String, Object> r = kasa.biyoIleAc(dek);
                                        if (!Json.alBool(r, "ok", false)) {
                                            dosya(a).delete();
                                            anahtarSil();
                                        } else {
                                            r.put("mod", mod);
                                        }
                                        geri.bitti(r);
                                    } catch (Exception e) {
                                        geri.bitti(hata("Parmak iziyle açılamadı"));
                                    } finally {
                                        Kripto.sifirla(dek);
                                    }
                                }
                            }, "oxkasa-biyo-ac").start();
                        }
                    };
                    if ("guclu".equals(mod)) sorGuclu(a, cipher, "Kilidi açmak için parmak izini doğrula", s);
                    else sorZayif(a, "Kilidi açmak için parmak izini doğrula", cipher, s);
                } catch (KeyPermanentlyInvalidatedException e) {
                    dosya(a).delete();
                    anahtarSil();
                    geri.bitti(hata("Parmak izi kaydı değişti. Ana parolayla açıp parmak izini yeniden etkinleştir"));
                } catch (Exception e) {
                    dosya(a).delete();
                    anahtarSil();
                    geri.bitti(hata("Parmak izi başlatılamadı: " + e.getClass().getSimpleName()));
                }
            }
        });
    }

    // ------------------------------------------------------------ sorucular
    private interface Sorucu {
        void bitti(boolean basarili, Cipher cipher, String mesaj);
    }

    /** "guclu" mod: CryptoObject ile parmak izi (API 30+ BiometricPrompt, API 28-29 FingerprintManager). */
    private static void sorGuclu(Activity a, Cipher cipher, String altBaslik, final Sorucu s) {
        if (Build.VERSION.SDK_INT >= 30) sorBp(a, cipher, altBaslik, s);
        else sorFm(a, cipher, altBaslik, s);
    }

    /** "zayif" mod (API 30+): CryptoObject yok; parmak izi onayı uygulama tarafından istenir. */
    private static void sorZayif(Activity a, String altBaslik, Cipher cipher, final Sorucu s) {
        if (Build.VERSION.SDK_INT >= 30) sorBp(a, null, altBaslik, s);
        else s.bitti(false, null, "Bu cihazda parmak izi kullanılamıyor");
    }

    /** API 30+ framework BiometricPrompt (CryptoObject null olabilir). */
    private static void sorBp(final Activity a, final Cipher cipher, String altBaslik, final Sorucu s) {
        final AtomicBoolean bittiMi = new AtomicBoolean(false);
        // Framework BiometricPrompt.authenticate() null CancellationSignal kabul ETMEZ
        // ("Must supply a cancellation signal" → IllegalArgumentException).
        final CancellationSignal iptal = new CancellationSignal();
        aktifIptal = iptal;
        try {
            final android.hardware.biometrics.BiometricPrompt bp =
                    new android.hardware.biometrics.BiometricPrompt.Builder(a)
                            .setTitle("OX Kasa")
                            .setSubtitle(altBaslik)
                            .setNegativeButton("Vazgeç", a.getMainExecutor(),
                                    new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            if (bittiMi.compareAndSet(false, true)) {
                                                s.bitti(false, null, "Parmak izi iptal edildi");
                                            }
                                            try {
                                                iptal.cancel();
                                            } catch (Throwable ignored) {
                                            }
                                            d.dismiss();
                                        }
                                    })
                            .build();
            android.hardware.biometrics.BiometricPrompt.AuthenticationCallback cb =
                    new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(
                                android.hardware.biometrics.BiometricPrompt.AuthenticationResult sonuc) {
                            if (!bittiMi.compareAndSet(false, true)) return;
                            android.hardware.biometrics.BiometricPrompt.CryptoObject co =
                                    sonuc == null ? null : sonuc.getCryptoObject();
                            Cipher c = co == null ? null : co.getCipher();
                            if (cipher != null) {
                                // guclu mod: şifre nesnesi mutlaka gelmeli
                                if (c == null) {
                                    s.bitti(false, null, "Parmak izi doğrulandı ama şifre nesnesi gelmedi");
                                } else {
                                    s.bitti(true, c, null);
                                }
                            } else {
                                // zayif mod: şifre nesnesi yok, cipher zaten elimizde
                                s.bitti(true, null, null);
                            }
                        }

                        @Override
                        public void onAuthenticationError(int kod, CharSequence mesaj) {
                            if (!bittiMi.compareAndSet(false, true)) return;
                            s.bitti(false, null, bpMesaji(kod, mesaj));
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // geçici başarısız okuma: kullanıcı yeniden deneyebilir
                        }
                    };
            if (cipher != null) {
                bp.authenticate(new android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
                        iptal, a.getMainExecutor(), cb);
            } else {
                bp.authenticate(iptal, a.getMainExecutor(), cb);
            }
        } catch (Throwable t) {
            if (bittiMi.compareAndSet(false, true)) {
                String ayrinti = t.getMessage() == null ? "" : (": " + t.getMessage());
                s.bitti(false, null, "Parmak izi ekranı açılamadı: "
                        + t.getClass().getSimpleName() + ayrinti);
            }
        }
    }

    /** Açık parmak izi penceresini iptal eder (kilitlenme / uygulamadan çıkış). */
    public static void iptalEt() {
        CancellationSignal c = aktifIptal;
        aktifIptal = null;
        if (c != null) {
            try {
                c.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String bpMesaji(int kod, CharSequence mesaj) {
        if (kod == 5 || kod == 10 || kod == 13) return "Parmak izi iptal edildi";
        if (kod == 7) return "Parmak izi geçici olarak kilitlendi; ana parolayla aç";
        if (kod == 9) return "Parmak izi kalıcı olarak kilitlendi; ana parolayla açıp yeniden etkinleştir";
        if (kod == 3) return "Parmak izi zaman aşımına uğradı";
        if (kod == 11) return "Kayıtlı parmak izi yok";
        if (kod == 12 || kod == 1) return "Parmak izi donanımı kullanılamıyor";
        if (mesaj != null && mesaj.length() > 0) return mesaj.toString();
        return "Parmak izi doğrulanamadı (kod " + kod + ")";
    }

    /** API 28-29: FingerprintManager + CryptoObject (framework BiometricPrompt'un bilinen hatalarını atlar). */
    @SuppressWarnings("deprecation")
    private static void sorFm(final Activity a, final Cipher cipher, String altBaslik, final Sorucu s) {
        final AtomicBoolean bittiMi = new AtomicBoolean(false);
        try {
            FingerprintManager fm = (FingerprintManager) a.getSystemService(Context.FINGERPRINT_SERVICE);
            if (fm == null) {
                s.bitti(false, null, "Parmak izi servisi yok");
                return;
            }
            final CancellationSignal iptal = new CancellationSignal();
            fm.authenticate(new FingerprintManager.CryptoObject(cipher), iptal, 0,
                    new FingerprintManager.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(FingerprintManager.AuthenticationResult sonuc) {
                            if (!bittiMi.compareAndSet(false, true)) return;
                            FingerprintManager.CryptoObject co = sonuc == null ? null : sonuc.getCryptoObject();
                            Cipher c = co == null ? null : co.getCipher();
                            if (c == null) s.bitti(false, null, "Parmak izi doğrulandı ama şifre nesnesi gelmedi");
                            else s.bitti(true, c, null);
                        }

                        @Override
                        public void onAuthenticationError(int kod, CharSequence mesaj) {
                            if (!bittiMi.compareAndSet(false, true)) return;
                            s.bitti(false, null, fmMesaji(kod, mesaj));
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // yeniden denenebilir
                        }

                        @Override
                        public void onAuthenticationHelp(int kod, CharSequence mesaj) {
                        }
                    }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) {
            if (bittiMi.compareAndSet(false, true)) {
                s.bitti(false, null, "Parmak izi ekranı açılamadı: " + t.getClass().getSimpleName());
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static String fmMesaji(int kod, CharSequence mesaj) {
        if (kod == 5 || kod == 10) return "Parmak izi iptal edildi";
        if (kod == 7) return "Parmak izi geçici olarak kilitlendi; ana parolayla aç";
        if (kod == 9) return "Parmak izi kalıcı olarak kilitlendi; ana parolayla açıp yeniden etkinleştir";
        if (kod == 3) return "Parmak izi zaman aşımına uğradı";
        if (kod == 1) return "Parmak izi donanımı kullanılamıyor";
        if (kod == 2) return "Parmak izi okunamadı";
        if (mesaj != null && mesaj.length() > 0) return mesaj.toString();
        return "Parmak izi doğrulanamadı (kod " + kod + ")";
    }
}
