package dev.obrix.oxkasa;

import android.content.Context;
import android.webkit.JavascriptInterface;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * WebView ↔ Java köprüsü:
 *   Android.cagir(metot, argsJson, cbId)  ->  window.__cevap(cbId, sonuc)
 * Java olayları: window.__olay({olay:"...", veri:...})
 *
 * Güncelleme engeli açıkken (Guncelleme.engel) yalnız güncelleme metotları çalışır.
 */
public final class Kopru {
    public interface Yuva {
        void jsCalistir(String kod);
    }

    private final Context ctx;
    private final Kasa kasa;
    private final Yuva yuva;
    private final ExecutorService havuz = Executors.newFixedThreadPool(2);

    public Kopru(Context ctx, Kasa kasa, Yuva yuva) {
        this.ctx = ctx.getApplicationContext();
        this.kasa = kasa;
        this.yuva = yuva;
    }

    @JavascriptInterface
    public void cagir(String metot, String argsJson, String cbId) {
        havuz.execute(new Runnable() {
            @Override
            public void run() {
                Map<String, Object> sonuc;
                try {
                    sonuc = isle(metot, Json.nesneOku(argsJson));
                } catch (Throwable e) {
                    sonuc = Kasa.hata(e.getClass().getSimpleName() + ": " + e.getMessage());
                }
                cevap(cbId, sonuc);
            }
        });
    }

    public void cevap(String cbId, Map<String, Object> sonuc) {
        yuva.jsCalistir("window.__cevap(" + Json.yaz(cbId) + "," + Json.yaz(sonuc) + ")");
    }

    public void olay(String ad, Object veri) {
        yuva.jsCalistir("window.__olay(" + Json.yaz(Json.nesne("olay", ad, "veri", veri)) + ")");
    }

    private static boolean guncellemeIzni(String metot) {
        return "durum".equals(metot) || "uygulamaBilgi".equals(metot)
                || "guncellemeKontrol".equals(metot) || "guncellemeIndir".equals(metot)
                || "guncellemeKur".equals(metot) || "guncellemeAc".equals(metot);
    }

