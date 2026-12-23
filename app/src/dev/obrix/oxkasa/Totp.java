package dev.obrix.oxkasa;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * RFC 6238 (TOTP) — kasa içindeki 2FA sırlarından kod üretir.
 * Girdi: düz base32 sır ya da tam otpauth:// adresi.
 */
public final class Totp {
    private Totp() {}

    public static final class Ayarlar {
        public byte[] gizli;
        public int hane = 6;
        public int donem = 30;
        public String algoritma = "SHA1";
    }

    /** "otpauth://totp/..." ya da düz base32 metnini çözer; geçersizse null. */
    public static Ayarlar coz(String girdi) {
        if (girdi == null) return null;
        String s = girdi.trim();
        if (s.isEmpty()) return null;
        Ayarlar a = new Ayarlar();
        String gizliMetin = s;
        if (s.toLowerCase().startsWith("otpauth://")) {
            int soru = s.indexOf('?');
            if (soru < 0) return null;
            String sorgu = s.substring(soru + 1);
            gizliMetin = null;
            for (String parca : sorgu.split("&")) {
                int es = parca.indexOf('=');
                if (es <= 0) continue;
                String k = parca.substring(0, es).toLowerCase();
                String v = parca.substring(es + 1);
                try {
                    v = java.net.URLDecoder.decode(v, "UTF-8");
                } catch (Exception ignored) {
                }
                if ("secret".equals(k)) gizliMetin = v;
                else if ("digits".equals(k)) a.hane = Math.max(6, Math.min(8, Integer.parseInt(v)));
                else if ("period".equals(k)) a.donem = Math.max(15, Math.min(120, Integer.parseInt(v)));
                else if ("algorithm".equals(k)) {
                    String u = v.toUpperCase();
                    if (u.startsWith("SHA")) a.algoritma = u;
                }
            }
            if (gizliMetin == null) return null;
        }
        byte[] g = Kripto.base32Coz(gizliMetin.replace(" ", "").replace("-", ""));
        if (g == null || g.length < 10) return null;
        a.gizli = g;
        return a;
    }

    public static String kod(Ayarlar a, long zamanMs) {
        if (a == null) return "";
        long sayac = (zamanMs / 1000L) / a.donem;
        return kodHesapla(a, sayac);
    }

    private static String kodHesapla(Ayarlar a, long sayac) {
        String algo = "Hmac" + (a.algoritma == null ? "SHA1" : a.algoritma);
        try {
            Mac m = Mac.getInstance(algo);
            m.init(new SecretKeySpec(a.gizli, algo));
            byte[] msg = ByteBuffer.allocate(8).putLong(sayac).array();
            byte[] h = m.doFinal(msg);
            int ofset = h[h.length - 1] & 0x0F;
            int ikili = ((h[ofset] & 0x7F) << 24) | ((h[ofset + 1] & 0xFF) << 16)
                    | ((h[ofset + 2] & 0xFF) << 8) | (h[ofset + 3] & 0xFF);
            int mod = 1;
            for (int i = 0; i < a.hane; i++) mod *= 10;
            String s = Integer.toString(ikili % mod);
            while (s.length() < a.hane) s = "0" + s;
            return s;
        } catch (Exception e) {
            return "";
        }
    }

    public static int kalanSaniye(Ayarlar a, long zamanMs) {
        int d = a == null ? 30 : a.donem;
        long sn = (zamanMs / 1000L) % d;
        return (int) (d - sn);
    }

    /** Arayüze dönecek özet: kod + kalan saniye + dönem. */
    public static Map<String, Object> ozet(String girdi) {
        Map<String, Object> m = new LinkedHashMap<>();
        Ayarlar a = coz(girdi);
        if (a == null) {
            m.put("ok", false);
            m.put("hata", "TOTP sırrı okunamadı");
            return m;
        }
        long simdi = System.currentTimeMillis();
        // Saat kaymasına karşı: pencere içindeki kodu da göster (aynı değeri verir)
        String kod = kod(a, simdi);
        m.put("ok", true);
        m.put("kod", kod);
        m.put("kalan", kalanSaniye(a, simdi));
        m.put("donem", a.donem);
        m.put("hane", a.hane);
        return m;
    }

    /** Test/doğrulama için: verilen sayacın kodu. */
    public static String testKodu(String base32Gizli, long sayac) {
        Ayarlar a = new Ayarlar();
        a.gizli = Kripto.base32Coz(base32Gizli);
        return kodHesapla(a, sayac);
    }

    static {
        // Sınıf yüklenirken UTF-8 tablosu hazır olsun (URLDecoder için)
        StandardCharsets.UTF_8.name();
    }
}
