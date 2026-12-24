package dev.obrix.oxkasa;

import android.content.Context;
import android.content.SharedPreferences;

/** Gizli olmayan tercihler (otomatik kilit süresi, pano temizleme). SharedPreferences. */
public final class Ayarlar {
    private static Ayarlar tek;
    private final SharedPreferences sp;

    private Ayarlar(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("oxkasa_ayar", Context.MODE_PRIVATE);
    }

    public static synchronized Ayarlar al(Context c) {
        if (tek == null) tek = new Ayarlar(c);
        return tek;
    }

    /** Arka plana atıldıktan sonra kilitlenme süresi (saniye). 0 = hemen (varsayılan). */
    public int kilitSn() {
        return sp.getInt("kilit_sn", 0);
    }

    public void kilitSn(int sn) {
        sp.edit().putInt("kilit_sn", Math.max(0, sn)).apply();
    }

    /**
     * Uygulamadan çıkınca (arka plana atılınca) süreci de kapat. Varsayılan true.
     * Bellekte kalan düz metin String kalıntıları ve sayfa önbelleği böylece bırakılır;
     * bir sonraki açılış sıfırdan olur (parola / parmak izi sorulur).
     */
    public boolean surecKapat() {
        return sp.getBoolean("surec_kapat", true);
    }

    public void surecKapat(boolean b) {
        sp.edit().putBoolean("surec_kapat", b).apply();
    }

    /**
     * Dosya kasaya eklendikten sonra cihazdaki orijinali sil ("taşı").
     * true = taşı (varsayılan), false = kopyala (orijinal yerinde kalır).
     */
    public boolean tasi() {
        return sp.getBoolean("tasi", true);
    }

    public void tasi(boolean b) {
        sp.edit().putBoolean("tasi", b).apply();
    }

    /** Panoya kopyalanan sırrın kaç saniye sonra temizleneceği. 0 = temizleme yok. Varsayılan 30. */
    public int panoSn() {
        return sp.getInt("pano_sn", 30);
    }

    public void panoSn(int sn) {
        sp.edit().putInt("pano_sn", Math.max(0, sn)).apply();
    }

    /** Uygulama simgesi önizlemesini (son kullanılanlar ekranı) engellemek zaten FLAG_SECURE ile oluyor. */
    public boolean sonDenetim() {
        return sp.getBoolean("son_denetim", true);
    }

    public void sonDenetim(boolean b) {
        sp.edit().putBoolean("son_denetim", b).apply();
    }

    public long sonDenetimZamani() {
        return sp.getLong("son_denetim_zaman", 0L);
    }

    public void sonDenetimZamani(long ts) {
        sp.edit().putLong("son_denetim_zaman", ts).apply();
    }
}
