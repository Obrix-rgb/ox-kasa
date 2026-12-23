package dev.obrix.oxkasa;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Parmak iziyle kilit açma.
 *
 * DEK hiçbir yerde saklanmaz: cihazın donanım destekli Android Keystore'unda, "her kullanımda
 * kullanıcı doğrulaması" isteyen (setUserAuthenticationRequired) AES-256 anahtar üretilir ve
 * DEK bu anahtarla sarılır. Parmak izi doğrulanmadan anahtar kullanılamaz → DEK çözülemez.
 * Cihaza yeni parmak izi eklenirse Android anahtarı kalıcı geçersiz kılar (parolayla açıp
 * yeniden etkinleştirmek gerekir).
 *
 * Gereksinim: Android 9 (API 28) ve üzeri + kayıtlı parmak izi + ekran kilidi.
 */
public final class Biyo {
    public static final String DOSYA = "biyo.dat";
    private static final String ALIAS = "oxkasa-biyo";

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

    // ------------------------------------------------------------ durum
    public static boolean donanimVar(Context c) {
        if (Build.VERSION.SDK_INT < 28) return false;
        try {
            if (Build.VERSION.SDK_INT >= 30) return Api30.uygun(c);
            android.hardware.fingerprint.FingerprintManager fm =
                    (android.hardware.fingerprint.FingerprintManager) c.getSystemService(Context.FINGERPRINT_SERVICE);
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints()
                    && km != null && km.isDeviceSecure();
        } catch (Throwable e) {
            return false;
        }
    }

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

    private static void kayitYaz(Context c, String id, byte[] iv, byte[] ct) throws Exception {
        Map<String, Object> m = Json.nesne("surum", 1, "id", id,
                "iv", Kripto.b64(iv), "ct", Kripto.b64(ct));
        File f = dosya(c);
        java.nio.file.Files.write(f.toPath(), Json.yaz(m).getBytes(StandardCharsets.UTF_8));
    }

    /** Kayıt bu kasaya mı ait? (kasa kimliği eşleşmeli) */
    public static boolean etkin(Context c, Kasa kasa) {
        Map<String, Object> k = kayitOku(c);
        if (k == null) return false;
        String id = kasa.baslikId();
        return !id.isEmpty() && id.equals(Json.al(k, "id", ""));
    }

