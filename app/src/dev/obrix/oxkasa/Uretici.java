package dev.obrix.oxkasa;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** Güçlü parola üreteci — SecureRandom, sınıf dengesi zorlanır. */
public final class Uretici {
    private static final SecureRandom RND = new SecureRandom();

    private static final String KUCUK = "abcdefghijklmnopqrstuvwxyz";
    private static final String KUCUK_B = "abcdefghijkmnopqrstuvwxyz";      // l çıkarıldı
    private static final String BUYUK = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String BUYUK_B = "ABCDEFGHJKLMNPQRSTUVWXYZ";       // I, O çıkarıldı
    private static final String RAKAM = "0123456789";
    private static final String RAKAM_B = "23456789";                        // 0, 1 çıkarıldı
    private static final String SEMBOL = "!@#$%^&*()-_=+[]{};:,.?/~";

    private Uretici() {}

    /** En az bir karakter her açık sınıftan gelir; kalanı karışık havuzdan seçilir. */
    public static String uret(int uzunluk, boolean buyuk, boolean kucuk, boolean rakam,
                              boolean sembol, boolean benzerHaric) {
        int n = Math.max(4, Math.min(128, uzunluk));
        List<String> havuzlar = new ArrayList<>();
        if (kucuk) havuzlar.add(benzerHaric ? KUCUK_B : KUCUK);
        if (buyuk) havuzlar.add(benzerHaric ? BUYUK_B : BUYUK);
        if (rakam) havuzlar.add(benzerHaric ? RAKAM_B : RAKAM);
        if (sembol) havuzlar.add(SEMBOL);
        if (havuzlar.isEmpty()) havuzlar.add(KUCUK_B + RAKAM_B);

        StringBuilder tum = new StringBuilder();
        for (String h : havuzlar) tum.append(h);

        List<Character> secim = new ArrayList<>();
        // her açık sınıftan en az bir tane
        for (String h : havuzlar) secim.add(h.charAt(RND.nextInt(h.length())));
        while (secim.size() < n) secim.add(tum.charAt(RND.nextInt(tum.length())));

        // Fisher-Yates
        for (int i = secim.size() - 1; i > 0; i--) {
            int j = RND.nextInt(i + 1);
            char t = secim.get(i);
            secim.set(i, secim.get(j));
            secim.set(j, t);
        }
        StringBuilder sb = new StringBuilder(n);
        for (char c : secim) sb.append(c);
        return sb.toString();
    }

    /** Kaba entropi tahmini (bit) — arayüzdeki güç çubuğu için; gerçek saldırı maliyeti değil. */
    public static double entropi(String s) {
        if (s == null || s.length() == 0) return 0;
        boolean kucuk = false, buyuk = false, rakam = false, sembol = false, diger = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') kucuk = true;
            else if (c >= 'A' && c <= 'Z') buyuk = true;
            else if (c >= '0' && c <= '9') rakam = true;
            else if (c < 128) sembol = true;
            else diger = true;
        }
        int havuz = (kucuk ? 26 : 0) + (buyuk ? 26 : 0) + (rakam ? 10 : 0) + (sembol ? 33 : 0)
                + (diger ? 100 : 0);
        if (havuz == 0) havuz = 1;
        return s.length() * (Math.log(havuz) / Math.log(2));
    }

    /** Sık kullanılan/klavye desenli zayıf parolalar (küçük, gömülü liste). */
    public static boolean zayifParola(String s) {
        if (s == null) return true;
        String k = s.toLowerCase();
        if (k.length() < 8) return true;
        String[] kotu = {
                "123456", "1234567", "12345678", "123456789", "1234567890", "password", "parola",
                "qwerty", "qwerty123", "111111", "000000", "abc123", "admin", "welcome", "letmein",
                "iloveyou", "monkey", "dragon", "football", "superman", "türkiye", "turkiye",
                "istanbul", "ankara", "adana", "0312", "0512", "112233", "654321", "kasa"
        };
        for (String b : kotu) {
            if (k.equals(b) || k.startsWith(b) || k.endsWith(b)) return true;
        }
        // aynı karakterin 4+ tekrarı ya da sıralı dizi (abcd, 1234)
        int tekrar = 1;
        for (int i = 1; i < k.length(); i++) {
            char a = k.charAt(i - 1), b = k.charAt(i);
            if (a == b) {
                tekrar++;
                if (tekrar >= 4) return true;
            } else {
                tekrar = 1;
            }
        }
        for (int i = 0; i + 3 < k.length(); i++) {
            if (k.charAt(i + 1) - k.charAt(i) == 1 && k.charAt(i + 2) - k.charAt(i + 1) == 1
                    && k.charAt(i + 3) - k.charAt(i + 2) == 1) {
                return true;
            }
        }
        return false;
    }

    static {
        StandardCharsets.UTF_8.name();
    }
}
