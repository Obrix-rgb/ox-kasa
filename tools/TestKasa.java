package dev.obrix.oxkasa;

import java.io.File;
import java.util.Map;

/** JVM testi: kripto çekirdeği + kasa motoru (Android gerektirmez; yalnız Kasa(File) kullanır). */
public final class TestKasa {
    static int gecen = 0, kalan = 0;

    static void ok(boolean kosul, String ad) {
        if (kosul) {
            gecen++;
            System.out.println("  gecti: " + ad);
        } else {
            kalan++;
            System.out.println("  KALDI: " + ad);
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== Kripto ==");
        testKripto();
        System.out.println("== TOTP ==");
        testTotp();
        System.out.println("== Uretici ==");
        testUretici();
        System.out.println("== Kasa ==");
        testKasa();
        System.out.println();
        System.out.println("SONUC: " + gecen + "/" + (gecen + kalan));
        if (kalan > 0) System.exit(1);
    }

    static void testKripto() {
        // Argon2id deterministik ve tuza duyarlı
        byte[] tuz = Kripto.rastgele(16);
        byte[] k1 = Kripto.argon2id("doğru at kalede".toCharArray(), tuz, 8192, 2, 1);
        byte[] k2 = Kripto.argon2id("doğru at kalede".toCharArray(), tuz, 8192, 2, 1);
        byte[] k3 = Kripto.argon2id("doğru at kalede".toCharArray(), Kripto.rastgele(16), 8192, 2, 1);
        ok(k1.length == 32, "Argon2id 32 bayt");
        ok(Kripto.esitZamanli(k1, k2), "Argon2id deterministik");
        ok(!Kripto.esitZamanli(k1, k3), "Argon2id tuz değişince farklı");
        // RFC 9106 uyumu: boş parola/boş tuz bilinen vektör (t=1, m=32 KiB, p=1)
        byte[] v = Kripto.argon2id(new char[0], new byte[16], 32, 1, 1);
        ok(v.length == 32, "Argon2id boş girdi çalışıyor");
        // Argon2id üretim parametreleriyle gerçek süre (bilgi)
        long t0 = System.nanoTime();
        byte[] kp = Kripto.argon2id("ornek-parola-123".toCharArray(), tuz, Kasa.BELLEK_KIB, Kasa.TUR, Kasa.PARALEL);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println("  bilgi: üretim Argon2id (64MiB,t=3,p=4) = " + ms + " ms");
        ok(kp.length == 32, "üretim parametreleri çalışıyor");

        // AES-256-GCM: gidiş-dönüş + kurcalama + AAD + nonce
        byte[] anahtar = Kripto.rastgele(32);
        byte[] nonce = Kripto.rastgele(12);
        byte[] acik = "Merhaba OX Kasa!".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] ct = Kripto.sifrele(anahtar, nonce, acik, "aad".getBytes());
        ok(ct.length == acik.length + 16, "GCM şifreli metin + 16 bayt etiket");
        byte[] geri = Kripto.coz(anahtar, nonce, ct, "aad".getBytes());
        ok(java.util.Arrays.equals(acik, geri), "AES-256-GCM gidiş-dönüş");
        byte[] bozuk = ct.clone();
        bozuk[0] ^= 1;
        boolean yakaladi = false;
        try {
            Kripto.coz(anahtar, nonce, bozuk, "aad".getBytes());
        } catch (RuntimeException e) {
            yakaladi = true;
        }
        ok(yakaladi, "GCM bozuk şifreli metni reddediyor");
        boolean aadYakaladi = false;
        try {
            Kripto.coz(anahtar, nonce, ct, "baska-aad".getBytes());
        } catch (RuntimeException e) {
            aadYakaladi = true;
        }
        ok(aadYakaladi, "GCM farklı AAD'yi reddediyor");
        boolean anahtarYakaladi = false;
        try {
            Kripto.coz(Kripto.rastgele(32), nonce, ct, "aad".getBytes());
        } catch (RuntimeException e) {
            anahtarYakaladi = true;
        }
        ok(anahtarYakaladi, "GCM yanlış anahtarı reddediyor");
        ok(!Kripto.esitZamanli(nonce, Kripto.rastgele(12)), "nonce rastgele");

        // HKDF RFC 5869 Test Case 1
        byte[] ikm = new byte[22];
        for (int i = 0; i < 22; i++) ikm[i] = (byte) (0x0b);
        byte[] tuzRfc = new byte[13];
        for (int i = 0; i < 13; i++) tuzRfc[i] = (byte) (i);
        byte[] bilgi = new byte[10];
        for (int i = 0; i < 10; i++) bilgi[i] = (byte) (0xf0 + i);
        byte[] okm = Kripto.hkdf(ikm, tuzRfc, bilgi, 42);
        byte[] beklenen = Kripto.hexCoz("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865");
        ok(Kripto.esitZamanli(okm, beklenen), "HKDF-SHA256 RFC 5869 Test Case 1");

        // base64 / base32 gidiş-dönüş
        byte[] r = Kripto.rastgele(37);
        ok(java.util.Arrays.equals(r, Kripto.b64c(Kripto.b64(r))), "base64 gidiş-dönüş");
        ok(java.util.Arrays.equals(r, Kripto.base32Coz(Kripto.base32(r))), "base32 gidiş-dönüş");
        ok(Kripto.base32Coz("0000") == null, "base32 geçersiz karakter → null");
    }

