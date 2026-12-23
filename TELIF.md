# Telif ve lisanslar

## OX Kasa
OX Kasa uygulamasının özgün kaynak kodu `LICENSE` dosyasındaki **AGPL-3.0-or-later**
lisansıyla yayımlanır. © 2026 OX / Obrix.

## Üçüncü taraf bileşenler

### Bouncy Castle (bcprov-jdk18on 1.78.1)
- Kullanım: Argon2id (RFC 9106) anahtar türetme ve yardımcı kripto sınıfları.
- Lisans: **Bouncy Castle Licence** (MIT türevli) —
  https://www.bouncycastle.org/licence.html
- Telif: © 2000–2024 The Legion of the Bouncy Castle Inc.
- Dosya: `app/libs/bcprov.jar` (değiştirilmeden kullanılmıştır).

### Android Jetpack kullanılmadı
Uygulama hiçbir AndroidX/Jetpack bağımlılığı içermez; yalnız Android SDK (API 26+)
ve Java standart kütüphanesi kullanılır.

## Kullanılan standartlar
- AES-256-GCM (NIST SP 800-38D)
- Argon2id (RFC 9106)
- HKDF-SHA256 (RFC 5869)
- TOTP (RFC 6238) / HOTP (RFC 4226)
