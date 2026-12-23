package dev.obrix.oxkasa;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * OX Kasa kripto çekirdeği.
 *
 * - Anahtar türetme : Argon2id (Bouncy Castle 1.78.1, saf Java)
 * - Alt anahtar     : HKDF-SHA256 (RFC 5869)
 * - Şifreleme       : AES-256-GCM (128 bit kimlik doğrulama etiketi), her mesajda rastgele 96 bit nonce
 * - Rastgelelik     : SecureRandom (çekirdek CSPRNG)
 */
public final class Kripto {
    public static final SecureRandom RND = new SecureRandom();
    private static final char[] B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private Kripto() {}

    // ------------------------------------------------------------ rastgele
    public static byte[] rastgele(int n) {
        byte[] b = new byte[n];
        RND.nextBytes(b);
        return b;
    }

    public static int rastgeleAralik(int ust) {
        return RND.nextInt(ust);
    }

    // ------------------------------------------------------------ Argon2id
    /** Argon2id (RFC 9106) — 32 bayt anahtar döndürür. */
    public static byte[] argon2id(char[] sifre, byte[] tuz, int bellekKib, int tur, int paralel) {
        Argon2Parameters p = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(tur)
                .withMemoryAsKB(bellekKib)
                .withParallelism(paralel)
                .withSalt(tuz)
                .build();
        Argon2BytesGenerator g = new Argon2BytesGenerator();
        g.init(p);
        byte[] cikti = new byte[32];
        g.generateBytes(sifre, cikti);
        return cikti;
    }

    // ------------------------------------------------------------ SHA-256 / HMAC
    public static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static byte[] sha256(byte[]... parcalar) {
        MessageDigest d = sha();
        for (byte[] p : parcalar) d.update(p);
        return d.digest();
    }