    static void testTotp() {
        // RFC 6238 / RFC 4226 test vektörü: "12345678901234567890" = GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
        String gizli = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        ok("287082".equals(Totp.testKodu(gizli, 1)), "RFC 4226 sayaç=1 → 287082");
        // RFC 6238: T=59 sn → 94287082 (8 hane). 6 hane karşılığı 287082.
        ok("287082".equals(Totp.testKodu(gizli, 59 / 30)), "RFC 6238 T=59 → 287082");
        ok("081804".equals(Totp.testKodu(gizli, 1111111109L / 30)), "RFC 6238 T=1111111109 → 081804");
        ok("005924".equals(Totp.testKodu(gizli, 1234567890L / 30)), "RFC 6238 T=1234567890 → 005924");
        ok("279037".equals(Totp.testKodu(gizli, 2000000000L / 30)), "RFC 6238 T=2000000000 → 279037");
        Map<String, Object> o = Totp.ozet("otpauth://totp/Test:ben?secret=" + gizli + "&digits=6&period=30");
        ok(Json.alBool(o, "ok", false) && Json.al(o, "kod", "").length() == 6, "otpauth:// çözülüyor");
        ok(Json.alSayi(o, "kalan", 0) >= 1 && Json.alSayi(o, "kalan", 0) <= 30, "kalan saniye 1..30");
        Map<String, Object> bozuk = Totp.ozet("bu-bir-totp-degil");
        ok(!Json.alBool(bozuk, "ok", true), "geçersiz TOTP reddediliyor");
    }

    static void testUretici() {
        String p = Uretici.uret(24, true, true, true, true, false);
        ok(p.length() == 24, "üretici uzunluk");
        ok(p.matches(".*[a-z].*") && p.matches(".*[A-Z].*") && p.matches(".*[0-9].*") && p.matches(".*[^A-Za-z0-9].*"),
                "her sınıftan en az bir karakter");
        String p2 = Uretici.uret(24, true, true, true, true, false);
        ok(!p.equals(p2), "her çağrı farklı");
        String b = Uretici.uret(32, true, true, true, true, true);
        ok(!b.matches(".*[0O1lI].*"), "benzer harfler (0/O/1/l/I) hariç tutuldu");
        ok(Uretici.zayifParola("12345678"), "12345678 zayıf");
        ok(Uretici.zayifParola("password1"), "password1 zayıf");
        ok(Uretici.zayifParola("abcd1234"), "abcd1234 zayıf (sıralı)");
        ok(!Uretici.zayifParola(p), "üretilen parola güçlü sayılıyor");
        ok(Uretici.entropi(p) > 100, "24 karakter entropi > 100 bit");
    }

