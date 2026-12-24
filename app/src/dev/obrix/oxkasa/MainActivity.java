package dev.obrix.oxkasa;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import android.content.ClipData;
import android.content.ContentUris;
import android.database.Cursor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class MainActivity extends Activity implements Kopru.Yuva {
    private static WeakReference<MainActivity> acik = new WeakReference<>(null);

    private WebView web;
    private YerelSunucu sunucu;
    private Kopru kopru;
    private final Handler ana = new Handler(Looper.getMainLooper());
    private volatile boolean arkaPlanda = false;
    /** Dış akış sayacı: seçici / kaydetme / dışa aktarma sürerken otomatik kilidi geciktirir. */
    private static volatile int disari = 0;
    /** Dış uygulamada dosya açık (ACTION_VIEW): dönene kadar kilitlenmez. */
    private static volatile boolean disaGoruntule = false;

    /**
     * Sistem APK kurulum ekranı açıldı: pencere bizim sürecimizdeki ApkProvider üzerinden APK okur,
     * bu yüzden kurulum dönene/kurulana kadar süreç kapatılmaz ve kasa kilitlenmez.
     */
    public static void kurulumEkraniAcildi() {
        disaGoruntule = true;
    }
    /** Süreç kapatma bir kez planlanır (çift çağrıya karşı). */
    private static volatile boolean kapaniyor = false;
    private Runnable kilitGorevi;
    private BroadcastReceiver ekranAlimi;
    private String yerelKok;

    private static volatile String bekleyenKayitIcerik;
    private static volatile String bekleyenKayitAd;
    private static volatile File bekleyenKayitDosya;
    private static volatile String bekleyenDisariId;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        acik = new WeakReference<>(this);

        // Ekran görüntüsü, video kaydı ve son kullanılanlar önizlemesi engellenir
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setStatusBarColor(0xFF07120F);
        getWindow().setNavigationBarColor(0xFF07120F);

        DosyaProvider.acikTemizle(this);
        Guncelleme.temizle(this);          // önceki güncellemeden kalan APK'yı sil

        final Kasa kasa = Kasa.al(this);
        kopru = new Kopru(this, kasa, this);
        Guncelleme.dinleyici = new Guncelleme.Dinleyici() {
            @Override
            public void olay(String ad, Object veri) {
                if (kopru != null) kopru.olay(ad, veri);
            }
        };

        web = new WebView(this);
        web.setBackgroundColor(0xFF07120F);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(false);
        s.setDatabaseEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        s.setSafeBrowsingEnabled(false);
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.addJavascriptInterface(kopru, "Android");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                // Arayüz yalnız kendi yerel sunucumuzdan yüklenir; dış gezinme yok.
                String u = r == null || r.getUrl() == null ? "" : r.getUrl().toString();
                return yerelKok == null || !u.startsWith(yerelKok);
            }
        });

        setContentView(web);

        sunucu = new YerelSunucu(this);
        try {
            sunucu.basla();
            yerelKok = sunucu.url();
            web.loadUrl(yerelKok);
        } catch (Exception e) {
            web.loadData("<h3 style='color:#fff;font-family:sans-serif'>Arayüz yüklenemedi</h3>",
                    "text/html", "utf-8");
        }

        // Ekran kapanınca anında kilitle
        ekranAlimi = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) kilitle("ekran-kapandi");
            }
        };
        try {
            registerReceiver(ekranAlimi, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        } catch (Throwable ignored) {
        }

        guncellemeDenetle(false);
    }

    // ------------------------------------------------------------ güncelleme
    private void guncellemeDenetle(final boolean sessiz) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                Map<String, Object> r = Guncelleme.kontrol(MainActivity.this);
                Ayarlar.al(MainActivity.this).sonDenetimZamani(System.currentTimeMillis());
                if (!Json.alBool(r, "guncel", true) && kopru != null) {
                    kilitle("guncelleme");
                    kopru.olay("guncelleme", r);
                } else if (!sessiz && kopru != null) {
                    kopru.olay("guncelleme", r);
                }
            }
        }, "oxkasa-guncelleme");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------ kilit
    public static void geciciTemizle(Context c) {
        try {
            DosyaProvider.acikTemizle(c);
        } catch (Throwable ignored) {
        }
    }

    private void kilitle(String sebep) {
        try {
            Kasa.al(this).kilit();          // DEK ve açık kayıtlar bellekte sıfırlanır
        } catch (Throwable ignored) {
        }
        geciciTemizle(this);                 // eski sürümden kalan açık kopyalar
        try {
            Biyo.iptalEt();                  // açık parmak izi penceresi varsa iptal
        } catch (Throwable ignored) {
        }
        onbellekTemizle();                   // WebView önbelleği (çözülmüş resim/video kareleri)
        Pano.temizle(this);                  // panoda bizim sırrımız varsa sil
        if (kopru != null) kopru.olay("kilitlendi", sebep == null ? "" : sebep);
        // Uygulamadan çıkışta (arka plana atılma / otomatik kilit) süreci de kapat:
        // Java String'ler ve sayfa önbelleği ancak süreç ölünce bırakılır → "gerçek BFU"ya en yakın hâl.
        boolean cikis = "uygulamadan-cikildi".equals(sebep) || "otomatik".equals(sebep);
        if (cikis && Ayarlar.al(this).surecKapat()) surecKapatPlanla(900L);
    }

    /** Arayüz kilit ekranını çizsin diye kısa bir gecikmeden sonra görevi ve süreci kapatır. */
    private void surecKapatPlanla(long gecikmeMs) {
        if (kapaniyor) return;
        kapaniyor = true;
        ana.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!arkaPlanda) {
                    // kullanıcı bu arada uygulamaya döndü: kapatma
                    kapaniyor = false;
                    return;
                }
                try {
                    finishAndRemoveTask();
                } catch (Throwable t) {
                    try {
                        finish();
                    } catch (Throwable ignored) {
                    }
                }
                ana.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!arkaPlanda) {
                            kapaniyor = false;
                            return;
                        }
                        try {
                            // Aktif thread'lerden bağımsız: süreç tümüyle ölür, heap bırakılır.
                            android.os.Process.killProcess(android.os.Process.myPid());
                        } catch (Throwable ignored) {
                        }
                    }
                }, 250L);
            }
        }, Math.max(200L, gecikmeMs));
    }

    /** Uygulama önbelleğinde çözülmüş içerik kalmasın: WebView önbelleği + artık dosyalar. */
    private void onbellekTemizle() {
        try {
            final WebView w = web;
            if (w != null) {
                ana.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            w.clearCache(true);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        } catch (Throwable ignored) {
        }
        try {
            File c = getCacheDir();
            File[] l = c.listFiles();
            if (l != null) {
                for (File f : l) {
                    if (f.isDirectory()) {
                        if ("acik".equals(f.getName())) bosaltDizin(f);
                    } else if ("geri-yukle.tmp".equals(f.getName())) {
                        f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void bosaltDizin(File d) {
        File[] l = d.listFiles();
        if (l != null) {
            for (File f : l) {
                if (f.isDirectory()) bosaltDizin(f);
                f.delete();
            }
        }
        d.delete();
    }

    private static void disariBasla(final MainActivity a) {
        if (a == null) return;
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                a.disari++;
            }
        });
    }

    private static void disariBitir(final MainActivity a) {
        if (a == null) return;
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (a.disari > 0) a.disari--;
                a.kilitGerekirse();
            }
        });
    }

    private void kilitGerekirse() {
        try {
            if (disari == 0 && !disaGoruntule && arkaPlanda && Ayarlar.al(this).kilitSn() <= 0) {
                kilitle("uygulamadan-cikildi");
            }
        } catch (Throwable ignored) {
        }
    }

    private void kilitZamanla() {
        int sn = Ayarlar.al(this).kilitSn();
        kilitZamanDurdur();
        if (sn <= 0) return;
        kilitGorevi = new Runnable() {
            @Override
            public void run() {
                if (arkaPlanda) kilitle("otomatik");
            }
        };
        ana.postDelayed(kilitGorevi, sn * 1000L);
    }

    private void kilitZamanDurdur() {
        if (kilitGorevi != null) {
            ana.removeCallbacks(kilitGorevi);
            kilitGorevi = null;
        }
    }

    // ------------------------------------------------------------ yaşam döngüsü
    @Override
    protected void onStart() {
        super.onStart();
        arkaPlanda = false;
        kilitZamanDurdur();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;
        arkaPlanda = true;
        // Varsayılan: uygulamadan çıkılınca HEMEN kilitle — DEK bellekten sıfırlanır,
        // önbellek ve pano temizlenir. (Ayarlardan gecikme seçilmişse o süre sonra kilitlenir.)
        int sn = Ayarlar.al(this).kilitSn();
        if (sn <= 0) {
            if (disari == 0 && !disaGoruntule) kilitle("uygulamadan-cikildi");
        } else {
            kilitZamanla();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!Guncelleme.engel) Guncelleme.temizle(this);
        boolean geriDondu = arkaPlanda;
        arkaPlanda = false;
        kilitZamanDurdur();
        if (disaGoruntule) {
            disaGoruntule = false;
            if (geriDondu && disari == 0 && Ayarlar.al(this).kilitSn() <= 0) {
                kilitle("dis-uygulamadan-donus");
            }
        }
        if (Guncelleme.engel && kopru != null) {
            kopru.olay("guncellemeEngel", Json.nesne("engel", true));
        }
        long gecen = System.currentTimeMillis() - Ayarlar.al(this).sonDenetimZamani();
        if (gecen > 5 * 60 * 1000L) guncellemeDenetle(true);
    }

    @Override
    protected void onDestroy() {
        try {
            Kasa.al(this).kilit();
        } catch (Throwable ignored) {
        }
        geciciTemizle(this);
        Pano.temizle(this);
        try {
            if (ekranAlimi != null) unregisterReceiver(ekranAlimi);
        } catch (Throwable ignored) {
        }
        try {
            if (sunucu != null) sunucu.dur();
        } catch (Throwable ignored) {
        }
        Guncelleme.dinleyici = null;
        if (web != null) {
            try {
                web.removeJavascriptInterface("Android");
            } catch (Throwable ignored) {
            }
            web.loadUrl("about:blank");
            web.destroy();
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------ köprü yuvası
    @Override
    public void jsCalistir(final String kod) {
        ana.post(new Runnable() {
            @Override
            public void run() {
                if (web == null) return;
                try {
                    web.evaluateJavascript(kod, null);
                } catch (Exception ignored) {
                }
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("window.__geri?window.__geri():false",
                new android.webkit.ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String deger) {
                        if (!"true".equals(deger)) moveTaskToBack(true);
                    }
                });
    }

    // ------------------------------------------------------------ parmak izi (eşzamansız)
    private static void biyoSonuc(final MainActivity a, final String islem, Map<String, Object> r) {
        if (a == null) return;
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("islem", islem);
        v.put("ok", Json.alBool(r, "ok", false));
        v.put("mesaj", Json.al(r, "mesaj", ""));
        v.put("hata", Json.al(r, "hata", ""));
        v.put("mod", Json.al(r, "mod", ""));
        final Kopru kp = a.kopru;
        if (kp != null) kp.olay("biyoSonuc", v);
    }

    public static Map<String, Object> biyoEtkinlestir() {
        final MainActivity a = acik.get();
        if (a == null) return Biyo.hata("Uygulama açık değil");
        Biyo.etkinlestirAsync(a, Kasa.al(a), new Biyo.Geri() {
            @Override
            public void bitti(Map<String, Object> sonuc) {
                biyoSonuc(a, "etkinlestir", sonuc);
            }
        });
        return Kasa.basarili("Parmak izi isteniyor");
    }

    public static Map<String, Object> biyoAc() {
        final MainActivity a = acik.get();
        if (a == null) return Biyo.hata("Uygulama açık değil");
        Biyo.acAsync(a, Kasa.al(a), new Biyo.Geri() {
            @Override
            public void bitti(Map<String, Object> sonuc) {
                biyoSonuc(a, "ac", sonuc);
            }
        });
        return Kasa.basarili("Parmak izi isteniyor");
    }

    // ------------------------------------------------------------ dosya kaydet / aç
    public static Map<String, Object> dosyaKaydetBaslat(String icerik, String ad) {
        MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        if (icerik == null || icerik.isEmpty()) return Kasa.hata("Kaydedilecek içerik yok");
        bekleyenKayitIcerik = icerik;
        bekleyenKayitDosya = null;
        bekleyenKayitAd = (ad == null || ad.isEmpty()) ? "OX-Kasa-yedek.oxkasa" : ad;
        disariBasla(a);
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/octet-stream");
                    i.putExtra(Intent.EXTRA_TITLE, bekleyenKayitAd);
                    a.startActivityForResult(i, 100);
                } catch (Exception e) {
                    disariBitir(a);
                    if (a.kopru != null) a.kopru.olay("dosyaKaydedildi", Kasa.hata("Kaydetme ekranı açılamadı"));
                }
            }
        });
        return Kasa.basarili("Kaydetme ekranı açıldı");
    }

    public static Map<String, Object> dosyaAcBaslat() {
        final MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        disariBasla(a);
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
                    a.startActivityForResult(i, 101);
                } catch (Exception e) {
                    disariBitir(a);
                    if (a.kopru != null) a.kopru.olay("dosyaIcerik", Kasa.hata("Dosya seçici açılamadı"));
                }
            }
        });
        return Kasa.basarili("Dosya seçici açıldı");
    }

    @Override
    protected void onActivityResult(int istek, int sonuc, Intent veri) {
        super.onActivityResult(istek, sonuc, veri);
        if (istek == 100 && sonuc == RESULT_OK && veri != null && veri.getData() != null) {
            final Uri uri = veri.getData();
            final String icerik = bekleyenKayitIcerik;
            final File zip = bekleyenKayitDosya;
            bekleyenKayitIcerik = null;
            bekleyenKayitDosya = null;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Map<String, Object> m;
                    try {
                        if (zip != null) {
                            try (InputStream in = new FileInputStream(zip);
                                 OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                                if (out == null) throw new IllegalStateException("akış yok");
                                byte[] b = new byte[64 * 1024];
                                int r;
                                while ((r = in.read(b)) > 0) out.write(b, 0, r);
                                out.flush();
                            }
                            m = Kasa.basarili("Tam yedek kaydedildi");
                        } else {
                            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                                if (out == null) throw new IllegalStateException("akış yok");
                                out.write((icerik == null ? "" : icerik).getBytes(StandardCharsets.UTF_8));
                                out.flush();
                            }
                            m = Kasa.basarili("Yedek kaydedildi");
                        }
                    } catch (Exception e) {
                        m = Kasa.hata("Kaydedilemedi: " + e.getMessage());
                    }
                    if (zip != null) {
                        try {
                            zip.delete();
                        } catch (Throwable ignored) {
                        }
                    }
                    if (kopru != null) kopru.olay("dosyaKaydedildi", m);
                    disariBitir(MainActivity.this);
                }
            }, "oxkasa-kaydet").start();
        } else if (istek == 101 && sonuc == RESULT_OK && veri != null && veri.getData() != null) {
            final Uri uri = veri.getData();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Map<String, Object> m;
                    File gecici = new File(getCacheDir(), "geri-yukle.tmp");
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IllegalStateException("akış yok");
                        try (OutputStream out = new FileOutputStream(gecici)) {
                            byte[] b = new byte[65536];
                            int r;
                            long toplam = 0;
                            while ((r = in.read(b)) > 0) {
                                toplam += r;
                                if (toplam > 4L * 1024 * 1024 * 1024) throw new IllegalStateException("dosya pek büyük");
                                out.write(b, 0, r);
                            }
                        }
                    } catch (Exception e) {
                        gecici.delete();
                        if (kopru != null) kopru.olay("dosyaIcerik", Kasa.hata("Dosya okunamadı: " + e.getMessage()));
                        disariBitir(MainActivity.this);
                        return;
                    }
                    try {
                        byte[] ilk = new byte[2];
                        try (InputStream in = new FileInputStream(gecici)) {
                            //noinspection ResultOfMethodCallIgnored
                            in.read(ilk);
                        }
                        boolean zipMi = ilk[0] == 'P' && ilk[1] == 'K';
                        if (zipMi) {
                            Map<String, Object> r = Kasa.al(MainActivity.this).tamYedekYukle(gecici);
                            if (Json.alBool(r, "ok", false)) {
                                geciciTemizle(MainActivity.this);
                            }
                            if (kopru != null) kopru.olay("yedekYuklendi", r);
                        } else {
                            if (gecici.length() > 50L * 1024 * 1024) throw new IllegalStateException("dosya pek büyük");
                            m = Kasa.basarili("");
                            m.put("icerik", new String(java.nio.file.Files.readAllBytes(gecici.toPath()),
                                    StandardCharsets.UTF_8));
                            if (kopru != null) kopru.olay("dosyaIcerik", m);
                        }
                    } catch (Exception e) {
                        if (kopru != null) kopru.olay("yedekYuklendi", Kasa.hata("Yedek yüklenemedi: " + e.getMessage()));
                    } finally {
                        gecici.delete();
                        disariBitir(MainActivity.this);
                    }
                }
            }, "oxkasa-ac").start();
        } else if (istek == 102 && sonuc == RESULT_OK && veri != null) {
            final List<Uri> uriler = new ArrayList<>();
            ClipData cd = veri.getClipData();
            if (cd != null) {
                for (int i = 0; i < cd.getItemCount(); i++) {
                    if (cd.getItemAt(i) != null && cd.getItemAt(i).getUri() != null) uriler.add(cd.getItemAt(i).getUri());
                }
            } else if (veri.getData() != null) {
                uriler.add(veri.getData());
            }
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Map<String, Object> sonuc = Kasa.basarili("");
                    List<Object> eklenen = new ArrayList<>();
                    final List<Uri> eklenenUriler = new ArrayList<>();
                    String ilkHata = null;
                    Kasa kasa = Kasa.al(MainActivity.this);
                    for (Uri u : uriler) {
                        InputStream in = null;
                        try {
                            String ad = dosyaAdi(u);
                            String mime = getContentResolver().getType(u);
                            in = getContentResolver().openInputStream(u);
                            if (in == null) throw new IllegalStateException("akış yok");
                            Map<String, Object> r = kasa.dosyaEkle(in, ad, mime);
                            if (Json.alBool(r, "ok", false)) {
                                eklenen.add(Json.alNesne(r, "dosya"));
                                eklenenUriler.add(u);
                            } else if (ilkHata == null) {
                                ilkHata = Json.al(r, "hata", "Dosya eklenemedi");
                            }
                        } catch (Exception e) {
                            if (ilkHata == null) ilkHata = e.getMessage() == null ? "Dosya eklenemedi" : e.getMessage();
                        } finally {
                            try {
                                if (in != null) in.close();
                            } catch (Exception ignored) {
                            }
                        }
                    }
                    sonuc.put("liste", eklenen);
                    if (eklenen.isEmpty() && ilkHata != null) {
                        sonuc = Kasa.hata(ilkHata);
                    }
                    if (kopru != null) kopru.olay("dosyalarEklendi", sonuc);
                    // "Taşı": kasaya alınan dosyaların orijinallerini cihazdan sil (kullanıcı onayıyla).
                    // orijinalSil bitince disariBitir çağırır; çağırmazsak burada çağır.
                    if (!eklenenUriler.isEmpty() && Ayarlar.al(MainActivity.this).tasi()) {
                        orijinalSil(eklenenUriler);
                    } else {
                        disariBitir(MainActivity.this);
                    }
                }
            }, "oxkasa-dosya-ekle").start();
        } else if (istek == 103 && sonuc == RESULT_OK && veri != null && veri.getData() != null) {
            final Uri uri = veri.getData();
            final String id = bekleyenDisariId;
            bekleyenDisariId = null;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Map<String, Object> m;
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                        if (out == null) throw new IllegalStateException("akış yok");
                        Kasa.al(MainActivity.this).dosyaCoz(id, out);
                        out.flush();
                        m = Kasa.basarili("Dosya dışa aktarıldı");
                    } catch (Exception e) {
                        m = Kasa.hata("Dışa aktarılamadı: " + e.getMessage());
                    }
                    if (kopru != null) kopru.olay("dosyaDisaAktarildi", m);
                    disariBitir(MainActivity.this);
                }
            }, "oxkasa-disari").start();
        } else if (istek == 104) {
            final boolean onay = sonuc == RESULT_OK;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    silmeOnayBitti(onay);
                }
            }, "oxkasa-sil-onay").start();
        } else if (istek >= 100 && istek <= 103 && sonuc != RESULT_OK) {
            // seçici / kaydetme iptal edildi: bekleyen akışı bırak ve sayacı düşür
            bekleyenKayitIcerik = null;
            bekleyenKayitDosya = null;
            bekleyenDisariId = null;
            disariBitir(MainActivity.this);
        }
    }

    // ------------------------------------------------------------ "Taşı": orijinalleri sil
    private static final Object SILME_KILIT = new Object();
    private static final List<Uri> SILME_URILER = new ArrayList<>();

    /**
     * Picker'dan gelen SAF URI'sini MediaStore URI'sine çevirir — yalnız MediaStore öğeleri
     * (galeri fotoğraf/video/ses) sistem onay penceresiyle silinebilir.
     *   content://media/...                        → aynen
     *   *.media.documents/document/image%3A123     → MediaStore.getMediaUri (API 29+), yoksa docId ayrıştırma
     *   diğer belgeler (Downloads, ExternalStorage) → null (SAF deleteDocument ile silinir)
     */
    private Uri medyaUri(Uri u) {
        if (u == null || u.getAuthority() == null) return null;
        String auth = u.getAuthority();
        if ("media".equals(auth)) return u;
        if (!auth.endsWith(".media.documents") && !"com.android.providers.media.documents".equals(auth)) return null;
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Uri m = MediaStore.getMediaUri(this, u);
                if (m != null) return m;
            } catch (Throwable ignored) {
            }
        }
        try {
            String docId = DocumentsContract.getDocumentId(u);
            int iki = docId.indexOf(':');
            if (iki <= 0) return null;
            String tur = docId.substring(0, iki);
            String id = docId.substring(iki + 1);
            if (!id.matches("\\d+")) return null;
            long sayi = Long.parseLong(id);
            if ("image".equals(tur)) return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, sayi);
            if ("video".equals(tur)) return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, sayi);
            if ("audio".equals(tur)) return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, sayi);
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** URI hâlâ erişilebilir mi? (silinip silinmediğini doğrulamak için) */
    private boolean halaVar(Uri u) {
        if (u == null) return false;
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            return c != null && c.getCount() > 0;
        } catch (Throwable t) {
            return false;   // erişim yok → silinmiş kabul edilir
        }
    }

    /** SAF belgesini siler (yazma izni gerekir); olmazsa ContentResolver.delete dener. */
    private boolean belgeSil(Uri u) {
        try {
            if (DocumentsContract.deleteDocument(getContentResolver(), u)) return true;
        } catch (Throwable ignored) {
        }
        try {
            return getContentResolver().delete(u, null, null) > 0;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private int dogrudanSil(List<Uri> uriler) {
        int n = 0;
        for (Uri u : uriler) {
            try {
                if (getContentResolver().delete(u, null, null) > 0) n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    /**
     * Kasaya alınan dosyaların orijinallerini cihazdan siler.
     *  - Galeri medyası (MediaStore): API 30+ sistem onay penceresi (MediaStore.createDeleteRequest)
     *  - Belge/saf dosyalar (Downloads, Internal storage…): DocumentsContract.deleteDocument (yazma izniyle)
     *  - Sonuç her durumda URI sorgulanarak DOĞRULANIR; disariBitir bu iş bitince çağrılır.
     */
    private void orijinalSil(final List<Uri> uriler) {
        if (uriler == null || uriler.isEmpty()) {
            disariBitir(this);
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Uri> medya = new ArrayList<>();
                final List<Uri> belge = new ArrayList<>();
                for (Uri u : uriler) {
                    Uri m = medyaUri(u);
                    if (m != null) medya.add(m);
                    else belge.add(u);
                }
                belgeSilListesi(belge);

                if (!medya.isEmpty() && Build.VERSION.SDK_INT >= 30) {
                    synchronized (SILME_KILIT) {
                        SILME_URILER.clear();
                        SILME_URILER.addAll(uriler);
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                android.app.PendingIntent pi = MediaStore.createDeleteRequest(
                                        getContentResolver(), medya);
                                disari++;   // 104 akışı: sistem onay penceresi
                                startIntentSenderForResult(pi.getIntentSender(), 104, null, 0, 0, 0);
                            } catch (Throwable t) {
                                // Onay penceresi kurulamadı: doğrudan silmeyi dene
                                new Thread(new Runnable() {
                                    @Override
                                    public void run() {
                                        dogrudanSil(medya);
                                        silmeSonucuBildir(uriler, false);
                                        disariBitir(MainActivity.this);
                                    }
                                }, "oxkasa-sil-yedek").start();
                            }
                        }
                    });
                    return;
                }
                // API < 30 ya da medya yok: doğrudan sil
                if (!medya.isEmpty()) dogrudanSil(medya);
                silmeSonucuBildir(uriler, false);
                disariBitir(MainActivity.this);
            }
        }, "oxkasa-sil").start();
    }

    private int belgeSilListesi(List<Uri> belge) {
        int n = 0;
        for (Uri u : belge) {
            if (belgeSil(u)) n++;
        }
        return n;
    }

    /** 104 onay penceresinden dönüş: sonucu doğrula ve bildir. */
    private void silmeOnayBitti(boolean onay) {
        List<Uri> uriler;
        synchronized (SILME_KILIT) {
            uriler = new ArrayList<>(SILME_URILER);
            SILME_URILER.clear();
        }
        if (uriler.isEmpty()) {
            // süreç yeniden başlamış olabilir: bildirecek veri yok
            disariBitir(MainActivity.this);
            return;
        }
        silmeSonucuBildir(uriler, !onay);
        disariBitir(MainActivity.this);
    }

    /** URI'leri tek tek sorgulayıp gerçekten silinen/silinmeyen sayısını bildirir. */
    private void silmeSonucuBildir(List<Uri> uriler, boolean iptal) {
        int kalan = 0;
        List<String> kalanAdlari = new ArrayList<>();
        for (Uri u : uriler) {
            if (halaVar(u)) {
                kalan++;
                if (kalanAdlari.size() < 4) kalanAdlari.add(dosyaAdi(u));
            }
        }
        int toplam = uriler.size();
        int silinen = Math.max(0, toplam - kalan);

        Map<String, Object> m = Kasa.basarili("");
        m.put("toplam", toplam);
        m.put("silinen", silinen);
        m.put("kalan", kalan);
        m.put("iptal", iptal);
        String mesaj;
        if (iptal) {
            mesaj = "Silme onayı verilmedi: orijinaller cihazda kaldı (kopya kasada)";
        } else if (kalan == 0) {
            mesaj = silinen + " orijinal dosya cihazdan silindi";
        } else if (silinen > 0) {
            mesaj = silinen + " orijinal silindi, " + kalan + " silinemedi ("
                    + String.join(", ", kalanAdlari) + (kalan > kalanAdlari.size() ? "…" : "") + ")";
        } else {
            mesaj = "Orijinaller silinemedi (" + String.join(", ", kalanAdlari)
                    + (kalan > kalanAdlari.size() ? "…" : "")
                    + "). Google Fotoğraflar/salt-okunur konumlar dosya yöneticisinden silinmeli.";
        }
        m.put("mesaj", mesaj);
        if (kopru != null) kopru.olay("dosyalarTasindi", m);
    }

    // ------------------------------------------------------------ dosyalar (her tür)
    private String dosyaAdi(Uri uri) {
        String ad = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) ad = c.getString(i);
            }
        } catch (Throwable ignored) {
        }
        if (ad == null || ad.trim().isEmpty()) ad = "dosya";
        return ad;
    }

    /** Dosya seçici: her tür, çoklu seçim. Sonuç "dosyalarEklendi" olayıyla gelir. */
    public static Map<String, Object> dosyaSecBaslat() {
        final MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        if (Kasa.al(a).kilitli()) return Kasa.hata("Kasa kilitli");
        disariBasla(a);
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    a.startActivityForResult(i, 102);
                } catch (Exception e) {
                    disariBitir(a);
                    if (a.kopru != null) a.kopru.olay("dosyalarEklendi", Kasa.hata("Dosya seçici açılamadı"));
                }
            }
        });
        return Kasa.basarili("Dosya seçici açıldı");
    }

    private static String guvenliAd(String ad) {
        String s = ad == null ? "dosya" : ad.replaceAll("[^\\p{L}\\p{N}._-]", "_");
        if (s.length() > 80) {
            int nokta = s.lastIndexOf('.');
            String uz = (nokta > 0 && s.length() - nokta <= 10) ? s.substring(nokta) : "";
            s = s.substring(0, 80 - uz.length()) + uz;
        }
        return s;
    }

    /** Dosyayı geçici olarak çözüp sistemde "Aç" ile açar (video, PDF, belge…). */
    public static Map<String, Object> dosyaAcBaslat(final String id) {
        final MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        final Kasa kasa = Kasa.al(a);
        if (kasa.kilitli()) return Kasa.hata("Kasa kilitli");
        final Map<String, Object> meta = kasa.dosyaMeta(id);
        if (meta == null) return Kasa.hata("Dosya bulunamadı");
        final String mime = Json.al(meta, "mime", "application/octet-stream");
        // Diske HİÇBİR ŞEY yazılmaz: DosyaProvider boru (pipe) üzerinden parça parça çözer.
        final Uri u = Uri.parse("content://" + DosyaProvider.YETKI + "/" + id);
        disaGoruntule = true;
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(u, mime);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    a.startActivity(i);
                    if (a.kopru != null) a.kopru.olay("dosyaAcildi", Kasa.basarili("Dosya açıldı"));
                } catch (Exception e) {
                    disaGoruntule = false;
                    if (a.kopru != null) a.kopru.olay("dosyaAcildi", Kasa.hata("Bu dosyayı açabilecek uygulama yok"));
                }
            }
        });
        return Kasa.basarili("Dosya açılıyor");
    }

    /** Dosyayı kullanıcının seçtiği yere şifresini çözerek dışa aktarır. */
    public static Map<String, Object> dosyaDisariAktarBaslat(final String id) {
        final MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        final Kasa kasa = Kasa.al(a);
        if (kasa.kilitli()) return Kasa.hata("Kasa kilitli");
        Map<String, Object> meta = kasa.dosyaMeta(id);
        if (meta == null) return Kasa.hata("Dosya bulunamadı");
        bekleyenDisariId = id;
        final String ad = Json.al(meta, "ad", "dosya");
        disariBasla(a);
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/octet-stream");
                    i.putExtra(Intent.EXTRA_TITLE, ad);
                    a.startActivityForResult(i, 103);
                } catch (Exception e) {
                    disariBitir(a);
                    if (a.kopru != null) a.kopru.olay("dosyaDisaAktarildi", Kasa.hata("Kaydetme ekranı açılamadı"));
                }
            }
        });
        return Kasa.basarili("Kaydetme ekranı açıldı");
    }

    /** Tam yedek (kasa + dosyalar) zip'ini oluşturup kaydetme ekranını açar. */
    public static Map<String, Object> tamYedekKaydetBaslat() {
        final MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        if (Kasa.al(a).kilitli()) return Kasa.hata("Kasa kilitli");
        disariBasla(a);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Map<String, Object> r = Kasa.al(a).tamYedekZip();
                if (!Json.alBool(r, "ok", false)) {
                    final Kopru kp = a.kopru;
                    if (kp != null) kp.olay("dosyaKaydedildi", r);
                    disariBitir(a);
                    return;
                }
                final File zip = new File(Json.al(r, "dosya", ""));
                final String ad = Json.al(r, "ad", "OX-Kasa-tam-yedek.zip");
                bekleyenKayitIcerik = null;
                bekleyenKayitDosya = zip;
                bekleyenKayitAd = ad;
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("application/zip");
                            i.putExtra(Intent.EXTRA_TITLE, ad);
                            a.startActivityForResult(i, 100);
                        } catch (Exception e) {
                            disariBitir(a);
                            if (a.kopru != null) a.kopru.olay("dosyaKaydedildi", Kasa.hata("Kaydetme ekranı açılamadı"));
                        }
                    }
                });
            }
        }, "oxkasa-tamyedek").start();
        return Kasa.basarili("Tam yedek hazırlanıyor…");
    }
}
