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
        System.out.println("== Dosyalar (şifreli dosya deposu) ==");
        testDosyalar();
        System.out.println("== İmha parolası ==");
        testImha();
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

    static byte[] rastgeleBayt(int n, long tohum) {
        byte[] b = new byte[n];
        java.util.Random r = new java.util.Random(tohum);
        r.nextBytes(b);
        return b;
    }

    static boolean esitAralik(byte[] tam, long bas, long son, byte[] parca) {
        long b = Math.max(0, Math.min(bas, tam.length));
        long s = son < 0 || son > tam.length ? tam.length : Math.max(b, son);
        int u = (int) (s - b);
        if (parca.length != u) return false;
        for (int i = 0; i < u; i++) {
            if (parca[i] != tam[(int) (b + i)]) return false;
        }
        return true;
    }

    static byte[] hepsi(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[65536];
        int r;
        while ((r = in.read(b)) > 0) bo.write(b, 0, r);
        in.close();
        return bo.toByteArray();
    }

    static void testImha() throws Exception {
        File dizin = new File("/tmp/oxkasa-imha-" + System.nanoTime());
        dizin.mkdirs();
        Kasa k = new Kasa(dizin);
        Map<String, Object> kur = k.kur("ana-parola-123");
        ok(Json.alBool(kur, "ok", false), "kasa kuruldu (imha testi)");
        ok(!k.imhaVar(), "imha parolası başta yok");

        Map<String, Object> r = k.kayitKaydet(Json.nesne("tip", "giris", "ad", "E-posta",
                "kullanici", "a@b.c", "sifre", "S3cret!"));
        ok(Json.alBool(r, "ok", false), "kayıt eklendi (imha testi)");
        byte[] foto = rastgeleBayt(100000, 9);
        Map<String, Object> e = k.dosyaEkle(new java.io.ByteArrayInputStream(foto), "foto.jpg", "image/jpeg");
        ok(Json.alBool(e, "ok", false), "dosya eklendi (imha testi)");
        ok(Json.alDizi(k.dosyalar(), "liste").size() == 1, "1 dosya var (imha testi)");

        ok(!Json.alBool(k.imhaAyarla("ana-parola-123"), "ok", true), "imha parolası ana parolayla aynı olamaz");
        ok(!Json.alBool(k.imhaAyarla("kisa"), "ok", true), "kısa imha parolası reddedildi");
        ok(Json.alBool(k.imhaAyarla("imha-parola-456"), "ok", false), "imha parolası ayarlandı");
        ok(k.imhaVar(), "imhaVar true");

        String ham = new String(java.nio.file.Files.readAllBytes(new File(dizin, "kasa.oxd").toPath()), "UTF-8");
        ok(ham.indexOf("imha-parola-456") < 0, "imha parolası diskte düz metin değil");
        ok(ham.indexOf("\"imha\"") >= 0, "kasa dosyasında imha kutusu var");

        ok(Json.alBool(k.sifreDegistir("ana-parola-123", "ana-parola-789"), "ok", false),
                "ana parola değişti (imha kutusu geçerli kalmalı)");

        k.kilit();
        ok(!Json.alBool(k.ac("imha-parola-456e"), "ok", true), "yanlış parola reddedildi (imha testi)");

        Map<String, Object> imhaAc = k.ac("imha-parola-456");
        ok(Json.alBool(imhaAc, "ok", false), "imha parolasıyla kasa açıldı");
        ok(Json.alBool(imhaAc, "imha", false), "sonuç imha işaretli");
        ok(Json.alSayi(imhaAc, "silinen", -1) == 1, "1 dosya silindi");
        ok(Json.alDizi(k.dosyalar(), "liste").size() == 0, "dosya listesi boş");
        File dd = new File(dizin, "dosyalar");
        ok(dd.listFiles() == null || dd.listFiles().length == 0, "dosyalar dizini boş");
        ok(Json.alDizi(k.kayitlar(), "liste").size() == 1, "kayıtlar aynen duruyor");

        Map<String, Object> e2 = k.dosyaEkle(new java.io.ByteArrayInputStream(rastgeleBayt(1000, 3)),
                "yeni.bin", "application/octet-stream");
        ok(Json.alBool(e2, "ok", false), "imha sonrası yeni dosya eklenebiliyor");
        ok(!Json.alBool(k.sifreDegistir("ana-parola-789", "imha-parola-456"), "ok", true),
                "ana parola imha parolası yapılamaz");

        ok(Json.alBool(k.imhaKaldir(), "ok", false), "imha parolası kaldırıldı");
        ok(!k.imhaVar(), "imhaVar false (kaldırıldı)");
        k.kilit();
        ok(!Json.alBool(k.ac("imha-parola-456"), "ok", true), "kaldırılan imha parolası artık açmıyor");
        ok(Json.alBool(k.ac("ana-parola-789"), "ok", false), "ana parola hâlâ açıyor");
    }

    static void testDosyalar() throws Exception {
        File dizin = new File("/tmp/oxkasa-test-" + System.nanoTime());
        dizin.mkdirs();
        Kasa k = new Kasa(dizin);
        Map<String, Object> kur = k.kur("dosya-parola-123");
        ok(Json.alBool(kur, "ok", false), "kasa kuruldu (dosya testi)");

        // 2.5 MB → 3 parça
        byte[] foto = rastgeleBayt(2 * 1024 * 1024 + 512 * 1024, 42);
        Map<String, Object> e1 = k.dosyaEkle(new java.io.ByteArrayInputStream(foto), "tatil fotoğrafı.jpg", "image/jpeg");
        ok(Json.alBool(e1, "ok", false), "fotoğraf eklendi");
        Map<String, Object> m1 = Json.alNesne(e1, "dosya");
        String id1 = Json.al(m1, "id", "");
        ok(DosyaDepo.idGecerli(id1), "dosya kimliği 16 haneli hex");
        ok(Json.alSayi(m1, "boyut", 0) == foto.length, "meta boyut doğru");
        ok(Kripto.hex(Kripto.sha256(foto)).equals(Json.al(m1, "sha256", "")), "meta sha256 doğru");
        ok(DosyaDepo.idGecerli(id1) && new File(new File(dizin, "dosyalar"), id1 + ".oxf").isFile(), ".oxf dosyası yazıldı");

        // düz metin sızıntısı yok (ilk 4 KB'lık parça deseni diskte bulunmamalı)
        byte[] disk = java.nio.file.Files.readAllBytes(new File(new File(dizin, "dosyalar"), id1 + ".oxf").toPath());
        String diskMetin = new String(disk, "ISO-8859-1");
        String acikMetin = new String(foto, 0, 4096, "ISO-8859-1");
        ok(diskMetin.indexOf(acikMetin) < 0, "dosya içeriği diskte düz metin değil");
        ok(diskMetin.indexOf("tatil") < 0, "dosya adı diskte düz metin değil");

        // akışla geri oku
        byte[] geri = hepsi(k.dosyaAkis(id1));
        ok(java.util.Arrays.equals(foto, geri), "dosya akışla birebir geri okundu (3 parça)");

        // dosyaCoz (OutputStream)
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        k.dosyaCoz(id1, bo);
        ok(java.util.Arrays.equals(foto, bo.toByteArray()), "dosyaCoz birebir aynı");

        // ---- aralık (Range) okuma: video oynatma / kesintisiz akış için ----
        ok(esitAralik(foto, 0, 100, hepsi(k.dosyaAkis(id1, 0, 100))), "aralık 0..100 birebir");
        ok(esitAralik(foto, 0, 1, hepsi(k.dosyaAkis(id1, 0, 1))), "aralık tek bayt 0..1");
        int sinir = DosyaDepo.PARCA;
        ok(esitAralik(foto, sinir - 10, sinir + 10, hepsi(k.dosyaAkis(id1, sinir - 10, sinir + 10))),
                "parça sınırını kesen aralık (1 MiB ± 10) birebir");
        ok(esitAralik(foto, sinir + 5000, sinir + 200000, hepsi(k.dosyaAkis(id1, sinir + 5000, sinir + 200000))),
                "ikinci parçanın içinden aralık birebir");
        ok(esitAralik(foto, 2L * sinir + 7, foto.length, hepsi(k.dosyaAkis(id1, 2L * sinir + 7, foto.length))),
                "son parça ortasından sona kadar birebir");
        ok(esitAralik(foto, 1L * sinir, -1, hepsi(k.dosyaAkis(id1, 1L * sinir, -1))),
                "1 MiB'den sonuna kadar (son<0) birebir");
        ok(hepsi(k.dosyaAkis(id1, foto.length, foto.length)).length == 0, "dosya sonunda boş aralık");
        ok(hepsi(k.dosyaAkis(id1, foto.length + 5000, foto.length + 6000)).length == 0,
                "dosya dışı aralık boş döner");

        // ---- bütünlük ----
        Map<String, Object> dg = k.dosyaDogrula(id1);
        ok(Json.alBool(dg, "saglam", false), "dosyaDogrula: sağlam");
        Map<String, Object> bu = k.butunlukDenetimi();
        ok(Json.alBool(bu, "ok", false) && Json.alDizi(bu, "bozuk").size() == 0
                && Json.alSayi(bu, "saglam", 0) == 1, "butunlukDenetimi: 1 sağlam, 0 bozuk");

        // ikinci dosya (küçük, tek parça, farklı mime)
        byte[] video = rastgeleBayt(3000, 7);
        Map<String, Object> e2 = k.dosyaEkle(new java.io.ByteArrayInputStream(video), "kayıt.mp4", "video/mp4");
        String id2 = Json.al(Json.alNesne(e2, "dosya"), "id", "");
        ok(Json.alBool(e2, "ok", false) && !id2.equals(id1), "ikinci dosya (video) eklendi");
        ok(Json.alDizi(k.dosyalar(), "liste").size() == 2, "dosyalar listesi 2 kayıt");
        ok(k.dosyaMeta("0000000000000000") == null, "olmayan dosya meta null");
        ok(k.dosyaAkis("olmayan") == null, "geçersiz id akış null");

        // kurcalama tespiti bütünlük denetiminde de görünür
        {
            File f1b = new File(new File(dizin, "dosyalar"), id1 + ".oxf");
            byte[] asil = java.nio.file.Files.readAllBytes(f1b.toPath());
            byte[] bozukKopya = asil.clone();
            bozukKopya[asil.length - 30] ^= 0x01;
            java.nio.file.Files.write(f1b.toPath(), bozukKopya);
            Map<String, Object> bu2 = k.butunlukDenetimi();
            ok(Json.alDizi(bu2, "bozuk").size() == 1 && Json.alSayi(bu2, "saglam", -1) == 1
                    && Json.al(bu2, "mesaj", "").indexOf("bozuk") >= 0,
                    "bozulmuş dosya bütünlük denetiminde yakalanıyor");
            ok(!Json.alBool(k.dosyaDogrula(id1), "saglam", true), "dosyaDogrula: bozuk");
            java.nio.file.Files.write(f1b.toPath(), asil);
        }

        // kurcalama: .oxf içinde bir baytı çevir → okuma başarısız
        File f1 = new File(new File(dizin, "dosyalar"), id1 + ".oxf");
        byte[] bozuk = java.nio.file.Files.readAllBytes(f1.toPath());
        bozuk[bozuk.length - 5] ^= 0x01;
        java.nio.file.Files.write(f1.toPath(), bozuk);
        boolean yakaladi = false;
        try {
            hepsi(k.dosyaAkis(id1));
        } catch (Exception ex) {
            yakaladi = true;
        }
        ok(yakaladi, "kurcalanmış dosya parçası reddedildi");

        // eksik dosya: başlıktaki toplam korunurken dosya kısaltılır → hata
        byte[] tam = java.nio.file.Files.readAllBytes(f1.toPath());
        java.nio.file.Files.write(f1.toPath(), java.util.Arrays.copyOf(tam, tam.length / 2));
        boolean eksikYakaladi = false;
        try {
            hepsi(k.dosyaAkis(id1));
        } catch (Exception ex) {
            eksikYakaladi = true;
        }
        ok(eksikYakaladi, "eksik (kesilmiş) dosya reddedildi");

        // silme
        Map<String, Object> sil = k.dosyaSil(id1);
        ok(Json.alBool(sil, "ok", false), "dosya silindi");
        ok(!f1.exists() && Json.alDizi(k.dosyalar(), "liste").size() == 1, "silinen dosyanın .oxf'i ve meta kaydı gitti");
        ok(!Json.alBool(k.dosyaSil(id1), "ok", true), "olmayan dosya silme reddedildi");

        // ---- tam yedek (zip) ----
        Map<String, Object> ty = k.tamYedekZip();
        ok(Json.alBool(ty, "ok", false), "tam yedek zip oluşturuldu");
        File zip = new File(Json.al(ty, "dosya", ""));
        ok(zip.isFile() && zip.length() > 1000, "zip dosyası var");
        k.kilit();
        // her şeyi sil, sonra zip'ten geri yükle
        File dd = new File(dizin, "dosyalar");
        File[] l = dd.listFiles();
        if (l != null) for (File x : l) x.delete();
        new File(dizin, Kasa.DOSYA_ADI).delete();
        new File(dizin, Kasa.DOSYA_ADI + ".bak").delete();
        ok(!k.kurulu(), "geri yükleme öncesi kasa yok");
        Map<String, Object> tyy = k.tamYedekYukle(zip);
        ok(Json.alBool(tyy, "ok", false), "tam yedek geri yüklendi");
        ok(k.kurulu() && k.kilitli(), "geri yükleme sonrası kasa kilitli");
        ok(Json.alBool(k.ac("dosya-parola-123"), "ok", false), "tam yedek sonrası parola ile açılıyor");
        ok(Json.alDizi(k.dosyalar(), "liste").size() == 1, "dosya meta kaydı geri geldi");
        byte[] geri2 = hepsi(k.dosyaAkis(id2));
        ok(java.util.Arrays.equals(video, geri2), "dosya içeriği zip'ten birebir geri geldi");

        // ---- parmak izi DEK yolu ----
        byte[] d = k.biyoIcinDek();
        ok(d != null && d.length == 32, "biyoIcinDek 32 bayt");
        k.kilit();
        ok(k.biyoIcinDek() == null, "kilitliyken biyoIcinDek null");
        byte[] yanlis = d.clone();
        yanlis[0] ^= 0x01;
        ok(!Json.alBool(k.biyoIleAc(yanlis), "ok", true), "yanlış DEK ile açma reddedildi");
        ok(k.kilitli(), "yanlış DEK sonrası kilitli kalındı");
        Map<String, Object> bac = k.biyoIleAc(d);
        ok(Json.alBool(bac, "ok", false) && !k.kilitli(), "doğru DEK ile açıldı (parmak izi yolu)");
        ok(Json.alDizi(k.kayitlar(), "liste").size() == 0, "kayıt listesi erişilebilir");

        // kasa silme dosyaları da siler
        Map<String, Object> ks = k.sil("dosya-parola-123");
        ok(Json.alBool(ks, "ok", false), "kasa silindi (dosyalar)");
        File[] kalan = new File(dizin, "dosyalar").listFiles();
        ok(kalan == null || kalan.length == 0, "kasa silinince dosya deposu boşaltıldı");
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