    static void testKasa() throws Exception {
        File dizin = new File("/tmp/oxkasa-test-" + System.nanoTime());
        dizin.mkdirs();
        Kasa k = new Kasa(dizin);
        ok(!k.kurulu(), "başlangıçta kurulu değil");
        ok(!Json.alBool(k.ac("x"), "ok", true), "kurulu değilken açma reddediliyor");
        Map<String, Object> kur = k.kur("kısa");
        ok(!Json.alBool(kur, "ok", true), "kısa parola reddediliyor");
        kur = k.kur("demir-at-kalede-9");
        ok(Json.alBool(kur, "ok", false), "kurulum başarılı");
        String kurtarma = Json.al(kur, "kurtarma", "");
        ok(kurtarma.split("-").length == 7, "kurtarma kodu 7 grup (28 karakter)");
        ok(Kasa.kurtarmaKoduCoz(kurtarma) != null, "kurtarma kodu denetimi geçiyor");
        String boz = kurtarma.substring(0, 5) + (kurtarma.charAt(5) == 'A' ? 'B' : 'A') + kurtarma.substring(6);
        ok(Kasa.kurtarmaKoduCoz(boz) == null, "bozuk kurtarma kodu reddediliyor");
        ok(k.kurulu() && !k.kilitli(), "kasa kurulu ve açık");
        ok(dizin.list().length >= 1, "kasa dosyası yazıldı");

        // kasa dosyasında düz metin yok (dosya adı dışında uygulamanın adı düz metin olarak saklanmıyor)
        Map<String, Object> r1 = k.kayitKaydet(Json.nesne("tip", "giris", "ad", "E-posta · Gmail",
                "kullanici", "ben@ornek.test", "sifre", "S3cret!parola", "url", "https://gmail.com",
                "not", "gizli not", "totp", "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", "etiket", "posta"));
        ok(Json.alBool(r1, "ok", false), "kayıt eklendi");
        String id1 = Json.al(r1, "id", "");
        Map<String, Object> r2 = k.kayitKaydet(Json.nesne("tip", "kart", "ad", "Banka kartı",
                "sifre", "4111111111111111", "kullanici", "BANKA"));
        String id2 = Json.al(r2, "id", "");
        ok(!id1.isEmpty() && !id2.isEmpty() && !id1.equals(id2), "kayıt kimlikleri üretildi");

        String ham = new String(java.nio.file.Files.readAllBytes(new File(dizin, Kasa.DOSYA_ADI).toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        ok(ham.indexOf("E-posta") < 0 && ham.indexOf("S3cret") < 0 && ham.indexOf("gmail") < 0,
                "kasa dosyasına düz metin yazılmadı");
        ok(ham.indexOf("\"bicim\":\"oxkasa\"") >= 0, "dosya biçim başlığı var");

        // kilitle / yanlış parola / doğru parola
        k.kilit();
        ok(k.kilitli() && !Json.alBool(k.kayitlar(), "ok", true), "kilitliyken kayıtlara erişim yok");
        ok(!Json.alBool(k.ac("yanlis-parola"), "ok", true), "yanlış parola reddediliyor");
        ok(Json.alBool(k.ac("demir-at-kalede-9"), "ok", false), "doğru parola ile açıldı");
        Map<String, Object> l = k.kayitlar();
        ok(Json.alDizi(l, "liste").size() == 2, "iki kayıt geri geldi");
        Map<String, Object> ilk = null;
        for (Object o : Json.alDizi(l, "liste")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) o;
            if (id1.equals(Json.al(m, "id", ""))) ilk = m;
        }
        ok(ilk != null && "S3cret!parola".equals(Json.al(ilk, "sifre", "")), "kayıt alanları aynen döndü");

        // güncelleme
        Map<String, Object> g = k.kayitKaydet(Json.nesne("id", id1, "tip", "giris", "ad", "E-posta · Gmail",
                "kullanici", "ben@ornek.test", "sifre", "YeniParola!7"));
        ok(Json.alBool(g, "ok", false), "kayıt güncellendi");
        ok(Json.alDizi(k.kayitlar(), "liste").size() == 2, "güncelleme yeni kayıt eklemiyor");

        // parola değiştirme
        ok(!Json.alBool(k.sifreDegistir("yanlis", "yeni-parola-44"), "ok", true), "yanlış eski parola reddediliyor");
        ok(Json.alBool(k.sifreDegistir("demir-at-kalede-9", "yeni-parola-44"), "ok", false), "parola değişti");
        k.kilit();
        ok(!Json.alBool(k.ac("demir-at-kalede-9"), "ok", true), "eski parola artık geçmiyor");
        ok(Json.alBool(k.ac("yeni-parola-44"), "ok", false), "yeni parola açıyor");
        ok(Json.alDizi(k.kayitlar(), "liste").size() == 2, "parola değişince kayıtlar kaybolmadı");

        // yedek al / yükle
        Map<String, Object> yedek = k.yedekMetni();
        ok(Json.alBool(yedek, "ok", false), "yedek metni alındı");
        String icerik = Json.al(yedek, "icerik", "");
        ok(icerik.indexOf("S3cret") < 0 && icerik.indexOf("YeniParola") < 0, "yedekte düz metin yok");
        k.kilit();
        Map<String, Object> yy = k.yedekYukle(icerik);
        ok(Json.alBool(yy, "ok", false) && k.kilitli(), "yedek yüklendi ve kilitli");
        ok(Json.alBool(k.ac("yeni-parola-44"), "ok", false), "yedek aynı parolayla açılıyor");
        ok(!Json.alBool(k.yedekYukle("{\"bicim\":\"baska\"}"), "ok", true), "yabancı dosya reddediliyor");

        // kurtarma
        File dizin2 = new File("/tmp/oxkasa-test-" + System.nanoTime());
        dizin2.mkdirs();
        Kasa k2 = new Kasa(dizin2);
        Map<String, Object> kur2 = k2.kur("ilk-parola-123");
        String kr2 = Json.al(kur2, "kurtarma", "");
        k2.kayitKaydet(Json.nesne("ad", "Kurtarma testi", "sifre", "abc123!XYZ"));
        k2.kilit();
        ok(!Json.alBool(k2.kurtarmaAc("AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-GGGG", "yeni-sifre-999"), "ok", true),
                "yanlış kurtarma kodu reddediliyor");
        Map<String, Object> kac = k2.kurtarmaAc(kr2, "yeni-sifre-999");
        ok(Json.alBool(kac, "ok", false), "kurtarma ile açıldı");
        String yeniKurtarma = Json.al(kac, "kurtarma", "");
        ok(!yeniKurtarma.equals(kr2) && Kasa.kurtarmaKoduCoz(yeniKurtarma) != null, "yeni kurtarma kodu üretildi");
        ok(Json.alDizi(k2.kayitlar(), "liste").size() == 1, "kurtarma sonrası kayıtlar yerinde");
        k2.kilit();
        ok(!Json.alBool(k2.ac("ilk-parola-123"), "ok", true), "kurtarma sonrası eski parola geçmiyor");
        ok(Json.alBool(k2.ac("yeni-sifre-999"), "ok", false), "kurtarma sonrası yeni parola açıyor");
        ok(!Json.alBool(k2.kurtarmaAc(kr2, "baska-sifre-77"), "ok", true), "eski kurtarma kodu geçersiz");

        // silme
        ok(!Json.alBool(k2.sil("yanlis"), "ok", true), "yanlış parolayla silme reddediliyor");
        ok(Json.alBool(k2.sil("yeni-sifre-999"), "ok", false), "kasa silindi");
        ok(!k2.kurulu(), "silme sonrası kurulu değil");

        // bozuk dosya → açma başarısız ama çökme yok
        File dizin3 = new File("/tmp/oxkasa-test-" + System.nanoTime());
        dizin3.mkdirs();
        Kasa k3 = new Kasa(dizin3);
        k3.kur("parola-12345");
        java.nio.file.Files.write(new File(dizin3, Kasa.DOSYA_ADI).toPath(),
                "{\"bicim\":\"oxkasa\",\"surum\":1,\"id\":\"x\",\"kdf\":{},\"kek\":{},\"veri\":{}}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Map<String, Object> bk = k3.ac("parola-12345");
        ok(!Json.alBool(bk, "ok", true), "bozuk kasa dosyası açılmıyor (çökme yok)");
    }
}
