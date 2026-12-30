package dev.obrix.oxkasa;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.AEADBadTagException;

/**
 * OX Kasa — kasa motoru.
 *
 * Dosya biçimi (JSON, tüm alanlar AES-256-GCM kutuları):
 *   { bicim:"oxkasa", surum:1, id,
 *     kdf:{ad:"argon2id", bellek, tur, paralel, tuz},
 *     kek:{nonce, ct},        -> paroladan türeyen anahtarla sarılı DEK (AAD = başlık)
 *     kurtarma:{nonce, ct},   -> kurtarma kodundan türeyen anahtarla sarılı DEK (AAD = id)
 *     veri:{nonce, ct} }      -> DEK ile şifreli kasa içeriği (AAD = başlık)
 *
 * Anahtar hiyerarşisi:
 *   parola --Argon2id(64MiB, t=3, p=4)--> MK --HKDF("oxkasa|v1|kek")--> KEK
 *   kurtarma kodu (120 bit) --HKDF--> RK_KEK
 *   DEK (rastgele 256 bit)  <-- KEK / RK_KEK ile sarılı
 *   kasa içeriği            <-- DEK ile AES-256-GCM
 */
public final class Kasa {
    public static final String BICIM = "oxkasa";
    public static final String VERI_BICIM = "oxkasa-veri";
    public static final int SURUM = 1;
    public static final int BELLEK_KIB = 65536;   // 64 MiB
    public static final int TUR = 3;
    public static final int PARALEL = 4;
    public static final int EN_AZ_PAROLA = 8;
    public static final String DOSYA_ADI = "kasa.oxd";
    private static final String KURTARMA_TUZ = "oxkasa|v1|kurtarma-tuz";
    private static final String IMHA_NITELIK = "oxkasa|v1|imha";

    private static Kasa tek;

    private Context ctx;
    private final File dizin;
    private final File dosya;
    private final File yedekDosya;
    private final File gecici;
    private DosyaDepo dosyaDepo;

    private volatile byte[] dek;             // yalnız açıkken
    private volatile Map<String, Object> veri;
    private volatile Map<String, Object> dosyaHam;
    private volatile boolean kilitli = true;
    private int hataliDeneme = 0;

    private Kasa(Context c) {
        this(c.getApplicationContext().getFilesDir());
        this.ctx = c.getApplicationContext();
    }

    /** Testler için: yalnız dosya dizini verilir (Android Context gerekmez). */
    Kasa(File dizin) {
        this.dizin = dizin;
        this.dosya = new File(dizin, DOSYA_ADI);
        this.yedekDosya = new File(dizin, DOSYA_ADI + ".bak");
        this.gecici = new File(dizin, DOSYA_ADI + ".tmp");
    }

    public static synchronized Kasa al(Context c) {
        if (tek == null) tek = new Kasa(c);
        return tek;
    }

