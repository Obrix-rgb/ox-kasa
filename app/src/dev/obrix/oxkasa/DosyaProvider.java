package dev.obrix.oxkasa;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;

/**
 * Şifresi geçici olarak çözülmüş dosyaları (cache/acik) başka uygulamaya "Aç" için
 * güvenle sunan sağlayıcı. Yalnız kendi cache/acik dizinimizdeki dosyalar; grantUriPermissions
 * ile geçici okuma izni verilir.
 */
public final class DosyaProvider extends ContentProvider {
    public static final String YETKI = "dev.obrix.oxkasa.dosya";

    @Override
    public boolean onCreate() {
        return true;
    }

    public static File acikDizin(android.content.Context c) {
        return new File(c.getCacheDir(), "acik");
    }

    /** Şifresi çözülmüş geçici dosyaları siler (kilitlenince / açılışta çağrılır). */
    public static void acikTemizle(android.content.Context c) {
        try {
            File[] l = acikDizin(c).listFiles();
            if (l != null) {
                for (File f : l) f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private File cozUri(Uri uri) {
        if (uri == null || getContext() == null) return null;
        String ad = uri.getLastPathSegment();
        if (ad == null || ad.isEmpty() || ad.contains("/") || ad.contains("..")) return null;
        File f = new File(acikDizin(getContext()), ad);
        try {
            String kok = acikDizin(getContext()).getCanonicalPath();
            if (!f.getCanonicalPath().startsWith(kok + File.separator)) return null;
        } catch (Exception e) {
            return null;
        }
        return f.isFile() ? f : null;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) {
        File f = cozUri(uri);
        if (f == null) return null;
        try {
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        return "application/octet-stream";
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
