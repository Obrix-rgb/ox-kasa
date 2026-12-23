package dev.obrix.oxkasa;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Şifreli dosya deposu — kasanın içindeki her tür dosya (fotoğraf, video, belge…).
 *
 * Her dosya 1 MiB'lik parçalara bölünüp AES-256-GCM ile ayrı ayrı şifrelenir.
 * Anahtar: HKDF(DEK, "oxkasa|v1|dosya|<kasaId>") — yalnız kasa açıkken türetilebilir.
 * AAD (parça başına): "oxkasa|dosya|<dosyaId>|<parçaNo>"
 *
 * .oxf biçimi:
 *   "OXF1" (4) | sürüm int | parçaBoyu int | açıkToplam long |
 *   parçalar: [şifreli uzunluk int][12 bayt nonce][şifreli metin + 16 bayt etiket] ...
 */
public final class DosyaDepo {
    public static final int PARCA = 1024 * 1024;
    private static final byte[] BUYUK = {'O', 'X', 'F', '1'};
    private static final int SURUM = 1;
    private static final int BASLIK = 4 + 4 + 4 + 8;   // 20 bayt

    private final File dizin;

    public DosyaDepo(File dizin) {
        this.dizin = dizin;
        if (!dizin.exists()) dizin.mkdirs();
    }

    public File dizin() {
        return dizin;
    }

    public File dosya(String id) {
        return new File(dizin, id + ".oxf");
    }

    public static boolean idGecerli(String id) {
        return id != null && id.matches("[a-f0-9]{16}");
    }

    private static byte[] anahtar(byte[] dek, String kasaId) {
        return Kripto.hkdf(dek, null, "oxkasa|v1|dosya|" + kasaId, 32);
    }