    // ============================================================ yanıt yardımcıları
    public static Map<String, Object> basarili(String mesaj) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("mesaj", mesaj == null ? "" : mesaj);
        return m;
    }

    public static Map<String, Object> hata(String mesaj) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("hata", mesaj == null ? "Bir hata oluştu" : mesaj);
        return m;
    }

    // ============================================================ durum
    public boolean kurulu() {
        return dosya.exists() || yedekDosya.exists();
    }

    public boolean kilitli() {
        return kilitli;
    }

    public Map<String, Object> durum() {
        Map<String, Object> m = basarili("");
        m.put("kurulu", kurulu());
        m.put("kilitli", kilitli());
        m.put("imha", imhaVar());
        m.put("surum", surumAd());
        m.put("surumKod", surumKod());
        m.put("kdf", Json.nesne("ad", "argon2id", "bellek", BELLEK_KIB, "tur", TUR, "paralel", PARALEL));
        if (ctx != null) {
            m.put("ayar", Json.nesne("kilitSn", Ayarlar.al(ctx).kilitSn(), "panoSn", Ayarlar.al(ctx).panoSn()));
        }
        return m;
    }

    public String surumAd() {
        if (ctx == null) return "test";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    public int surumKod() {
        if (ctx == null) return 0;
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    // ============================================================ kurulum
    public Map<String, Object> kur(String parola) {
        if (kurulu()) return hata("Kasa zaten kurulu");
        if (parola == null || parola.length() < EN_AZ_PAROLA) {
            return hata("Parola en az " + EN_AZ_PAROLA + " karakter olmalı");
        }
        try {
            byte[] tuz = Kripto.rastgele(16);
            byte[] mk = Kripto.argon2id(parola.toCharArray(), tuz, BELLEK_KIB, TUR, PARALEL);
            byte[] kek = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
            byte[] d = Kripto.rastgele(32);
            String id = Kripto.hex(Kripto.rastgele(8));

            String kod = kurtarmaKoduUret();
            byte[] rk = kurtarmaKoduCoz(kod);
            byte[] rkk = Kripto.hkdf(rk, KURTARMA_TUZ.getBytes(StandardCharsets.UTF_8), "oxkasa|v1|kurtarma", 32);

            Map<String, Object> kdf = Json.nesne("ad", "argon2id", "bellek", BELLEK_KIB,
                    "tur", TUR, "paralel", PARALEL, "tuz", Kripto.b64(tuz));
            String aad = aadMetni(kdf, id);
            String aadK = aadKurtarma(id);

            Map<String, Object> v = new LinkedHashMap<>();
            v.put("bicim", VERI_BICIM);
            v.put("surum", SURUM);
            v.put("olusturma", System.currentTimeMillis());
            v.put("kayitlar", new ArrayList<Object>());

            Map<String, Object> ham = new LinkedHashMap<>();
            ham.put("bicim", BICIM);
            ham.put("surum", SURUM);
            ham.put("id", id);
            ham.put("kdf", kdf);
            ham.put("kek", kutuYap(kek, d, aad));
            ham.put("kurtarma", kutuYap(rkk, d, aadK));
            ham.put("veri", kutuYap(d, Json.yaz(v).getBytes(StandardCharsets.UTF_8), aad));

            diskeYaz(ham);

            Kripto.sifirla(mk);
            Kripto.sifirla(kek);
            Kripto.sifirla(rkk);
            Kripto.sifirla(rk);

            this.dek = d;
            this.veri = v;
            this.dosyaHam = ham;
            this.kilitli = false;

            Map<String, Object> m = basarili("Kasa oluşturuldu");
            m.put("kurtarma", kod);
            m.put("id", id);
            return m;
        } catch (Exception e) {
            return hata("Kasa oluşturulamadı: " + e.getMessage());
        }
    }

    // ============================================================ açma / kilitleme
    public Map<String, Object> ac(String parola) {
        if (!kurulu()) return hata("Kasa kurulu değil");
        if (parola == null || parola.isEmpty()) return hata("Parola gerekli");
        if (hataliDeneme >= 5) {
            try {
                Thread.sleep(Math.min(hataliDeneme - 4, 10) * 1000L);
            } catch (InterruptedException ignored) {
            }
        }
        Map<String, Object> ham = dosyaOku(dosya);
        boolean yedekten = false;
        if (ham == null) {
            ham = dosyaOku(yedekDosya);
            yedekten = ham != null;
        }
        if (ham == null) return hata("Kasa dosyası okunamadı");
        try {
            cozVeYukle(ham, parola);
            if (yedekten) {
                try {
                    diskeYaz(ham);
                } catch (IOException ignored) {
                }
            }
            hataliDeneme = 0;
            return basarili("Kasa açıldı");
        } catch (Exception e) {
            // İmha parolası mı? Kasa açılır, dosyalar silinir, kayıtlar aynen kalır.
            try {
                byte[] d = imhaDek(ham, parola);
                if (d != null && d.length == 32) {
                    String id = Json.al(ham, "id", "");
                    String aad = aadMetni(Json.alNesne(ham, "kdf"), id);
                    byte[] acik = kutuAc(d, Json.alNesne(ham, "veri"), aad);
                    Map<String, Object> v = Json.nesneOku(new String(acik, StandardCharsets.UTF_8));
                    if (!VERI_BICIM.equals(Json.al(v, "bicim", ""))) throw new IllegalStateException("veri biçimi");
                    this.dek = d;
                    this.veri = v;
                    this.dosyaHam = ham;
                    this.kilitli = false;
                    int sayi = imhaDosyalari();
                    hataliDeneme = 0;
                    Map<String, Object> m = basarili("Kasa açıldı · imha parolası: "
                            + sayi + " dosya silindi (kayıtlar duruyor)");
                    m.put("imha", true);
                    m.put("silinen", sayi);
                    return m;
                }
            } catch (Exception ignored) {
            }
            hataliDeneme++;
            if (etiketHatasi(e)) return hata("Parola yanlış");
            return hata("Kasa dosyası bozuk olabilir");
        }
    }

    /** Kurtarma anahtarı ile açar ve yeni parola + yeni kurtarma anahtarı üretir. */
    public Map<String, Object> kurtarmaAc(String kod, String yeniParola) {
        if (!kurulu()) return hata("Kasa kurulu değil");
        if (yeniParola == null || yeniParola.length() < EN_AZ_PAROLA) {
            return hata("Yeni parola en az " + EN_AZ_PAROLA + " karakter olmalı");
        }
        byte[] rk = kurtarmaKoduCoz(kod);
        if (rk == null) return hata("Kurtarma anahtarı geçersiz (yazımı denetle)");
        Map<String, Object> ham = dosyaOku(dosya);
        if (ham == null) ham = dosyaOku(yedekDosya);
        if (ham == null) return hata("Kasa dosyası okunamadı");
        if (imhaDek(ham, yeniParola) != null) {
            return hata("Yeni parola imha parolasıyla aynı olamaz");
        }
        try {
            String id = Json.al(ham, "id", "");
            String aadK = aadKurtarma(id);
            byte[] rkk = Kripto.hkdf(rk, KURTARMA_TUZ.getBytes(StandardCharsets.UTF_8), "oxkasa|v1|kurtarma", 32);
            byte[] d = kutuAc(rkk, Json.alNesne(ham, "kurtarma"), aadK);
            if (d == null || d.length != 32) return hata("Kurtarma kutusu bozuk");

            // veri gerçekten bu DEK ile açılıyor mu? (yanlış kodu/bozuk dosyayı yakala)
            String aad = aadMetni(Json.alNesne(ham, "kdf"), id);
            byte[] acik = kutuAc(d, Json.alNesne(ham, "veri"), aad);
            Map<String, Object> v = Json.nesneOku(new String(acik, StandardCharsets.UTF_8));
            if (!VERI_BICIM.equals(Json.al(v, "bicim", ""))) return hata("Kasa içeriği okunamadı");

            // yeni parola + yeni kurtarma anahtarı
            byte[] tuz = Kripto.rastgele(16);
            byte[] mk = Kripto.argon2id(yeniParola.toCharArray(), tuz, BELLEK_KIB, TUR, PARALEL);
            byte[] kek = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
            String yeniKod = kurtarmaKoduUret();
            byte[] yeniRk = kurtarmaKoduCoz(yeniKod);
            byte[] yeniRkk = Kripto.hkdf(yeniRk, KURTARMA_TUZ.getBytes(StandardCharsets.UTF_8), "oxkasa|v1|kurtarma", 32);

            Map<String, Object> kdf = Json.nesne("ad", "argon2id", "bellek", BELLEK_KIB,
                    "tur", TUR, "paralel", PARALEL, "tuz", Kripto.b64(tuz));
            String yeniAad = aadMetni(kdf, id);
            ham.put("kdf", kdf);
            ham.put("kek", kutuYap(kek, d, yeniAad));
            ham.put("kurtarma", kutuYap(yeniRkk, d, aadK));
            ham.put("veri", kutuYap(d, acik, yeniAad));
            diskeYaz(ham);

            Kripto.sifirla(mk);
            Kripto.sifirla(kek);
            Kripto.sifirla(yeniRk);
            Kripto.sifirla(yeniRkk);
            Kripto.sifirla(rk);
            Kripto.sifirla(rkk);

            this.dek = d;
            this.veri = v;
            this.dosyaHam = ham;
            this.kilitli = false;
            this.hataliDeneme = 0;

            Map<String, Object> m = basarili("Kasa kurtarma anahtarıyla açıldı");
            m.put("kurtarma", yeniKod);
            return m;
        } catch (Exception e) {
            return hata("Kurtarma anahtarı bu kasayı açmıyor");
        }
    }

    public Map<String, Object> kilit() {
        Kripto.sifirla(dek);
        dek = null;
        veri = null;
        dosyaHam = null;
        kilitli = true;
        return basarili("Kasa kilitlendi");
    }

    // ============================================================ imha parolası
    /** İmha parolası ayarlı mı? (kilitliyken de okunur; gizli bilgi değil.) */
    public boolean imhaVar() {
        Map<String, Object> ham = dosyaHam;
        if (ham == null) ham = dosyaOku(dosya);
        if (ham == null) ham = dosyaOku(yedekDosya);
        if (ham == null) return false;
        Map<String, Object> imha = Json.alNesne(ham, "imha");
        return imha.get("kutu") instanceof Map && imha.get("kdf") instanceof Map;
    }

    /**
     * İmha parolası: kilit ekranına ana parola yerine bu parola girilirse kasa yine açılır,
     * ama içindeki bütün dosyalar (fotoğraf/video/belge) silinir; parola kayıtları aynen kalır.
     *
     * DEK'in bir kopyası, imha parolasından Argon2id ile türetilen anahtarla sarılır
     * (anahtar: MK --HKDF("oxkasa|v1|imha")--> 32B, AAD = "oxkasa|1|<id>|imha").
     * Ana parola değişse/kurtarma kullanılsa da DEK aynı kaldığı için imha kutusu geçerli kalır.
     */
    public Map<String, Object> imhaAyarla(String parola) {
        if (kilitli || dosyaHam == null || dek == null) return hata("Kasa kilitli");
        if (parola == null || parola.length() < EN_AZ_PAROLA) {
            return hata("İmha parolası en az " + EN_AZ_PAROLA + " karakter olmalı");
        }
        if (kekDenetle(dosyaHam, parola)) {
            return hata("İmha parolası ana parolayla aynı olamaz");
        }
        String id = Json.al(dosyaHam, "id", "");
        try {
            byte[] tuz = Kripto.rastgele(16);
            byte[] mk = Kripto.argon2id(parola.toCharArray(), tuz, BELLEK_KIB, TUR, PARALEL);
            byte[] anahtar = Kripto.hkdf(mk, null, IMHA_NITELIK, 32);
            Map<String, Object> ikdf = Json.nesne("ad", "argon2id", "bellek", BELLEK_KIB,
                    "tur", TUR, "paralel", PARALEL, "tuz", Kripto.b64(tuz));
            dosyaHam.put("imha", Json.nesne("kdf", ikdf, "kutu", kutuYap(anahtar, dek, aadImha(id))));
            diskeYaz(dosyaHam);
            Kripto.sifirla(mk);
            Kripto.sifirla(anahtar);
            return basarili("İmha parolası ayarlandı");
        } catch (Exception e) {
            return hata("İmha parolası ayarlanamadı: " + e.getMessage());
        }
    }

    /** İmha parolasını kaldırır (ana parola yine tek geçerli yol olur). */
    public Map<String, Object> imhaKaldir() {
        if (kilitli || dosyaHam == null) return hata("Kasa kilitli");
        if (!imhaVar()) return hata("İmha parolası ayarlı değil");
        try {
            dosyaHam.remove("imha");
            diskeYaz(dosyaHam);
            return basarili("İmha parolası kaldırıldı");
        } catch (Exception e) {
            return hata("Kaldırılamadı: " + e.getMessage());
        }
    }

    /**
     * İmha: şifreli dosya parçalarını ve dosya meta listesini siler. Kayıtlar (parolalar,
     * notlar, kartlar, TOTP sırları) kasada aynen kalır. Silinen dosya sayısını döndürür.
     */
    private int imhaDosyalari() {
        File d = new File(dizin, "dosyalar");
        File[] fl = d.listFiles();
        int sayi = 0;
        if (fl != null) {
            for (File f : fl) {
                if (f.isFile()) sayi++;
                f.delete();
            }
        }
        d.mkdirs();   // dizin kalsın: imha sonrası yeni dosya eklenebilsin
        List<Object> l = dosyaListesi();
        l.clear();
        try {
            veriKaydet();
        } catch (IOException ignored) {
        }
        return sayi;
    }

    /** Verilen parola ana parola mı? (kek kutusu açılıyor mu — imha parolası bununla karşılaştırılır.) */
    private static boolean kekDenetle(Map<String, Object> ham, String parola) {
        try {
            Map<String, Object> kdf = Json.alNesne(ham, "kdf");
            byte[] mk = Kripto.argon2id(parola.toCharArray(), Kripto.b64c(Json.al(kdf, "tuz", "")),
                    (int) Json.alSayi(kdf, "bellek", BELLEK_KIB),
                    (int) Json.alSayi(kdf, "tur", TUR),
                    (int) Json.alSayi(kdf, "paralel", PARALEL));
            byte[] kek = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
            try {
                byte[] d = kutuAc(kek, Json.alNesne(ham, "kek"), aadMetni(kdf, Json.al(ham, "id", "")));
                return d != null && d.length == 32;
            } finally {
                Kripto.sifirla(mk);
                Kripto.sifirla(kek);
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** Verilen parola imha parolası mı? Öyleyse DEK'i döndürür, değilse null. */
    private static byte[] imhaDek(Map<String, Object> ham, String parola) {
        Map<String, Object> imha = Json.alNesne(ham, "imha");
        Map<String, Object> kdf = Json.alNesne(imha, "kdf");
        if (kdf.isEmpty() || Json.alNesne(imha, "kutu").isEmpty()) return null;
        try {
            byte[] mk = Kripto.argon2id(parola.toCharArray(), Kripto.b64c(Json.al(kdf, "tuz", "")),
                    (int) Json.alSayi(kdf, "bellek", BELLEK_KIB),
                    (int) Json.alSayi(kdf, "tur", TUR),
                    (int) Json.alSayi(kdf, "paralel", PARALEL));
            byte[] anahtar = Kripto.hkdf(mk, null, IMHA_NITELIK, 32);
            try {
                return kutuAc(anahtar, Json.alNesne(imha, "kutu"), aadImha(Json.al(ham, "id", "")));
            } finally {
                Kripto.sifirla(mk);
                Kripto.sifirla(anahtar);
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ============================================================ kasa kimliği / parmak izi
    /** Kasa dosyasındaki kimlik (kilitliyken de okunur; gizli bilgi değil). */
    public String baslikId() {
        Map<String, Object> ham = dosyaHam;
        if (ham == null) ham = dosyaOku(dosya);
        if (ham == null) ham = dosyaOku(yedekDosya);
        return ham == null ? "" : Json.al(ham, "id", "");
    }

    /** DEK'in bir kopyası (yalnız açıkken) — parmak izi sarmalaması için; çağıran sıfırlamalı. */
    public byte[] biyoIcinDek() {
        byte[] d = dek;
        return (kilitli || d == null) ? null : d.clone();
    }

    /** Parmak iziyle çözülen DEK ile kasayı açar (bütünlük: veri gerçekten açılıyor mu?). */
    public Map<String, Object> biyoIleAc(byte[] adayDek) {
        if (!kurulu()) return hata("Kasa kurulu değil");
        if (adayDek == null || adayDek.length != 32) return hata("Parmak izi anahtarı geçersiz");
        Map<String, Object> ham = dosyaOku(dosya);
        if (ham == null) ham = dosyaOku(yedekDosya);
        if (ham == null) return hata("Kasa dosyası okunamadı");
        try {
            String id = Json.al(ham, "id", "");
            String aad = aadMetni(Json.alNesne(ham, "kdf"), id);
            byte[] acik = kutuAc(adayDek, Json.alNesne(ham, "veri"), aad);
            Map<String, Object> v = Json.nesneOku(new String(acik, StandardCharsets.UTF_8));
            if (!VERI_BICIM.equals(Json.al(v, "bicim", ""))) return hata("Kasa içeriği okunamadı");
            this.dek = adayDek.clone();
            this.veri = v;
            this.dosyaHam = ham;
            this.kilitli = false;
            this.hataliDeneme = 0;
            return basarili("Kasa açıldı");
        } catch (Exception e) {
            return hata("Parmak izi anahtarı bu kasayı açmıyor");
        }
    }

    // ============================================================ dosyalar (her tür)
    public synchronized DosyaDepo dosyaDepo() {
        if (dosyaDepo == null) dosyaDepo = new DosyaDepo(new File(dizin, "dosyalar"));
        return dosyaDepo;
    }

    @SuppressWarnings("unchecked")
    private List<Object> dosyaListesi() {
        Object o = veri == null ? null : veri.get("dosyalar");
        if (o instanceof List) return (List<Object>) o;
        List<Object> l = new ArrayList<>();
        if (veri != null) veri.put("dosyalar", l);
        return l;
    }

    public Map<String, Object> dosyalar() {
        if (kilitli) return hata("Kasa kilitli");
        List<Object> l = dosyaListesi();
        List<Object> temiz = new ArrayList<>();
        for (Object o : l) {
            if (o instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) o;
                if (dosyaDepo().varMi(Json.al(m, "id", ""))) temiz.add(m);
            }
        }
        Map<String, Object> r = basarili("");
        r.put("liste", temiz);
        return r;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> dosyaMeta(String id) {
        if (kilitli || !DosyaDepo.idGecerli(id)) return null;
        for (Object o : dosyaListesi()) {
            if (o instanceof Map && id.equals(Json.al((Map<String, Object>) o, "id", ""))) {
                return (Map<String, Object>) o;
            }
        }
        return null;
    }

    /**
     * Bir akışı şifreleyip kasaya dosya olarak ekler (her tür: fotoğraf, video, belge…).
     * Yazdıktan sonra dosyayı baştan sona şifresini çözerek geri okur ve sha256'yı karşılaştırır;
     * tutmazsa dosyayı siler (veri bozuk saklanmaz).
     */
    public Map<String, Object> dosyaEkle(InputStream in, String ad, String mime) {
        if (kilitli) return hata("Kasa kilitli");
        if (in == null) return hata("Dosya okunamadı");
        String id = null;
        try {
            Map<String, Object> meta = dosyaDepo().yaz(in, ad, mime, dek, baslikId());
            id = Json.al(meta, "id", "");
            long boyut = Json.alSayi(meta, "boyut", -1);
            String beklenenSha = Json.al(meta, "sha256", "");

            // --- geri okuma doğrulaması (meta henüz listeye eklenmedi → doğrudan depodan oku) ---
            InputStream geri = dosyaDepo().akis(id, dek, baslikId(), 0, -1);
            if (geri == null) throw new IOException("Doğrulama akışı açılamadı");
            MessageDigest d = Kripto.sha();
            long okunan = 0;
            try {
                byte[] b = new byte[64 * 1024];
                int r;
                while ((r = geri.read(b)) > 0) {
                    d.update(b, 0, r);
                    okunan += r;
                }
            } finally {
                geri.close();
            }
            String geriSha = Kripto.hex(d.digest());
            if (okunan != boyut || !geriSha.equals(beklenenSha)) {
                dosyaDepo().sil(id);
                return hata("Veri doğrulanamadı: dosya bozuk yazılmış olabilir, eklenmedi");
            }

            dosyaListesi().add(meta);
            veriKaydet();
            Map<String, Object> r = basarili("Dosya eklendi: " + Json.al(meta, "ad", ""));
            r.put("dosya", meta);
            r.put("dogrulandi", true);
            return r;
        } catch (Exception e) {
            if (id != null) dosyaDepo().sil(id);
            return hata("Dosya eklenemedi: " + e.getMessage());
        }
    }

    /** Tek dosyanın bütünlüğünü denetler: şifreli parçaları çözüp sha256 ile karşılaştırır. */
    public Map<String, Object> dosyaDogrula(String id) {
        if (kilitli) return hata("Kasa kilitli");
        Map<String, Object> meta = dosyaMeta(id);
        if (meta == null) return hata("Dosya bulunamadı");
        try {
            InputStream geri = dosyaAkis(id);
            if (geri == null) return hata("Dosya açılamadı");
            MessageDigest d = Kripto.sha();
            long okunan = 0;
            try {
                byte[] b = new byte[64 * 1024];
                int r;
                while ((r = geri.read(b)) > 0) {
                    d.update(b, 0, r);
                    okunan += r;
                }
            } finally {
                geri.close();
            }
            boolean tamam = okunan == Json.alSayi(meta, "boyut", -1)
                    && Kripto.hex(d.digest()).equals(Json.al(meta, "sha256", ""));
            Map<String, Object> m = basarili(tamam ? "Dosya sağlam" : "Dosya bozuk");
            m.put("saglam", tamam);
            m.put("id", id);
            m.put("ad", Json.al(meta, "ad", ""));
            return m;
        } catch (Exception e) {
            Map<String, Object> m = hata("Dosya bozuk: " + e.getMessage());
            m.put("saglam", false);
            m.put("id", id);
            m.put("ad", Json.al(meta, "ad", ""));
            return m;
        }
    }

    /** Bütün dosyaların bütünlüğünü denetler. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> butunlukDenetimi() {
        if (kilitli) return hata("Kasa kilitli");
        List<String> bozuk = new ArrayList<>();
        int saglam = 0;
        for (Object o : dosyaListesi()) {
            if (!(o instanceof Map)) continue;
            String id = Json.al((Map<String, Object>) o, "id", "");
            Map<String, Object> r = dosyaDogrula(id);
            if (Json.alBool(r, "saglam", false)) saglam++;
            else bozuk.add(Json.al((Map<String, Object>) o, "ad", id));
        }
        Map<String, Object> m = basarili(bozuk.isEmpty()
                ? ("Bütün dosyalar sağlam (" + saglam + ")")
                : (bozuk.size() + " dosya bozuk"));
        m.put("saglam", saglam);
        m.put("bozuk", bozuk);
        return m;
    }

    public Map<String, Object> dosyaSil(String id) {
        if (kilitli) return hata("Kasa kilitli");
        if (!DosyaDepo.idGecerli(id)) return hata("Dosya kimliği geçersiz");
        List<Object> l = dosyaListesi();
        boolean bulundu = false;
        for (int i = l.size() - 1; i >= 0; i--) {
            Object o = l.get(i);
            if (o instanceof Map && id.equals(Json.al((Map<String, Object>) o, "id", ""))) {
                l.remove(i);
                bulundu = true;
            }
        }
        if (!bulundu) return hata("Dosya bulunamadı");
        dosyaDepo().sil(id);
        try {
            veriKaydet();
        } catch (Exception e) {
            return hata("Silinemedi: " + e.getMessage());
        }
        return basarili("Dosya silindi");
    }

    /** Şifresi çözülen dosya akışı (HTTP üzerinden göstermek için). Kilitliyse null. */
    public InputStream dosyaAkis(String id) {
        return dosyaAkis(id, 0L, -1L);
    }

    /** [bas, son) aralığının şifresi çözülen akışı; son < 0 → dosya sonuna kadar. */
    public InputStream dosyaAkis(String id, long bas, long son) {
        if (kilitli || dosyaMeta(id) == null) return null;
        try {
            return dosyaDepo().akis(id, dek, baslikId(), bas, son);
        } catch (Exception e) {
            return null;
        }
    }

    /** Dosyayı şifresini çözerek hedefe yazar (açma / dışa aktarma). */
    public long dosyaCoz(String id, java.io.OutputStream out) throws IOException {
        if (kilitli || dosyaMeta(id) == null) throw new IOException("Dosya yok ya da kasa kilitli");
        return dosyaDepo().coz(id, out, dek, baslikId());
    }

    // ============================================================ kayıtlar
    @SuppressWarnings("unchecked")
    private List<Object> kayitListesi() {
        Object o = veri == null ? null : veri.get("kayitlar");
        if (o instanceof List) return (List<Object>) o;
        List<Object> l = new ArrayList<>();
        if (veri != null) veri.put("kayitlar", l);
        return l;
    }

    public Map<String, Object> kayitlar() {
        if (kilitli) return hata("Kasa kilitli");
        Map<String, Object> m = basarili("");
        m.put("liste", kayitListesi());
        return m;
    }

    public Map<String, Object> kayitKaydet(Map<String, Object> g) {
        if (kilitli) return hata("Kasa kilitli");
        List<Object> liste = kayitListesi();
        String id = Json.al(g, "id", "");
        long simdi = System.currentTimeMillis();
        Map<String, Object> kayit = null;
        for (Object o : liste) {
            if (o instanceof Map && id.equals(Json.al((Map<String, Object>) o, "id", ""))) {
                kayit = (Map<String, Object>) o;
                break;
            }
        }
        boolean yeni = kayit == null;
        if (yeni) {
            if (id.isEmpty()) id = Kripto.hex(Kripto.rastgele(8));
            kayit = new LinkedHashMap<>();
            kayit.put("id", id);
            kayit.put("olusturma", simdi);
            kayit.put("sifreTarihi", simdi);
            liste.add(kayit);
        }
        String eskiSifre = Json.al(kayit, "sifre", "");
        String ad = Json.al(g, "ad", "").trim();
        if (ad.isEmpty()) return hata("Kayıt adı boş olamaz");
        kayit.put("tip", Json.al(g, "tip", "giris"));
        kayit.put("ad", ad);
        kayit.put("kullanici", Json.al(g, "kullanici", ""));
        kayit.put("sifre", Json.al(g, "sifre", ""));
        kayit.put("url", Json.al(g, "url", ""));
        kayit.put("not", Json.al(g, "not", ""));
        kayit.put("totp", Json.al(g, "totp", ""));
        kayit.put("etiket", Json.al(g, "etiket", ""));
        if (!eskiSifre.equals(Json.al(kayit, "sifre", ""))) kayit.put("sifreTarihi", simdi);
        kayit.put("guncelleme", simdi);
        try {
            veriKaydet();
        } catch (Exception e) {
            return hata("Kaydedilemedi: " + e.getMessage());
        }
        Map<String, Object> m = basarili(yeni ? "Kayıt eklendi" : "Kayıt güncellendi");
        m.put("id", id);
        return m;
    }

    public Map<String, Object> kayitSil(String id) {
        if (kilitli) return hata("Kasa kilitli");
        List<Object> liste = kayitListesi();
        boolean bulundu = false;
        for (int i = liste.size() - 1; i >= 0; i--) {
            Object o = liste.get(i);
            if (o instanceof Map && id.equals(Json.al((Map<String, Object>) o, "id", ""))) {
                liste.remove(i);
                bulundu = true;
            }
        }
        if (!bulundu) return hata("Kayıt bulunamadı");
        try {
            veriKaydet();
        } catch (Exception e) {
            return hata("Silinemedi: " + e.getMessage());
        }
        return basarili("Kayıt silindi");
    }

    // ============================================================ parola değiştirme
    public Map<String, Object> sifreDegistir(String eski, String yeni) {
        if (kilitli || dosyaHam == null) return hata("Kasa kilitli");
        if (yeni == null || yeni.length() < EN_AZ_PAROLA) {
            return hata("Yeni parola en az " + EN_AZ_PAROLA + " karakter olmalı");
        }
        try {
            Map<String, Object> kdf = Json.alNesne(dosyaHam, "kdf");
            String id = Json.al(dosyaHam, "id", "");
            String aad = aadMetni(kdf, id);
            byte[] mk = Kripto.argon2id(eski == null ? new char[0] : eski.toCharArray(),
                    Kripto.b64c(Json.al(kdf, "tuz", "")),
                    (int) Json.alSayi(kdf, "bellek", BELLEK_KIB),
                    (int) Json.alSayi(kdf, "tur", TUR),
                    (int) Json.alSayi(kdf, "paralel", PARALEL));
            byte[] kekEski = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
            kutuAc(kekEski, Json.alNesne(dosyaHam, "kek"), aad);
            Kripto.sifirla(mk);
            Kripto.sifirla(kekEski);
        } catch (Exception e) {
            return hata("Mevcut parola yanlış");
        }
        if (imhaDek(dosyaHam, yeni) != null) {
            return hata("Yeni parola imha parolasıyla aynı olamaz");
        }
        try {
            String id = Json.al(dosyaHam, "id", "");
            byte[] tuz = Kripto.rastgele(16);
            byte[] mk = Kripto.argon2id(yeni.toCharArray(), tuz, BELLEK_KIB, TUR, PARALEL);
            byte[] kek = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
            Map<String, Object> kdf = Json.nesne("ad", "argon2id", "bellek", BELLEK_KIB,
                    "tur", TUR, "paralel", PARALEL, "tuz", Kripto.b64(tuz));
            String yeniAad = aadMetni(kdf, id);
            dosyaHam.put("kdf", kdf);
            dosyaHam.put("kek", kutuYap(kek, dek, yeniAad));
            // veri yeni AAD ile yeniden şifrelenir; kurtarma kutusu AAD'ı salt içermediği için geçerli kalır
            veriKaydet();
            Kripto.sifirla(mk);
            Kripto.sifirla(kek);
            return basarili("Parola değiştirildi");
        } catch (Exception e) {
            return hata("Parola değiştirilemedi: " + e.getMessage());
        }
    }

    // ============================================================ yedek
    public Map<String, Object> yedekMetni() {
        if (kilitli) return hata("Kasa kilitli");
        try {
            byte[] b = okuBayt(dosya);
            Map<String, Object> m = basarili("");
            m.put("icerik", new String(b, StandardCharsets.UTF_8));
            m.put("ad", "OX-Kasa-yedek-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                    .format(new java.util.Date()) + ".oxkasa");
            return m;
        } catch (Exception e) {
            return hata("Yedek okunamadı: " + e.getMessage());
        }
    }

    public Map<String, Object> yedekYukle(String icerik) {
        if (icerik == null || icerik.trim().isEmpty()) return hata("Dosya boş");
        Map<String, Object> ham = Json.nesneOku(icerik);
        if (!BICIM.equals(Json.al(ham, "bicim", ""))) return hata("Bu bir OX Kasa yedeği değil");
        if (Json.alNesne(ham, "kdf").isEmpty() || Json.alNesne(ham, "kek").isEmpty()
                || Json.alNesne(ham, "veri").isEmpty()) {
            return hata("Yedek eksik ya da bozuk");
        }
        try {
            diskeYaz(ham);
        } catch (Exception e) {
            return hata("Yedek yazılamadı: " + e.getMessage());
        }
        Kripto.sifirla(dek);
        dek = null;
        veri = null;
        dosyaHam = null;
        kilitli = true;
        return basarili("Yedek yüklendi. Kilitlendi; yedeğin parolasıyla aç.");
    }

    // ============================================================ tam yedek (kasa + dosyalar)
    private File geciciDizin() {
        return dizin;
    }

    private void dosyalariTemizle() {
        File d = new File(dizin, "dosyalar");
        File[] l = d.listFiles();
        if (l != null) {
            for (File f : l) f.delete();
        }
        d.delete();
    }

    /**
     * Tam yedek: şifreli kasa dosyası + şifreli dosya deposu tek zip'te.
     * İçerik zaten şifreli olduğu için zip ek koruma sağlamaz; parola yine gereklidir.
     */
    public Map<String, Object> tamYedekZip() {
        if (kilitli) return hata("Kasa kilitli");
        File hedef = new File(geciciDizin(), "oxkasa-tam-yedek.zip");
        try {
            if (hedef.exists()) hedef.delete();
            try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(
                    new java.io.FileOutputStream(hedef))) {
                z.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
                zipEkle(z, "kasa.oxd", dosya);
                File dd = dosyaDepo().dizin();
                File[] l = dd.listFiles();
                if (l != null) {
                    for (File f : l) {
                        if (f.isFile() && f.getName().matches("[a-f0-9]{16}\\.oxf")) {
                            zipEkle(z, "dosyalar/" + f.getName(), f);
                        }
                    }
                }
            }
            Map<String, Object> r = basarili("");
            r.put("dosya", hedef.getAbsolutePath());
            r.put("boyut", hedef.length());
            r.put("ad", "OX-Kasa-tam-yedek-"
                    + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                    .format(new java.util.Date()) + ".zip");
            return r;
        } catch (Exception e) {
            return hata("Tam yedek oluşturulamadı: " + e.getMessage());
        }
    }

    private static void zipEkle(java.util.zip.ZipOutputStream z, String ad, File f) throws IOException {
        z.putNextEntry(new java.util.zip.ZipEntry(ad));
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[64 * 1024];
            int r;
            while ((r = in.read(b)) > 0) z.write(b, 0, r);
        }
        z.closeEntry();
    }

    /** Tam yedeği (zip) geri yükler: kasa dosyası + dosya deposu değiştirilir, kasa kilitlenir. */
    public Map<String, Object> tamYedekYukle(File zip) {
        if (zip == null || !zip.isFile() || zip.length() < 16) return hata("Yedek dosyası okunamadı");
        if (zip.length() > 4L * 1024 * 1024 * 1024) return hata("Yedek dosyası pek büyük");
        File yeniKasa = new File(dizin, "kasa.oxd.yeni");
        File yeniDosyalar = new File(dizin, "dosyalar.yeni");
        try {
            if (yeniDosyalar.exists()) bosalt(yeniDosyalar);
            yeniDosyalar.mkdirs();
            boolean kasaVar = false;
            int sayi = 0;
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(
                    new java.io.BufferedInputStream(new FileInputStream(zip)))) {
                java.util.zip.ZipEntry e;
                byte[] b = new byte[64 * 1024];
                while ((e = z.getNextEntry()) != null) {
                    if (++sayi > 200000) throw new IOException("Yedekte pek çok girdi var");
                    String ad = e.getName();
                    if ("kasa.oxd".equals(ad)) {
                        try (FileOutputStream o = new FileOutputStream(yeniKasa)) {
                            long t = 0;
                            int r;
                            while ((r = z.read(b)) > 0) {
                                t += r;
                                if (t > 64L * 1024 * 1024) throw new IOException("Kasa dosyası pek büyük");
                                o.write(b, 0, r);
                            }
                        }
                        kasaVar = true;
                    } else if (ad.matches("dosyalar/[a-f0-9]{16}\\.oxf")) {
                        File hedef = new File(yeniDosyalar, ad.substring("dosyalar/".length()));
                        try (FileOutputStream o = new FileOutputStream(hedef)) {
                            long t = 0;
                            int r;
                            while ((r = z.read(b)) > 0) {
                                t += r;
                                o.write(b, 0, r);
                            }
                        }
                    }
                }
            }
            if (!kasaVar) return hata("Yedekte kasa dosyası yok");
            Map<String, Object> ham = dosyaOku(yeniKasa);
            if (ham == null) return hata("Yedekteki kasa dosyası bozuk");
            // yerleştir
            Kripto.sifirla(dek);
            dek = null;
            veri = null;
            dosyaHam = null;
            kilitli = true;
            if (dosya.exists()) dosya.delete();
            if (!yeniKasa.renameTo(dosya)) throw new IOException("Kasa dosyası yazılamadı");
            dosyalariTemizle();
            if (!yeniDosyalar.renameTo(new File(dizin, "dosyalar"))) {
                // rename olmadıysa kopyala
                File hedefDizin = new File(dizin, "dosyalar");
                hedefDizin.mkdirs();
                File[] l = yeniDosyalar.listFiles();
                if (l != null) {
                    for (File f : l) kopyala(f, new File(hedefDizin, f.getName()));
                }
                bosalt(yeniDosyalar);
            }
            yedekDosya.delete();
            new File(dizin, Biyo.DOSYA).delete();
            return basarili("Tam yedek yüklendi. Kilitlendi; parolasıyla aç.");
        } catch (Exception e) {
            return hata("Tam yedek yüklenemedi: " + e.getMessage());
        }
    }

    private static void bosalt(File d) {
        File[] l = d.listFiles();
        if (l != null) {
            for (File f : l) {
                if (f.isDirectory()) bosalt(f);
                f.delete();
            }
        }
        d.delete();
    }

    // ============================================================ kasa silme
    public Map<String, Object> sil(String parola) {
        if (!kurulu()) return hata("Kasa yok");
        Map<String, Object> ham = dosyaOku(dosya);
        if (ham == null) ham = dosyaOku(yedekDosya);
        if (ham == null) return hata("Kasa dosyası okunamadı");
        try {
            Map<String, Object> kdf = Json.alNesne(ham, "kdf");
            String id = Json.al(ham, "id", "");
            String aad = aadMetni(kdf, id);
            byte[] mk = Kripto.argon2id(parola == null ? new char[0] : parola.toCharArray(),
                    Kripto.b64c(Json.al(kdf, "tuz", "")),
                    (int) Json.alSayi(kdf, "bellek", BELLEK_KIB),
                    (int) Json.alSayi(kdf, "tur", TUR),
                    (int) Json.alSayi(kdf, "paralel", PARALEL));
            byte[] kek = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
            kutuAc(kek, Json.alNesne(ham, "kek"), aad);
            Kripto.sifirla(mk);
            Kripto.sifirla(kek);
        } catch (Exception e) {
            return hata("Parola yanlış");
        }
        Kripto.sifirla(dek);
        dek = null;
        veri = null;
        dosyaHam = null;
        kilitli = true;
        dosya.delete();
        yedekDosya.delete();
        gecici.delete();
        dosyalariTemizle();
        File b = new File(dizin, Biyo.DOSYA);
        if (b.exists()) b.delete();
        return basarili("Kasa silindi");
    }

    // ============================================================ iç: çözme
    private void cozVeYukle(Map<String, Object> ham, String parola) throws Exception {
        Map<String, Object> kdf = Json.alNesne(ham, "kdf");
        String id = Json.al(ham, "id", "");
        byte[] tuz = Kripto.b64c(Json.al(kdf, "tuz", ""));
        byte[] mk = Kripto.argon2id(parola.toCharArray(), tuz,
                (int) Json.alSayi(kdf, "bellek", BELLEK_KIB),
                (int) Json.alSayi(kdf, "tur", TUR),
                (int) Json.alSayi(kdf, "paralel", PARALEL));
        byte[] kek = Kripto.hkdf(mk, null, "oxkasa|v1|kek", 32);
        String aad = aadMetni(kdf, id);
        byte[] d;
        try {
            d = kutuAc(kek, Json.alNesne(ham, "kek"), aad);
        } finally {
            Kripto.sifirla(mk);
            Kripto.sifirla(kek);
        }
        if (d == null || d.length != 32) throw new IllegalStateException("DEK boyutu");
        byte[] acik = kutuAc(d, Json.alNesne(ham, "veri"), aad);
        Map<String, Object> v = Json.nesneOku(new String(acik, StandardCharsets.UTF_8));
        if (!VERI_BICIM.equals(Json.al(v, "bicim", ""))) throw new IllegalStateException("veri biçimi");
        this.dek = d;
        this.veri = v;
        this.dosyaHam = ham;
        this.kilitli = false;
    }

    private void veriKaydet() throws IOException {
        if (kilitli || dek == null || veri == null || dosyaHam == null) throw new IOException("Kasa kilitli");
        String aad = aadMetni(Json.alNesne(dosyaHam, "kdf"), Json.al(dosyaHam, "id", ""));
        byte[] acik = Json.yaz(veri).getBytes(StandardCharsets.UTF_8);
        dosyaHam.put("veri", kutuYap(dek, acik, aad));
        diskeYaz(dosyaHam);
    }

    // ============================================================ iç: kutu / dosya
    private static String aadMetni(Map<String, Object> kdf, String id) {
        return "oxkasa|" + SURUM + "|" + id + "|" + Json.al(kdf, "ad", "argon2id")
                + "|" + Json.alSayi(kdf, "bellek", 0)
                + "|" + Json.alSayi(kdf, "tur", 0)
                + "|" + Json.alSayi(kdf, "paralel", 0)
                + "|" + Json.al(kdf, "tuz", "");
    }

    private static String aadKurtarma(String id) {
        return "oxkasa|" + SURUM + "|" + id + "|kurtarma";
    }

    private static String aadImha(String id) {
        return "oxkasa|" + SURUM + "|" + id + "|imha";
    }

    private static Map<String, Object> kutuYap(byte[] anahtar, byte[] acik, String aad) {
        byte[] nonce = Kripto.rastgele(12);
        byte[] ct = Kripto.sifrele(anahtar, nonce, acik, aad.getBytes(StandardCharsets.UTF_8));
        return Json.nesne("nonce", Kripto.b64(nonce), "ct", Kripto.b64(ct));
    }

    private static byte[] kutuAc(byte[] anahtar, Map<String, Object> kutu, String aad) {
        byte[] nonce = Kripto.b64c(Json.al(kutu, "nonce", ""));
        byte[] ct = Kripto.b64c(Json.al(kutu, "ct", ""));
        return Kripto.coz(anahtar, nonce, ct, aad.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean etiketHatasi(Throwable t) {
        for (Throwable x = t; x != null; x = x.getCause()) {
            if (x instanceof AEADBadTagException) return true;
            if (x.getCause() == x) break;
        }
        return false;
    }

    private static Map<String, Object> dosyaOku(File f) {
        try {
            if (!f.exists() || f.length() == 0 || f.length() > 50 * 1024 * 1024) return null;
            Map<String, Object> m = Json.nesneOku(new String(okuBayt(f), StandardCharsets.UTF_8));
            if (!BICIM.equals(Json.al(m, "bicim", ""))) return null;
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    private void diskeYaz(Map<String, Object> ham) throws IOException {
        byte[] b = Json.yaz(ham).getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream o = new FileOutputStream(gecici)) {
            o.write(b);
            o.flush();
            o.getFD().sync();
        }
        if (dosya.exists()) kopyala(dosya, yedekDosya);
        if (!gecici.renameTo(dosya)) {
            kopyala(gecici, dosya);
            gecici.delete();
        }
    }

    private static void kopyala(File kaynak, File hedef) throws IOException {
        try (FileInputStream in = new FileInputStream(kaynak); FileOutputStream out = new FileOutputStream(hedef)) {
            byte[] b = new byte[65536];
            int r;
            while ((r = in.read(b)) > 0) out.write(b, 0, r);
            out.flush();
            out.getFD().sync();
        }
    }

    private static byte[] okuBayt(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(64, f.length()));
            byte[] b = new byte[65536];
            int r;
            while ((r = in.read(b)) > 0) bo.write(b, 0, r);
            return bo.toByteArray();
        }
    }

    // ============================================================ kurtarma kodu
    /** 15 rastgele bayt + 2 bayt denetim → base32 → 4'lü gruplar (28 karakter). */
    public static String kurtarmaKoduUret() {
        byte[] r = Kripto.rastgele(15);
        byte[] ozet = Kripto.sha256(r);
        byte[] govde = Kripto.birlestir(r, new byte[]{ozet[0], ozet[1]});
        return grupla(Kripto.base32(govde));
    }

    private static String grupla(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(s.charAt(i));
        }
        return sb.toString();
    }

    /** Geçerli kurtarma kodundan 15 baytlık sır çıkarır; geçersizse null. */
    public static byte[] kurtarmaKoduCoz(String kod) {
        if (kod == null) return null;
        byte[] b = Kripto.base32Coz(kod);
        if (b == null || b.length != 17) return null;
        byte[] r = Kripto.kes(b, 0, 15);
        byte[] ozet = Kripto.sha256(r);
        if (ozet[0] != b[15] || ozet[1] != b[16]) return null;
        return r;
    }
}
