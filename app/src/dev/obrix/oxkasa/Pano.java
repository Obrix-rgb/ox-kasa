package dev.obrix.oxkasa;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/** Pano erişimi: kopyala ve belirli süre sonra (hâlâ bizim metnimizse) otomatik temizle. */
public final class Pano {
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static Runnable bekleyen;

    private Pano() {}

    public static boolean kopyala(Context c, String metin, int sn) {
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(ClipData.newPlainText("OX Kasa", metin == null ? "" : metin));
            if (bekleyen != null) H.removeCallbacks(bekleyen);
            bekleyen = null;
            if (sn > 0 && metin != null && !metin.isEmpty()) {
                final Context app = c.getApplicationContext();
                final String bizim = metin;
                bekleyen = new Runnable() {
                    @Override
                    public void run() {
                        try {
                            ClipboardManager cm2 = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm2 == null || !cm2.hasPrimaryClip()) return;
                            ClipData cd = cm2.getPrimaryClip();
                            if (cd == null || cd.getItemCount() == 0) return;
                            CharSequence su = cd.getItemAt(0).coerceToText(app);
                            if (su != null && bizim.contentEquals(su)) {
                                if (Build.VERSION.SDK_INT >= 28) {
                                    cm2.clearPrimaryClip();
                                } else {
                                    cm2.setPrimaryClip(ClipData.newPlainText("", ""));
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                };
                H.postDelayed(bekleyen, sn * 1000L);
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Bekleyen temizleme zamanlayıcısını iptal eder ve panoda bizim bıraktığımız metin varsa siler. */
    public static void temizle(Context c) {
        try {
            if (bekleyen != null) {
                H.removeCallbacks(bekleyen);
                bekleyen = null;
            }
            ClipboardManager cm = (ClipboardManager) c.getApplicationContext()
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            if (cd.getDescription() != null && "OX Kasa".contentEquals(cd.getDescription().getLabel())) {
                if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
                else cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
        } catch (Throwable ignored) {
        }
    }
}
