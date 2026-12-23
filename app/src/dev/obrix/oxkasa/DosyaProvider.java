package dev.obrix.oxkasa;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Şifreli dosyaları BAŞKA uygulamaya diskte düz metin bırakmadan akıtan sağlayıcı.
 *
 * openFile: ParcelFileDescriptor.createPipe() ile boru açılır; arka iş parçacığı dosyayı
 * parça parça şifresini çözerek boruya yazar. Alıcı uygulama okuduğu anda çözülür, cihazda
 * hiçbir yerde açık kopya (cache dosyası vb.) oluşmaz.
 *
 * URI: content://dev.obrix.oxkasa.dosya/<dosyaId>   (yalnız okuma, yalnız geçici grant ile)
 */
public final class DosyaProvider extends ContentProvider {
    public static final String YETKI = "dev.obrix.oxkasa.dosya";

    @Override
    public boolean onCreate() {
        return true;
    }

    /** 1.1.0'dan kalma geçici çözülmüş dosya dizini (varsa silinir). */
    public static File acikDizin(android.content.Context c) {
        return new File(c.getCacheDir(), "acik");
    }

    /** Kilitlenince / açılışta: eski sürümden kalan açık kopyaları ve artıkları siler. */
    public static void acikTemizle(android.content.Context c) {
        try {
            File d = acikDizin(c);
            File[] l = d.listFiles();
            if (l != null) {
                for (File f : l) f.delete();
            }
            d.delete();
        } catch (Throwable ignored) {
        }
        try {
            new File(c.getCacheDir(), "geri-yukle.tmp").delete();
        } catch (Throwable ignored) {
        }
    }

    private static String idAl(Uri uri) {
        if (uri == null) return null;
        String id = uri.getLastPathSegment();
        if (id == null) return null;
        id = id.trim();
        return DosyaDepo.idGecerli(id) ? id : null;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) {
        if (getContext() == null) return null;
        final String id = idAl(uri);
        if (id == null) return null;
        final Kasa kasa = Kasa.al(getContext());
        final InputStream in = kasa.dosyaAkis(id);
        if (in == null) return null;
        try {
            final ParcelFileDescriptor[] boru = ParcelFileDescriptor.createPipe();
            final ParcelFileDescriptor yazmaUcu = boru[1];
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(yazmaUcu)) {
                        byte[] b = new byte[64 * 1024];
                        int r;
                        while ((r = in.read(b)) > 0) out.write(b, 0, r);
                        out.flush();
                    } catch (Exception ignored) {
                        // alıcı kapattı ya da kasa kilitlendi
                    } finally {
                        try {
                            in.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }, "oxkasa-boru");
            t.setDaemon(true);
            t.start();
            return boru[0];
        } catch (Exception e) {
            try {
                in.close();
            } catch (Exception ignored) {
            }
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        try {
            if (getContext() == null) return "application/octet-stream";
            String id = idAl(uri);
            if (id == null) return "application/octet-stream";
            java.util.Map<String, Object> meta = Kasa.al(getContext()).dosyaMeta(id);
            if (meta == null) return "application/octet-stream";
            return Json.al(meta, "mime", "application/octet-stream");
        } catch (Throwable e) {
            return "application/octet-stream";
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
