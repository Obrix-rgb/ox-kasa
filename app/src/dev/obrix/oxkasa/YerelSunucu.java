package dev.obrix.oxkasa;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Arayüz sunucusu: yalnız 127.0.0.1, rastgele port, her istekte rastgele jeton isteniyor.
 * Dış ağa açık değil; uygulama dışından erişilemez.
 */
public final class YerelSunucu {
    private final Context ctx;
    private final Kasa kasa;
    private final String jeton = Kripto.hex(Kripto.rastgele(12));
    private volatile boolean calisiyor;
    private ServerSocket ss;
    private int port;

    public YerelSunucu(Context c) {
        this.ctx = c.getApplicationContext();
        this.kasa = Kasa.al(this.ctx);
    }

    public void basla() throws IOException {
        ServerSocket s = new ServerSocket(0, 24, InetAddress.getByName("127.0.0.1"));
        this.ss = s;
        this.port = s.getLocalPort();
        this.calisiyor = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                dongu();
            }
        }, "oxkasa-sunucu");
        t.setDaemon(true);
        t.start();
    }

    public String url() {
        return "http://127.0.0.1:" + port + "/" + jeton + "/";
    }

    public void dur() {
        calisiyor = false;
        try {
            if (ss != null) ss.close();
        } catch (IOException ignored) {
        }
    }

    private void dongu() {
        while (calisiyor) {
            try {
                final Socket s = ss.accept();
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        istek(s);
                    }
                }, "oxkasa-istek");
                t.setDaemon(true);
                t.start();
            } catch (Exception e) {
                if (!calisiyor) return;
                try {
                    Thread.sleep(200L);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    private void istek(Socket soket) {
        try (Socket s = soket) {
            s.setSoTimeout(15000);
            InputStream giris = s.getInputStream();
            OutputStream cikis = s.getOutputStream();
            String basliklar = baslikOku(giris);
            if (basliklar == null || basliklar.isEmpty()) return;
            String[] satirlar = basliklar.split("\r\n");
            String[] ilk = satirlar[0].split(" ");
            if (ilk.length < 2) {
                yaz(cikis, "400 Bad Request", "text/plain", new byte[0]);
                return;
            }
            String yontem = ilk[0].toUpperCase();
            String hedef = ilk[1];
            String aralik = null;
            for (int i = 1; i < satirlar.length; i++) {
                int iki = satirlar[i].indexOf(':');
                if (iki > 0 && "range".equalsIgnoreCase(satirlar[i].substring(0, iki).trim())) {
                    aralik = satirlar[i].substring(iki + 1).trim();
                }
            }
            int soru = hedef.indexOf('?');
            if (soru >= 0) hedef = hedef.substring(0, soru);
            String onEk = "/" + jeton;
            if (!hedef.startsWith(onEk + "/")) {
                yaz(cikis, "403 Forbidden", "text/plain", new byte[0]);
                return;
            }
            String yol = yuzdeCoz(hedef.substring(onEk.length() + 1));
            if (yol.contains("..")) {
                yaz(cikis, "403 Forbidden", "text/plain", new byte[0]);
                return;
            }
            if (yol.startsWith("m/")) {
                dosyaSun(cikis, yol.substring(2), yontem, aralik);
                return;
            }
            if (yol.isEmpty()) yol = "ui/index.html";
            else if (yol.endsWith("/")) yol = yol + "index.html";
            if (!yol.startsWith("ui/")) {
                yaz(cikis, "404 Not Found", "text/plain", "yok".getBytes(StandardCharsets.UTF_8));
                return;
            }
            try (InputStream in = ctx.getAssets().open(yol)) {
                byte[] b = oku(in);
                yaz(cikis, "200 OK", tur(yol), b);
            } catch (IOException e) {
                yaz(cikis, "404 Not Found", "text/plain", "yok".getBytes(StandardCharsets.UTF_8));
            }
            if ("HEAD".equals(yontem)) cikis.flush();
        } catch (Exception ignored) {
        }
    }

    /** Şifreli dosya deposundan şifresini çözerek gönderir: /<jeton>/m/<dosyaId> (Range destekli). */
    private void dosyaSun(OutputStream cikis, String id, String yontem, String aralik) throws IOException {
        if (!DosyaDepo.idGecerli(id)) {
            yaz(cikis, "400 Bad Request", "text/plain", new byte[0]);
            return;
        }
        Map<String, Object> meta = kasa.dosyaMeta(id);
        if (meta == null) {
            yaz(cikis, "404 Not Found", "text/plain", "yok".getBytes(StandardCharsets.UTF_8));
            return;
        }
        long boyut = Json.alSayi(meta, "boyut", 0);
        String mime = Json.al(meta, "mime", "application/octet-stream");

        long bas = 0L;
        long bit = boyut - 1L;
        boolean parcali = false;
        if (aralik != null && aralik.toLowerCase().startsWith("bytes=")) {
            String r = aralik.substring(6).trim();
            int virgul = r.indexOf(',');
            if (virgul >= 0) r = r.substring(0, virgul).trim();
            int tire = r.indexOf('-');
            if (tire >= 0) {
                String a = r.substring(0, tire).trim();
                String b = r.substring(tire + 1).trim();
                try {
                    if (!a.isEmpty()) {
                        bas = Long.parseLong(a);
                        if (!b.isEmpty()) bit = Math.min(Long.parseLong(b), boyut - 1L);
                    } else if (!b.isEmpty()) {
                        long son = Long.parseLong(b);
                        if (son <= 0) {
                            bas = 0;
                        } else {
                            bas = Math.max(0L, boyut - Math.min(son, boyut));
                            bit = boyut - 1L;
                        }
                    }
                    parcali = true;
                } catch (Exception ignored) {
                    parcali = false;
                    bas = 0L;
                    bit = boyut - 1L;
                }
            }
            if (boyut <= 0 || bas < 0 || bas >= boyut || bit < bas) {
                cikis.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + boyut
                        + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                cikis.flush();
                return;
            }
        }

        long uzunluk = bit - bas + 1L;
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(parcali ? "206 Partial Content" : "200 OK").append("\r\n");
        h.append("Content-Type: ").append(mime).append("\r\n");
        h.append("Content-Length: ").append(uzunluk).append("\r\n");
        h.append("Accept-Ranges: bytes\r\n");
        if (parcali) {
            h.append("Content-Range: bytes ").append(bas).append('-').append(bit).append('/').append(boyut).append("\r\n");
        }
        h.append("Cache-Control: no-store\r\n");
        h.append("X-Content-Type-Options: nosniff\r\n");
        h.append("Connection: close\r\n\r\n");
        cikis.write(h.toString().getBytes(StandardCharsets.UTF_8));

        if ("HEAD".equals(yontem)) {
            cikis.flush();
            return;
        }
        InputStream akis = kasa.dosyaAkis(id, bas, bit + 1);
        if (akis == null) {
            cikis.flush();
            return;
        }
        byte[] b = new byte[64 * 1024];
        long kalan = uzunluk;
        try (InputStream k = akis) {
            while (kalan > 0) {
                int r = k.read(b, 0, (int) Math.min(b.length, kalan));
                if (r <= 0) break;
                cikis.write(b, 0, r);
                kalan -= r;
            }
        }
        cikis.flush();
    }

    private static String baslikOku(InputStream giris) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int durum = 0;
        while (b.size() < 16384) {
            int c = giris.read();
            if (c < 0) break;
            b.write(c);
            if (durum == 0 && c == '\r') durum = 1;
            else if (durum == 1 && c == '\n') durum = 2;
            else if (durum == 2 && c == '\r') durum = 3;
            else if (durum == 3 && c == '\n') return new String(b.toByteArray(), StandardCharsets.UTF_8);
            else durum = c == '\r' ? 1 : 0;
        }
        return b.size() == 0 ? null : new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String yuzdeCoz(String str) {
        if (str == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '%' && i + 2 < str.length()) {
                try {
                    b.write(Integer.parseInt(str.substring(i + 1, i + 3), 16));
                    i += 2;
                    continue;
                } catch (Exception ignored) {
                }
            }
            if (c < 128) b.write(c);
            else {
                byte[] u = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                b.write(u, 0, u.length);
            }
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] oku(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int r;
        while ((r = in.read(b)) > 0) bo.write(b, 0, r);
        return bo.toByteArray();
    }

    private static void yaz(OutputStream out, String durum, String tur, byte[] govde) throws IOException {
        out.write(("HTTP/1.1 " + durum + "\r\nContent-Type: " + tur + "\r\nContent-Length: "
                + govde.length + "\r\nCache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(govde);
    }

    private static String tur(String yol) {
        String s = yol.toLowerCase();
        if (s.endsWith(".html")) return "text/html; charset=utf-8";
        if (s.endsWith(".css")) return "text/css; charset=utf-8";
        if (s.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (s.endsWith(".json")) return "application/json; charset=utf-8";
        if (s.endsWith(".png")) return "image/png";
        if (s.endsWith(".svg")) return "image/svg+xml";
        if (s.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }
}
