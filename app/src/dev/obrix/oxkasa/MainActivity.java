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

import android.content.ClipData;
import android.database.Cursor;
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
    public static void geciciTemizle(Context c) {
        try {
            DosyaProvider.acikTemizle(c);
        } catch (Throwable ignored) {
        }
    }

    private void kilitle(String sebep) {
        try {
            Kasa.al(this).kilit();
        } catch (Throwable ignored) {
        }
        geciciTemizle(this);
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

    // ------------------------------------------------------------ parmak izi
    public static Map<String, Object> biyoEtkinlestir() {
        MainActivity a = acik.get();
        if (a == null) return Biyo.hata("Uygulama açık değil");
        return Biyo.etkinlestir(a, Kasa.al(a));
    }

    public static Map<String, Object> biyoAc() {
        MainActivity a = acik.get();
        if (a == null) return Biyo.hata("Uygulama açık değil");
        return Biyo.ac(a, Kasa.al(a));
    }

    // ------------------------------------------------------------ dosya kaydet / aç
    public static Map<String, Object> dosyaKaydetBaslat(String icerik, String ad) {
        MainActivity a = acik.get();
        if (a == null) return Kasa.hata("Uygulama açık değil");
        if (icerik == null || icerik.isEmpty()) return Kasa.hata("Kaydedilecek içerik yok");
        bekleyenKayitIcerik = icerik;
        bekleyenKayitDosya = null;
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
                    if (kopru != null) kopru.olay("dosyaKaydedildi", m);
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
                }
            }, "oxkasa-disari").start();
        }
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
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    a.startActivityForResult(i, 102);
                } catch (Exception e) {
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
        final String ad = guvenliAd(Json.al(meta, "ad", "dosya"));
        Map<String, Object> m;
        try {
            File dizin = DosyaProvider.acikDizin(a);
            if (!dizin.exists()) dizin.mkdirs();
            File hedef = new File(dizin, id + "_" + ad);
            try (OutputStream out = new FileOutputStream(hedef)) {
                kasa.dosyaCoz(id, out);
            }
            final Uri u = Uri.parse("content://" + DosyaProvider.YETKI + "/" + Uri.encode(hedef.getName()));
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
                        if (a.kopru != null) a.kopru.olay("dosyaAcildi", Kasa.hata("Bu dosyayı açabilecek uygulama yok"));
                    }
                }
            });
            m = Kasa.basarili("Dosya açılıyor");
        } catch (Exception e) {
            m = Kasa.hata("Dosya açılamadı: " + e.getMessage());
        }
        return m;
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
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Map<String, Object> r = Kasa.al(a).tamYedekZip();
                if (!Json.alBool(r, "ok", false)) {
                    final Kopru kp = a.kopru;
                    if (kp != null) kp.olay("dosyaKaydedildi", r);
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
                            if (a.kopru != null) a.kopru.olay("dosyaKaydedildi", Kasa.hata("Kaydetme ekranı açılamadı"));
                        }
                    }
                });
            }
        }, "oxkasa-tamyedek").start();
        return Kasa.basarili("Tam yedek hazırlanıyor…");
    }
}