    private static byte[] aad(String dosyaId, int parcaNo) {
        return ("oxkasa|dosya|" + dosyaId + "|" + parcaNo).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ yazma
    /**
     * Akışı şifreleyerek depoya yazar. Dönen meta:
     * {id, ad, mime, boyut, sha256, ts, parca}
     */
    public Map<String, Object> yaz(InputStream in, String ad, String mime, byte[] dek, String kasaId)
            throws IOException {
        String id = Kripto.hex(Kripto.rastgele(8));
        byte[] k = anahtar(dek, kasaId);
        File gecici = new File(dizin, id + ".tmp");
        File hedef = dosya(id);
        MessageDigest sha = Kripto.sha();
        long toplam = 0;
        try (FileOutputStream fos = new FileOutputStream(gecici);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(fos, 128 * 1024))) {
            out.write(BUYUK);
            out.writeInt(SURUM);
            out.writeInt(PARCA);
            out.writeLong(0L);                     // açık toplam — sonda doldurulur
            byte[] parca = new byte[PARCA];
            byte[] buf = new byte[64 * 1024];
            int dol = 0;
            int parcaNo = 0;
            while (true) {
                int r = in.read(buf);
                if (r < 0) break;
                sha.update(buf, 0, r);
                toplam += r;
                int ofset = 0;
                while (ofset < r) {
                    int kopya = Math.min(r - ofset, PARCA - dol);
                    System.arraycopy(buf, ofset, parca, dol, kopya);
                    dol += kopya;
                    ofset += kopya;
                    if (dol == PARCA) {
                        parcaYaz(out, k, id, parca, dol, parcaNo);
                        dol = 0;
                        parcaNo++;
                    }
                }
            }
            if (dol > 0) parcaYaz(out, k, id, parca, dol, parcaNo);
            out.flush();
            fos.getFD().sync();
        } catch (Exception e) {
            gecici.delete();
            Kripto.sifirla(k);
            throw (e instanceof IOException) ? (IOException) e : new IOException("Dosya şifrelenemedi");
        }
        Kripto.sifirla(k);

        // açık toplamı başlığa yaz (offset 12)
        try (RandomAccessFile raf = new RandomAccessFile(gecici, "rw")) {
            raf.seek(12);
            raf.writeLong(toplam);
            raf.getFD().sync();
        }
        if (hedef.exists()) hedef.delete();
        if (!gecici.renameTo(hedef)) {
            gecici.delete();
            throw new IOException("Dosya yazılamadı");
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("ad", ad == null || ad.trim().isEmpty() ? "dosya" : ad.trim());
        m.put("mime", mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
        m.put("boyut", toplam);
        m.put("sha256", Kripto.hex(sha.digest()));
        m.put("ts", System.currentTimeMillis());
        m.put("parca", PARCA);
        return m;
    }

    private void parcaYaz(DataOutputStream out, byte[] anahtar, String id, byte[] parca,
                          int uzunluk, int parcaNo) throws IOException {
        byte[] nonce = Kripto.rastgele(12);
        byte[] ct = Kripto.sifrele(anahtar, nonce, java.util.Arrays.copyOf(parca, uzunluk), aad(id, parcaNo));
        out.writeInt(ct.length);
        out.write(nonce);
        out.write(ct);
    }

    // ------------------------------------------------------------------ okuma
    /** Dosyanın tamamını şifresini çözerek akışa yazar. */
    public long coz(String id, OutputStream out, byte[] dek, String kasaId) throws IOException {
        byte[] k = anahtar(dek, kasaId);
        try {
            ParcaAkis a = new ParcaAkis(dosya(id), k, id);
            a.baslikOku();
            try {
                return akisKopyala(a, out);
            } finally {
                a.close();
            }
        } finally {
            Kripto.sifirla(k);
        }
    }

    /** Parça parça şifre çözen akış (HTTP üzerinden gösterme / dışa aktarma için). */
    public InputStream akis(String id, byte[] dek, String kasaId) throws IOException {
        byte[] k = anahtar(dek, kasaId);
        try {
            ParcaAkis a = new ParcaAkis(dosya(id), k, id);
            a.baslikOku();
            return a;
        } catch (IOException e) {
            Kripto.sifirla(k);
            throw e;
        }
    }

    public void sil(String id) {
        try {
            dosya(id).delete();
        } catch (Throwable ignored) {
        }
    }

    public boolean varMi(String id) {
        return dosya(id).isFile();
    }

    private static long akisKopyala(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[64 * 1024];
        long toplam = 0;
        int r;
        while ((r = in.read(b)) > 0) {
            out.write(b, 0, r);
            toplam += r;
        }
        return toplam;
    }

    /** Diskten sırayla parça okuyup şifresini çözen akış. */
    private static final class ParcaAkis extends InputStream {
        private final RandomAccessFile raf;
        private final byte[] anahtar;
        private final String id;
        private int parcaBoyu = PARCA;
        private long acikToplam;
        private long okunan;                  // açık bayt
        private byte[] tampon = new byte[0];
        private int tamponKonum;
        private int parcaNo;
        private boolean bitti;
        private boolean kapanmis;

        ParcaAkis(File f, byte[] anahtar, String id) throws IOException {
            this.raf = new RandomAccessFile(f, "r");
            this.anahtar = anahtar;
            this.id = id;
        }

        void baslikOku() throws IOException {
            byte[] sihir = new byte[4];
            raf.readFully(sihir);
            for (int i = 0; i < 4; i++) {
                if (sihir[i] != BUYUK[i]) throw new IOException("Dosya biçimi tanınmadı");
            }
            int surum = raf.readInt();
            if (surum != SURUM) throw new IOException("Desteklenmeyen dosya sürümü");
            parcaBoyu = raf.readInt();
            if (parcaBoyu <= 0 || parcaBoyu > 16 * 1024 * 1024) throw new IOException("Parça boyu geçersiz");
            acikToplam = raf.readLong();
            if (acikToplam < 0) throw new IOException("Uzunluk geçersiz");
        }

        private boolean sonrakiParca() throws IOException {
            if (okunan >= acikToplam) {
                bitti = true;
                return false;
            }
            if (kapanmis) throw new IOException("Akış kapandı");
            int ctUzunluk;
            try {
                ctUzunluk = raf.readInt();
            } catch (IOException e) {
                throw new IOException("Dosya eksik (parça başlığı yok)");
            }
            if (ctUzunluk < 16 || ctUzunluk > parcaBoyu + 64) throw new IOException("Parça uzunluğu geçersiz");
            byte[] nonce = new byte[12];
            byte[] ct = new byte[ctUzunluk];
            raf.readFully(nonce);
            raf.readFully(ct);
            byte[] acik;
            try {
                acik = Kripto.coz(anahtar, nonce, ct, aad(id, parcaNo));
            } catch (RuntimeException e) {
                throw new IOException("Parça doğrulanamadı");
            }
            parcaNo++;
            tampon = acik;
            tamponKonum = 0;
            okunan += acik.length;
            if (okunan > acikToplam) throw new IOException("Dosya beklenenden uzun");
            return true;
        }

        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n < 0 ? -1 : (b[0] & 255);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (tamponKonum >= tampon.length) {
                if (bitti) {
                    if (okunan < acikToplam) throw new IOException("Dosya eksik");
                    return -1;
                }
                if (!sonrakiParca()) return -1;
            }
            int kopya = Math.min(len, tampon.length - tamponKonum);
            System.arraycopy(tampon, tamponKonum, b, off, kopya);
            tamponKonum += kopya;
            return kopya;
        }

        @Override
        public void close() {
            kapanmis = true;
            Kripto.sifirla(anahtar);
            try {
                raf.close();
            } catch (IOException ignored) {
            }
        }
    }
}
