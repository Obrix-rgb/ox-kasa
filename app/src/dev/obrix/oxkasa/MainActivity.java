package dev.obrix.oxkasa;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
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

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class MainActivity extends Activity implements Kopru.Yuva {
    private static WeakReference<MainActivity> acik = new WeakReference<>(null);

    private WebView web;
    private YerelSunucu sunucu;
    private Kopru kopru;
    private final Handler ana = new Handler(Looper.getMainLooper());
    private volatile boolean arkaPlanda = false;
    private Runnable kilitGorevi;
    private BroadcastReceiver ekranAlimi;
    private String yerelKok;

    private static volatile String bekleyenKayitIcerik;
    private static volatile String bekleyenKayitAd;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        acik = new WeakReference<>(this);

        // Ekran görüntüsü, video kaydı ve son kullanılanlar önizlemesi engellenir
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setStatusBarColor(0xFF07120F);
        getWindow().setNavigationBarColor(0xFF07120F);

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
    private void kilitle(String sebep) {
        try {
            Kasa.al(this).kilit();
        } catch (Throwable ignored) {
        }
        if (kopru != null) kopru.olay("kilitlendi", sebep == null ? "" : sebep);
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
        if (!isChangingConfigurations()) {
            arkaPlanda = true;
            kilitZamanla();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        arkaPlanda = false;
        kilitZamanDurdur();
        if (Guncelleme.engel && kopru != null) {
            kopru.olay("guncellemeEngel", Json.nesne("engel", true));
        }
        long gecen = System.currentTimeMillis() - Ayarlar.al(this).sonDenetimZamani();
        if (gecen > 5 * 60 * 1000L) guncellemeDenetle(true);
    }

    @Override
    protected void onDestroy() {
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

    // ------------------------------------------------------------ dosya kaydet / aç
    public static Map<String, Object> dosyaKaydetBaslat(String icerik, String ad) {
        MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        if (icerik == null || icerik.isEmpty()) return Kasa.hata("Kaydedilecek içerik yok");
        bekleyenKayitIcerik = icerik;
        bekleyenKayitAd = (ad == null || ad.isEmpty()) ? "OX-Kasa-yedek.oxkasa" : ad;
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
                    if (a.kopru != null) a.kopru.olay("dosyaKaydedildi", Kasa.hata("Kaydetme ekranı açılamadı"));
                }
            }
        });
        return Kasa.basarili("Kaydetme ekranı açıldı");
    }

    public static Map<String, Object> dosyaAcBaslat() {
        MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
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
            bekleyenKayitIcerik = null;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Map<String, Object> m;
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new IllegalStateException("akış yok");
                        out.write((icerik == null ? "" : icerik).getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        m = Kasa.basarili("Yedek kaydedildi");
                    } catch (Exception e) {
                        m = Kasa.hata("Kaydedilemedi: " + e.getMessage());
                    }
                    if (kopru != null) kopru.olay("dosyaKaydedildi", m);
                }
            }, "oxkasa-kaydet").start();
        } else if (istek == 101 && sonuc == RESULT_OK && veri != null && veri.getData() != null) {
            final Uri uri = veri.getData();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Map<String, Object> m;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IllegalStateException("akış yok");
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] b = new byte[65536];
                        int r;
                        int toplam = 0;
                        while ((r = in.read(b)) > 0) {
                            toplam += r;
                            if (toplam > 50 * 1024 * 1024) throw new IllegalStateException("dosya pek büyük");
                            bo.write(b, 0, r);
                        }
                        m = Kasa.basarili("");
                        m.put("icerik", new String(bo.toByteArray(), StandardCharsets.UTF_8));
                    } catch (Exception e) {
                        m = Kasa.hata("Dosya okunamadı: " + e.getMessage());
                    }
                    if (kopru != null) kopru.olay("dosyaIcerik", m);
                }
            }, "oxkasa-ac").start();
        }
    }
}