    public static Map<String, Object> durum(Context c, Kasa kasa) {
        Map<String, Object> m = basarili("");
        m.put("var", donanimVar(c));
        boolean etkin = etkin(c, kasa);
        m.put("etkin", etkin);
        if (etkin) {
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                if (!ks.containsAlias(ALIAS)) {
                    // anahtar yok (silinmiş): kayıt geçersiz
                    m.put("etkin", false);
                }
            } catch (Throwable ignored) {
            }
        }
        return m;
    }

    // ------------------------------------------------------------ etkinleştir / kapat
    /** Etkinleştirme: parmak izi doğrulanır, DEK Keystore anahtarıyla sarılıp diske yazılır. */
    public static Map<String, Object> etkinlestir(final Activity a, final Kasa kasa) {
        if (!donanimVar(a)) return hata("Bu cihazda kullanılabilir parmak izi yok (Android 9+ ve kayıtlı parmak izi gerekir)");
        if (kasa.kilitli()) return hata("Kasa kilitli");
        final byte[] dek = kasa.biyoIcinDek();
        if (dek == null) return hata("Kasa kilitli");
        final Map<String, Object>[] sonuc = new Map[1];
        final CountDownLatch kilit = new CountDownLatch(1);
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Api28.anahtarSil();
                    SecretKey k = Api28.anahtarOlustur();
                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                    c.init(Cipher.ENCRYPT_MODE, k);
                    Api28.sor(a, c, "Parmak iziyle açmayı etkinleştir", new Api28.Geri() {
                        @Override
                        public void bitti(boolean basarili, Cipher cipher, String mesaj) {
                            if (!basarili) {
                                sonuc[0] = hata(mesaj);
                                kilit.countDown();
                                return;
                            }
                            try {
                                byte[] ct = cipher.doFinal(dek);
                                byte[] iv = cipher.getIV();
                                kayitYaz(a, kasa.baslikId(), iv, ct);
                                Kripto.sifirla(ct);
                                sonuc[0] = basarili("Parmak iziyle açma etkinleştirildi");
                            } catch (Exception e) {
                                sonuc[0] = hata("Parmak izi kaydedilemedi");
                            }
                            kilit.countDown();
                        }
                    });
                } catch (Exception e) {
                    Api28.anahtarSil();
                    sonuc[0] = hata("Parmak izi anahtarı oluşturulamadı");
                    kilit.countDown();
                }
            }
        });
        try {
            if (!kilit.await(120, java.util.concurrent.TimeUnit.SECONDS)) return hata("Parmak izi doğrulaması zaman aşımına uğradı");
        } catch (InterruptedException e) {
            return hata("İşlem kesildi");
        }
        Kripto.sifirla(dek);
        return sonuc[0] == null ? hata("Parmak izi etkinleştirilemedi") : sonuc[0];
    }

    /** Kapat: keystore anahtarı + kayıt silinir. */
    public static Map<String, Object> kapat(Context c) {
        try {
            File f = dosya(c);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {
        }
        try {
            Api28.anahtarSil();
        } catch (Throwable ignored) {
        }
        return basarili("Parmak iziyle açma kapatıldı");
    }

    // ------------------------------------------------------------ kilit aç
    public static Map<String, Object> ac(final Activity a, final Kasa kasa) {
        if (!donanimVar(a)) return hata("Bu cihazda parmak izi kullanılamıyor");
        final Map<String, Object> kayit = kayitOku(a);
        if (kayit == null) return hata("Parmak iziyle açma etkin değil");
        if (!Json.al(kayit, "id", "").equals(kasa.baslikId())) {
            return hata("Parmak izi kaydı bu kasaya ait değil");
        }
        final Map<String, Object>[] sonuc = new Map[1];
        final CountDownLatch kilit = new CountDownLatch(1);
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    SecretKey k = Api28.anahtarAl();
                    if (k == null) {
                        sonuc[0] = hata("Parmak izi anahtarı bulunamadı; ana parolayla açıp yeniden etkinleştir");
                        kilit.countDown();
                        return;
                    }
                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                    byte[] iv = Kripto.b64c(Json.al(kayit, "iv", ""));
                    c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, iv));
                    Api28.sor(a, c, "Kilidi açmak için parmak izini doğrula", new Api28.Geri() {
                        @Override
                        public void bitti(boolean basarili, Cipher cipher, String mesaj) {
                            if (!basarili) {
                                sonuc[0] = hata(mesaj);
                                kilit.countDown();
                                return;
                            }
                            byte[] dek = null;
                            try {
                                dek = cipher.doFinal(Kripto.b64c(Json.al(kayit, "ct", "")));
                                Map<String, Object> r = kasa.biyoIleAc(dek);
                                if (!Json.alBool(r, "ok", false)) {
                                    // kayıt bu kasayla eşleşmiyor → temizle
                                    dosya(a).delete();
                                    Api28.anahtarSil();
                                }
                                sonuc[0] = r;
                            } catch (Exception e) {
                                sonuc[0] = hata("Parmak iziyle açılamadı");
                            } finally {
                                Kripto.sifirla(dek);
                            }
                            kilit.countDown();
                        }
                    });
                } catch (KeyPermanentlyInvalidatedException e) {
                    dosya(a).delete();
                    Api28.anahtarSil();
                    sonuc[0] = hata("Parmak izi kaydı değişti. Ana parolayla açıp parmak izini yeniden etkinleştir");
                    kilit.countDown();
                } catch (Exception e) {
                    dosya(a).delete();
                    Api28.anahtarSil();
                    sonuc[0] = hata("Parmak izi doğrulaması başlatılamadı");
                    kilit.countDown();
                }
            }
        });
        try {
            if (!kilit.await(120, java.util.concurrent.TimeUnit.SECONDS)) return hata("Parmak izi doğrulaması zaman aşımına uğradı");
        } catch (InterruptedException e) {
            return hata("İşlem kesildi");
        }
        return sonuc[0] == null ? hata("Parmak iziyle açılamadı") : sonuc[0];
    }

    // ------------------------------------------------------------ API 28+ BiometricPrompt
    private static final class Api28 {
        interface Geri {
            void bitti(boolean basarili, Cipher cipher, String mesaj);
        }

        static void anahtarSil() {
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
            } catch (Throwable ignored) {
            }
        }

        static SecretKey anahtarAl() {
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                if (!ks.containsAlias(ALIAS)) return null;
                return (SecretKey) ks.getKey(ALIAS, null);
            } catch (Throwable e) {
                return null;
            }
        }

        static SecretKey anahtarOlustur() throws Exception {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    .setInvalidatedByBiometricEnrollment(true);
            kg.init(b.build());
            return kg.generateKey();
        }

        static void sor(final Activity a, final Cipher cipher, String altBaslik, final Geri geri) {
            final java.util.concurrent.atomic.AtomicBoolean bittiMi =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            android.hardware.biometrics.BiometricPrompt bp =
                    new android.hardware.biometrics.BiometricPrompt.Builder(a)
                            .setTitle("OX Kasa")
                            .setSubtitle(altBaslik)
                            .setNegativeButton("Vazgeç", a.getMainExecutor(),
                                    new android.content.DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(android.content.DialogInterface d, int w) {
                                            if (bittiMi.compareAndSet(false, true)) {
                                                geri.bitti(false, null, "Parmak izi doğrulaması iptal edildi");
                                            }
                                            d.dismiss();
                                        }
                                    })
                            .build();
            bp.authenticate(new android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
                    null,
                    a.getMainExecutor(),
                    new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(
                                android.hardware.biometrics.BiometricPrompt.AuthenticationResult sonuc) {
                            if (!bittiMi.compareAndSet(false, true)) return;
                            android.hardware.biometrics.BiometricPrompt.CryptoObject co =
                                    sonuc == null ? null : sonuc.getCryptoObject();
                            Cipher c = co == null ? null : co.getCipher();
                            if (c == null) geri.bitti(false, null, "Parmak izi doğrulandı ama şifre nesnesi yok");
                            else geri.bitti(true, c, null);
                        }

                        @Override
                        public void onAuthenticationError(int kod, CharSequence mesaj) {
                            if (!bittiMi.compareAndSet(false, true)) return;
                            String m;
                            if (kod == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                                    || kod == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                    || kod == 13 /* BIOMETRIC_ERROR_NEGATIVE_BUTTON */) {
                                m = "Parmak izi doğrulaması iptal edildi";
                            } else if (kod == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT
                                    || kod == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT) {
                                m = "Parmak izi geçici olarak kilitlendi; ana parolayla aç";
                            } else {
                                m = mesaj == null ? "Parmak izi doğrulanamadı" : mesaj.toString();
                            }
                            geri.bitti(false, null, m);
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // geçici başarısız okuma: kullanıcı yeniden deneyebilir
                        }
                    });
        }
    }

    // ------------------------------------------------------------ API 30+ BiometricManager
    private static final class Api30 {
        static boolean uygun(Context c) {
            android.hardware.biometrics.BiometricManager bm =
                    c.getSystemService(android.hardware.biometrics.BiometricManager.class);
            if (bm == null) return false;
            int r = bm.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
                    | android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK);
            if (r != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) return false;
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isDeviceSecure();
        }
    }
}
