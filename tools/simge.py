#!/usr/bin/env python3
"""OX Kasa simgesi: koyu yeşil zemin üzerinde altın boğa başı + anahtar deliği.
Yalnız PIL kullanır; harici varlık yok."""
from PIL import Image, ImageDraw
import os

N = 1024


def hsl(h, s, l):
    h = (h % 360) / 360.0
    s = s / 100.0
    l = l / 100.0

    def f(n):
        k = (n + h * 12) % 12
        a = s * min(l, 1 - l)
        return int(round(255 * (l - a * max(-1, min(k - 3, 9 - k, 1)))))

    return (f(0), f(8), f(4))


BG_UST = hsl(166, 48, 15)
BG_ALT = hsl(164, 44, 6)
ALTIN = hsl(38, 90, 61)
ALTIN_KOY = hsl(28, 78, 42)
DELIK = hsl(164, 60, 8)


def kar(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def bez(p0, p1, p2, n=32):
    out = []
    for i in range(n + 1):
        t = i / n
        x = (1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t * t * p2[0]
        y = (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t * t * p2[1]
        out.append((x, y))
    return out


def arka():
    img = Image.new("RGB", (N, N))
    d = ImageDraw.Draw(img)
    for y in range(N):
        d.line([(0, y), (N, y)], fill=kar(BG_UST, BG_ALT, y / (N - 1)))
    # ortada yumuşak ışık halesi
    for i in range(70):
        r = int(N * 0.62 * (1 - i / 70))
        t = i / 70
        d.ellipse([N / 2 - r, N / 2 - r, N / 2 + r, N / 2 + r],
                  fill=kar(BG_ALT, BG_UST, 0.55 + 0.45 * t))
    return img


def yuvarlak_maske(boyut, oran=0.225):
    m = Image.new("L", (boyut, boyut), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, boyut - 1, boyut - 1],
                                        radius=int(boyut * oran), fill=255)
    return m


def boga_katmani():
    kat = Image.new("RGBA", (N, N), (0, 0, 0, 0))
    d = ImageDraw.Draw(kat)
    cx, cy = N / 2, N / 2
    u = N / 1000.0  # ölçek birimi

    # ---- boynuzlar: kalın, uca doğru incelen hilaller ----
    for yon in (-1, 1):
        dis = bez((cx + yon * 150 * u, cy - 60 * u),
                  (cx + yon * 375 * u, cy - 160 * u),
                  (cx + yon * 318 * u, cy - 452 * u))
        ic = bez((cx + yon * 318 * u, cy - 452 * u),
                 (cx + yon * 262 * u, cy - 214 * u),
                 (cx + yon * 60 * u, cy - 130 * u))
        d.polygon(dis + ic, fill=ALTIN + (255,))
        ux, uy = cx + yon * 318 * u, cy - 452 * u
        d.ellipse([ux - 9 * u, uy - 9 * u, ux + 9 * u, uy + 9 * u], fill=ALTIN + (255,))
        gx, gy = cx + yon * 150 * u, cy - 74 * u
        d.ellipse([gx - 52 * u, gy - 42 * u, gx + 52 * u, gy + 42 * u], fill=ALTIN + (255,))

    # ---- kulaklar ----
    for yon in (-1, 1):
        d.ellipse([cx + yon * 212 * u - 54 * u, cy + 28 * u,
                   cx + yon * 212 * u + 54 * u, cy + 150 * u], fill=ALTIN + (255,))

    # ---- kafa ----
    d.ellipse([cx - 176 * u, cy - 126 * u, cx + 176 * u, cy + 236 * u], fill=ALTIN + (255,))

    # ---- alında anahtar deliği (gözlerin üstünde) ----
    rh = 36 * u
    hy = cy - 96 * u
    d.ellipse([cx - rh, hy - rh, cx + rh, hy + rh], fill=DELIK + (255,))
    d.polygon([(cx - rh * 0.57, hy + rh * 0.2), (cx + rh * 0.57, hy + rh * 0.2),
               (cx + rh * 1.08, hy + rh * 2.5), (cx - rh * 1.08, hy + rh * 2.5)],
              fill=DELIK + (255,))

    # ---- gözler ----
    for yon in (-1, 1):
        d.ellipse([cx + yon * 88 * u - 27 * u, cy - 22 * u,
                   cx + yon * 88 * u + 27 * u, cy + 32 * u], fill=DELIK + (255,))

    # ---- burun bölgesi ----
    d.ellipse([cx - 112 * u, cy + 110 * u, cx + 112 * u, cy + 262 * u], fill=ALTIN_KOY + (255,))
    for yon in (-1, 1):
        d.ellipse([cx + yon * 48 * u - 17 * u, cy + 192 * u - 11 * u,
                   cx + yon * 48 * u + 17 * u, cy + 192 * u + 11 * u], fill=DELIK + (255,))
    return kat


def launcher(boyut):
    img = arka().convert("RGBA")
    img.alpha_composite(boga_katmani())
    sonuc = Image.new("RGBA", (N, N), (0, 0, 0, 0))
    sonuc.paste(img, (0, 0), yuvarlak_maske(N))
    return sonuc.resize((boyut, boyut), Image.LANCZOS)


def kucuk(boyut=96):
    kat = boga_katmani()
    mask = Image.new("L", (N, N), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, N - 1, N - 1], radius=int(N * 0.20), fill=255)
    alfa = Image.composite(kat.getchannel("A"), Image.new("L", (N, N), 0), mask)
    beyaz = Image.new("RGBA", (N, N), (255, 255, 255, 255))
    beyaz.putalpha(alfa)
    return beyaz.resize((boyut, boyut), Image.LANCZOS)


def main():
    kok = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    res = os.path.join(kok, "app", "res")
    for klasor, px in (("mipmap-mdpi", 48), ("mipmap-hdpi", 72), ("mipmap-xhdpi", 96),
                       ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)):
        yol = os.path.join(res, klasor, "ikon.png")
        os.makedirs(os.path.dirname(yol), exist_ok=True)
        launcher(px).save(yol, optimize=True)
    kucuk(96).save(os.path.join(res, "drawable", "ikon_kucuk.png"), optimize=True)
    launcher(512).save(os.path.join(kok, "simge-onizleme.png"))
    print("simge hazır")


if __name__ == "__main__":
    main()