    public static byte[] sha256(String s) {
        return sha256(s.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] hmac(byte[] anahtar, byte[] veri) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(anahtar, "HmacSHA256"));
            return m.doFinal(veri);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static boolean esitZamanli(byte[] a, byte[] b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a, b);
    }

    // ------------------------------------------------------------ HKDF (RFC 5869)
    public static byte[] hkdf(byte[] ikm, byte[] tuz, String bilgi, int uzunluk) {
        return hkdf(ikm, tuz, bilgi.getBytes(StandardCharsets.UTF_8), uzunluk);
    }

    public static byte[] hkdf(byte[] ikm, byte[] tuz, byte[] bilgi, int uzunluk) {
        if (tuz == null) tuz = new byte[32];
        byte[] prk = hmac(tuz, ikm);
        byte[] cikti = new byte[uzunluk];
        byte[] onceki = new byte[0];
        int yazilan = 0;
        int sayac = 1;
        while (yazilan < uzunluk) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            bo.write(onceki, 0, onceki.length);
            bo.write(bilgi, 0, bilgi.length);
            bo.write(sayac & 0xFF);
            onceki = hmac(prk, bo.toByteArray());
            int kopya = Math.min(onceki.length, uzunluk - yazilan);
            System.arraycopy(onceki, 0, cikti, yazilan, kopya);
            yazilan += kopya;
            sayac++;
        }
        return cikti;
    }

    // ------------------------------------------------------------ AES-256-GCM
    /**
     * AES-256-GCM. nonce 12 bayt olmalı; aad null olabilir. Dönüş: şifreli metin + 16 bayt etiket.
     * Yanlış anahtar / bozuk veri → AEADBadTagException (RuntimeException içinde).
     */
    public static byte[] aesGcm(byte[] anahtar, byte[] nonce, byte[] veri, boolean sifrele, byte[] aad) {
        if (anahtar == null || anahtar.length != 32) throw new IllegalArgumentException("AES-256 anahtarı 32 bayt olmalı");
        if (nonce == null || nonce.length != 12) throw new IllegalArgumentException("nonce 12 bayt olmalı");
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(sifrele ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                    new SecretKeySpec(anahtar, "AES"), new GCMParameterSpec(128, nonce));
            if (aad != null && aad.length > 0) c.updateAAD(aad);
            return c.doFinal(veri);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static byte[] sifrele(byte[] anahtar, byte[] nonce, byte[] acik, byte[] aad) {
        return aesGcm(anahtar, nonce, acik, true, aad);
    }

    public static byte[] coz(byte[] anahtar, byte[] nonce, byte[] kapali, byte[] aad) {
        return aesGcm(anahtar, nonce, kapali, false, aad);
    }

    // ------------------------------------------------------------ metin kodlamaları
    private static int b64Index(char c) {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'G';
        if (c >= '0' && c <= '9') return c + 4;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    }

    public static String b64(byte[] b) {
        StringBuilder sb = new StringBuilder(((b.length + 2) / 3) * 4);
        int i = 0;
        while (i + 2 < b.length) {
            int v = ((b[i] & 255) << 16) | ((b[i + 1] & 255) << 8) | (b[i + 2] & 255);
            sb.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63])
              .append(B64[(v >> 6) & 63]).append(B64[v & 63]);
            i += 3;
        }
        int kalan = b.length - i;
        if (kalan == 1) {
            int v = (b[i] & 255) << 16;
            sb.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63]).append("==");
        } else if (kalan == 2) {
            int v = ((b[i] & 255) << 16) | ((b[i + 1] & 255) << 8);
            sb.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63])
              .append(B64[(v >> 6) & 63]).append('=');
        }
        return sb.toString();
    }

    public static byte[] b64c(String s) {
        if (s == null) return new byte[0];
        ByteArrayOutputStream bo = new ByteArrayOutputStream((s.length() * 3) / 4 + 3);
        int tampon = 0, bit = 0;
        for (int i = 0; i < s.length(); i++) {
            int v = b64Index(s.charAt(i));
            if (v < 0) continue;
            tampon = (tampon << 6) | v;
            bit += 6;
            if (bit >= 8) {
                bit -= 8;
                bo.write((tampon >> bit) & 255);
            }
        }
        return bo.toByteArray();
    }

    public static String b64u(byte[] b) {
        return b64(b).replace('+', '-').replace('/', '_').replaceAll("=+$", "");
    }

    public static String base32(byte[] b) {
        StringBuilder sb = new StringBuilder();
        int tampon = 0, bit = 0;
        for (byte x : b) {
            tampon = (tampon << 8) | (x & 255);
            bit += 8;
            while (bit >= 5) {
                sb.append(B32[(tampon >> (bit - 5)) & 31]);
                bit -= 5;
            }
        }
        if (bit > 0) sb.append(B32[(tampon << (5 - bit)) & 31]);
        return sb.toString();
    }

    /** Geçersiz base32 karakteri varsa null döner. */
    public static byte[] base32Coz(String s) {
        if (s == null) return null;
        ByteArrayOutputStream bo = new ByteArrayOutputStream((s.length() * 5) / 8 + 1);
        int tampon = 0, bit = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toUpperCase(s.charAt(i));
            if (c == '=' || c == ' ' || c == '-') continue;
            int v;
            if (c >= 'A' && c <= 'Z') v = c - 'A';
            else if (c >= '2' && c <= '7') v = c - '2' + 26;
            else return null;
            tampon = (tampon << 5) | v;
            bit += 5;
            if (bit >= 8) {
                bit -= 8;
                bo.write((tampon >> bit) & 255);
            }
        }
        return bo.toByteArray();
    }

    public static byte[] hexCoz(String s) {
        if (s == null) return new byte[0];
        String t = s.replaceAll("[^0-9a-fA-F]", "");
        byte[] b = new byte[t.length() / 2];
        for (int i = 0; i + 1 < t.length(); i += 2) {
            b[i / 2] = (byte) Integer.parseInt(t.substring(i, i + 2), 16);
        }
        return b;
    }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x & 255));
        return sb.toString();
    }

    public static byte[] birlestir(byte[]... parcalar) {
        int n = 0;
        for (byte[] p : parcalar) n += p.length;
        byte[] out = new byte[n];
        int i = 0;
        for (byte[] p : parcalar) {
            System.arraycopy(p, 0, out, i, p.length);
            i += p.length;
        }
        return out;
    }

    public static byte[] kes(byte[] b, int bas, int son) {
        int bitis = Math.min(son, b.length);
        if (bas >= bitis) return new byte[0];
        return Arrays.copyOfRange(b, bas, bitis);
    }

    /** Bellekteki gizli malzemeyi sıfırlar (en iyi çaba; JVM taşıması garantisiz). */
    public static void sifirla(byte[] b) {
        if (b != null) Arrays.fill(b, (byte) 0);
    }
}