    private Map<String, Object> isle(String metot, Map<String, Object> a) {
        if (Guncelleme.engel && !guncellemeIzni(metot)) {
            return Kasa.hata("Güncelleme gerekli: uygulamayı güncellemeden kullanılamaz");
        }
        String s1 = Json.al(a, "a", "");
        String s2 = Json.al(a, "b", "");
        switch (metot) {
            case "durum": {
                Map<String, Object> m = kasa.durum();
                m.put("engel", Guncelleme.engel);
                return m;
            }
            case "uygulamaBilgi": {
                Map<String, Object> m = Kasa.basarili("");
                m.put("surum", kasa.surumAd());
                m.put("surumKod", kasa.surumKod());
                m.put("kdf", Json.nesne("ad", "argon2id", "bellek", Kasa.BELLEK_KIB,
                        "tur", Kasa.TUR, "paralel", Kasa.PARALEL));
                m.put("sifreleme", "AES-256-GCM");
                m.put("engel", Guncelleme.engel);
                return m;
            }
            case "kur":
                return kasa.kur(s1);
            case "ac":
                return kasa.ac(s1);
            case "kurtarmaAc":
                return kasa.kurtarmaAc(s1, s2);
            case "kilit":
                MainActivity.geciciTemizle(ctx);
                return kasa.kilit();
            case "kayitlar":
                return kasa.kayitlar();
            case "kayitKaydet":
                return kasa.kayitKaydet(Json.alNesne(a, "k"));
            case "kayitSil":
                return kasa.kayitSil(s1);
            case "sifreDegistir":
                return kasa.sifreDegistir(s1, s2);
            case "imhaAyarla":
                return kasa.imhaAyarla(s1);
            case "imhaKaldir":
                return kasa.imhaKaldir();
            case "yedekAl":
                return kasa.yedekMetni();
            case "yedekYukle":
                return kasa.yedekYukle(s1);
            case "tamYedekKaydet":
                return MainActivity.tamYedekKaydetBaslat();
            case "dosyalar":
                return kasa.dosyalar();
            case "dosyaSec":
                return MainActivity.dosyaSecBaslat();
            case "dosyaSil":
                return kasa.dosyaSil(s1);
            case "dosyaAc":
                return MainActivity.dosyaAcBaslat(s1);
            case "dosyaDisariAktar":
                return MainActivity.dosyaDisariAktarBaslat(s1);
            case "biyoDurum":
                return Biyo.durum(ctx, kasa);
            case "biyoEtkinlestir":
                return MainActivity.biyoEtkinlestir();
            case "biyoKapat":
                return Biyo.kapat(ctx);
            case "biyoAc":
                return MainActivity.biyoAc();
            case "kasaDogrula":
                return kasa.butunlukDenetimi();
            case "dosyaDogrula":
                return kasa.dosyaDogrula(s1);
            case "dosyaKaydet":
                return MainActivity.dosyaKaydetBaslat(s1, s2);
            case "yedekAc":
                return MainActivity.dosyaAcBaslat();
            case "kasaSil":
                return kasa.sil(s1);
            case "uret": {
                String sifre = Uretici.uret(
                        (int) Json.alSayi(a, "uzunluk", 20),
                        Json.alBool(a, "buyuk", true),
                        Json.alBool(a, "kucuk", true),
                        Json.alBool(a, "rakam", true),
                        Json.alBool(a, "sembol", true),
                        Json.alBool(a, "benzerHaric", true));
                Map<String, Object> m = Kasa.basarili("");
                m.put("sifre", sifre);
                m.put("entropi", Uretici.entropi(sifre));
                return m;
            }
            case "totp":
                return Totp.ozet(s1);
            case "parolaGuc": {
                Map<String, Object> m = Kasa.basarili("");
                m.put("entropi", Uretici.entropi(s1));
                m.put("zayif", Uretici.zayifParola(s1));
                return m;
            }
            case "ayarOku":
                return ayarOku();
            case "ayarYaz":
                return ayarYaz(a);
            case "pano": {
                int sn = (int) Json.alSayi(a, "b", Ayarlar.al(ctx).panoSn());
                boolean ok = Pano.kopyala(ctx, s1, sn);
                if (!ok) return Kasa.hata("Panoya kopyalanamadı");
                Map<String, Object> m = Kasa.basarili(sn > 0
                        ? "Kopyalandı · " + sn + " sn sonra panodan silinecek"
                        : "Kopyalandı");
                return m;
            }
            case "guncellemeKontrol": {
                Map<String, Object> m = Guncelleme.kontrol(ctx);
                Ayarlar.al(ctx).sonDenetimZamani(System.currentTimeMillis());
                return m;
            }
            case "guncellemeIndir":
                return Guncelleme.indir(ctx, s1);
            case "guncellemeKur":
                return Guncelleme.kur(ctx);
            case "guncellemeAc":
                return Guncelleme.ac(ctx, s1);
            default:
                return Kasa.hata("Bilinmeyen metot: " + metot);
        }
    }

    private Map<String, Object> ayarOku() {
        Map<String, Object> m = Kasa.basarili("");
        m.put("kilitSn", Ayarlar.al(ctx).kilitSn());
        m.put("panoSn", Ayarlar.al(ctx).panoSn());
        m.put("tasi", Ayarlar.al(ctx).tasi());
        m.put("surecKapat", Ayarlar.al(ctx).surecKapat());
        m.put("imha", kasa.imhaVar());
        Map<String, Object> b = Biyo.durum(ctx, kasa);
        m.put("biyo", Json.nesne("var", Json.alBool(b, "var", false), "etkin", Json.alBool(b, "etkin", false)));
        return m;
    }

    private Map<String, Object> ayarYaz(Map<String, Object> a) {
        String k = Json.al(a, "a", "");
        int v = (int) Json.alSayi(a, "b", 0);
        if ("kilitSn".equals(k)) Ayarlar.al(ctx).kilitSn(v);
        else if ("panoSn".equals(k)) Ayarlar.al(ctx).panoSn(v);
        else if ("tasi".equals(k)) Ayarlar.al(ctx).tasi(Json.alBool(a, "b", true));
        else if ("surecKapat".equals(k)) Ayarlar.al(ctx).surecKapat(Json.alBool(a, "b", true));
        else return Kasa.hata("Bilinmeyen ayar: " + k);
        return ayarOku();
    }
}
