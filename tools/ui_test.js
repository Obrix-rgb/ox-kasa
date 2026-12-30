/* OX Kasa — arayüz duman testi (bağımlılıksız mini DOM, node ile çalışır).
   Kullanım: node tools/ui_test.js */
'use strict';
const fs = require('fs');
const vm = require('vm');
const path = require('path');

const kok = path.join(__dirname, '..');
let gecen = 0, kalan = 0;
function ok(kosul, ad) {
  if (kosul) { gecen++; console.log('  gecti: ' + ad); }
  else { kalan++; console.log('  KALDI: ' + ad); }
}

// ---------------- sahte DOM ----------------
const dugumler = new Map();

function yeniDugum(sel, id) {
  const siniflar = new Set();
  const din = {};
  const oz = {};
  const el = {
    id: id || null,
    __sel: sel,
    textContent: '',
    value: '',
    width: 0,
    height: 0,
    type: 'text',
    style: {},
    children: [],
    disabled: false,
    getContext() { return {}; },
  };
  Object.defineProperty(el, 'className', {
    get: () => Array.from(siniflar).join(' '),
    set: (v) => { siniflar.clear(); String(v).split(/\s+/).filter(Boolean).forEach((x) => siniflar.add(x)); }
  });
  el.classList = {
    add: (c) => siniflar.add(c),
    remove: (c) => siniflar.delete(c),
    contains: (c) => siniflar.has(c),
    toggle: (c, z) => {
      const a = z === undefined ? !siniflar.has(c) : !!z;
      if (a) siniflar.add(c); else siniflar.delete(c);
      return a;
    }
  };
  el.addEventListener = (ad, f) => { (din[ad] = din[ad] || []).push(f); };
  el.removeEventListener = () => {};
  el.uyar = (ad, ev) => { (din[ad] || []).forEach((f) => f(Object.assign({ target: el, stopPropagation() {}, preventDefault() {} }, ev || {}))); };
  el.click = () => el.uyar('click');
  el.focus = () => {};
  el.select = () => {};
  el.getAttribute = (a) => (a in oz ? oz[a] : null);
  el.setAttribute = (a, v) => { oz[a] = String(v); };
  el.querySelector = () => null;
  el.querySelectorAll = () => [];
  el.parentNode = null;
  el.scrollHeight = 100;
  el.scrollTop = 0;
  Object.defineProperty(el, 'innerHTML', {
    get: () => el.__html || '',
    set: (v) => {
      el.__html = String(v);
      // tarayıcı gibi: içerik yenilenince eski alt düğümler (ve dinleyicileri) gider
      for (const k of Array.from(dugumler.keys())) {
        if (k.startsWith(el.__sel + ' ')) dugumler.delete(k);
      }
      const re = /id="([A-Za-z0-9_-]+)"/g;
      let m;
      while ((m = re.exec(el.__html))) {
        dugumler.delete('#' + m[1]);
        getir('#' + m[1]);
      }
    }
  });
  return el;
}

function getir(sel) {
  if (!dugumler.has(sel)) dugumler.set(sel, yeniDugum(sel, sel.charAt(0) === '#' ? sel.slice(1) : null));
  return dugumler.get(sel);
}

// #kapsayici [data-x] biçimindeki seçiciler için: kapsayıcının html'inden düğüm üret
function secimler(sel) {
  const p = sel.trim().split(/\s+/);
  if (p.length !== 2) return [];
  const kap = getir(p[0]);
  const parca = p[1];
  const m = /^\[([A-Za-z0-9_-]+)(?:="([^"]*)")?\]$/.exec(parca);
  if (!m) return [];
  const ad = m[1];
  const re = new RegExp(ad + '="([^"]*)"', 'g');
  const out = [];
  let x;
  while ((x = re.exec(kap.innerHTML))) {
    const anahtar = sel + '::' + ad + '=' + x[1];
    if (!dugumler.has(anahtar)) {
      const d = yeniDugum(sel);
      d.setAttribute(ad, x[1]);
      dugumler.set(anahtar, d);
    }
    out.push(dugumler.get(anahtar));
  }
  return out;
}
function temizleSecimler(sel) {
  for (const k of Array.from(dugumler.keys())) if (k.startsWith(sel)) dugumler.delete(k);
}

const document = {
  readyState: 'complete',
  querySelector: (s) => dugumler.get(s) || null,
  querySelectorAll: (s) => secimler(s),
  getElementById: (id) => dugumler.get('#' + id) || null,
  createElement: (tag) => yeniDugum(tag),
  addEventListener: () => {},
  body: null,
};
document.body = yeniDugum('body');
document.documentElement = yeniDugum('html');

// index.html'deki gerçek id ve sınıfları tohumla
(function () {
  const html = fs.readFileSync(path.join(kok, 'app/assets/ui/index.html'), 'utf8');
  const etiket = /<[a-zA-Z][^>]*\bid="([A-Za-z0-9_-]+)"[^>]*>/g;
  let m;
  while ((m = etiket.exec(html))) {
    const d = getir('#' + m[1]);
    const cls = /class="([^"]*)"/.exec(m[0]);
    if (cls) String(cls[1]).split(/\s+/).filter(Boolean).forEach((c) => d.classList.add(c));
  }
})();

// index.html'deki sekme düğmeleri (mini DOM statik HTML'i taşımaz → elle tohumla)
getir('#kasa-sekme').innerHTML =
  '<button data-bolum="kayit" class="aktif"></button><button data-bolum="dosya"></button>';

const sandbox = {
  window: null,
  document,
  location: { pathname: '/jeton/' },
  console,
  setTimeout,
  clearTimeout,
  setInterval: () => 0,
  clearInterval: () => {},
  Promise, Date, Math, JSON, String, Number, Array, Object, RegExp, Uint8Array,
  parseInt, parseFloat, isNaN,
};
sandbox.window = sandbox;
vm.createContext(sandbox);

// ---------------- köprü ----------------
let KURULU = false;
let KILITLI = true;
let ENGEL = false;
const KAYITLAR = [];
const DOSYALAR = [];
const BIYO = { var: true, etkin: false };
const AYAR = { kilitSn: 0, panoSn: 30, tasi: true, surecKapat: true, imha: false };
const IMHA_PAROLA = 'imha-parola-99';
const cagrilanlar = [];
const cagriArg = {};

const SUNUCU = {
  durum: () => ({ ok: true, kurulu: KURULU, kilitli: KILITLI, surum: '1.2.0', surumKod: 10200,
    ayar: { kilitSn: AYAR.kilitSn, panoSn: AYAR.panoSn, tasi: AYAR.tasi }, engel: ENGEL }),
  biyoDurum: () => ({ ok: true, 'var': BIYO['var'], etkin: BIYO.etkin,
    mod: BIYO.etkin ? 'guclu' : '', sebep: BIYO['var'] ? '' : 'Telefon ayarlarında kayıtlı parmak izi yok' }),
  biyoEtkinlestir: () => ({ ok: true, mesaj: 'Parmak izi isteniyor' }),  // sonuç biyoSonuc olayıyla gelir
  biyoKapat: () => { BIYO.etkin = false; return { ok: true, mesaj: 'Parmak iziyle açma kapatıldı' }; },
  biyoAc: () => ({ ok: true, mesaj: 'Parmak izi isteniyor' }),           // sonuç biyoSonuc olayıyla gelir
  kasaDogrula: () => ({ ok: true, mesaj: 'Bütün dosyalar sağlam (2)', saglam: 2, bozuk: [] }),
  dosyaDogrula: () => ({ ok: true, saglam: true, mesaj: 'Dosya sağlam' }),
  dosyalar: () => KILITLI ? { ok: false, hata: 'Kasa kilitli' } : { ok: true, liste: DOSYALAR },
  dosyaSec: () => ({ ok: true, mesaj: 'Dosya seçici açıldı' }),
  dosyaAc: () => ({ ok: true, mesaj: 'Dosya açılıyor' }),
  dosyaDisariAktar: () => ({ ok: true, mesaj: 'Kaydetme ekranı açıldı' }),
  dosyaSil: (a) => {
    const i = DOSYALAR.findIndex((x) => x.id === a.a);
    if (i < 0) return { ok: false, hata: 'Dosya bulunamadı' };
    DOSYALAR.splice(i, 1);
    return { ok: true, mesaj: 'Dosya silindi' };
  },
  tamYedekKaydet: () => ({ ok: true, mesaj: 'Tam yedek hazırlanıyor…' }),
  yedekAc: () => ({ ok: true, mesaj: 'Dosya seçici açıldı' }),
  uygulamaBilgi: () => ({ ok: true, surum: '1.0.0', sifreleme: 'AES-256-GCM', engel: ENGEL }),
  parolaGuc: (a) => ({ ok: true, entropi: 80, zayif: /^(12345678|password1|abcd1234)$/.test(a.a) }),
  kur: (a) => {
    if (a.a === 'kisa') return { ok: false, hata: 'kısa' };
    KURULU = true; KILITLI = false;
    return { ok: true, kurtarma: 'JK4M-CBCK-SFEI-UV4V-XRCF-MOQI-QUZA', id: 'a1b2c3d4e5f60708' };
  },
  ac: (a) => {
    if (a.a === IMHA_PAROLA && AYAR.imha) {
      KILITLI = false;
      DOSYALAR.length = 0;
      return { ok: true, imha: true, silinen: 2, mesaj: 'Kasa açıldı · imha parolası: 2 dosya silindi' };
    }
    if (a.a !== 'demir-at-kalede-9') return { ok: false, hata: 'Parola yanlış' };
    KILITLI = false;
    return { ok: true };
  },
  kilit: () => { KILITLI = true; return { ok: true }; },
  kayitlar: () => KILITLI ? { ok: false, hata: 'Kasa kilitli' } : { ok: true, liste: KAYITLAR },
  kayitKaydet: (a) => {
    const k = a.k;
    if (!k.id) k.id = 'yeni' + (KAYITLAR.length + 1);
    const i = KAYITLAR.findIndex((x) => x.id === k.id);
    if (i >= 0) KAYITLAR[i] = k; else KAYITLAR.push(k);
    return { ok: true, id: k.id, mesaj: i >= 0 ? 'Kayıt güncellendi' : 'Kayıt eklendi' };
  },
  kayitSil: (a) => {
    const i = KAYITLAR.findIndex((x) => x.id === a.a);
    if (i < 0) return { ok: false, hata: 'Kayıt bulunamadı' };
    KAYITLAR.splice(i, 1);
    return { ok: true, mesaj: 'Kayıt silindi' };
  },
  totp: () => ({ ok: true, kod: '123456', kalan: 17, donem: 30, hane: 6 }),
  uret: (a) => ({ ok: true, sifre: 'Xk9!mQ2w#Lp7$Vz4@Rt8', entropi: 131 }),
  ayarOku: () => ({ ok: true, kilitSn: AYAR.kilitSn, panoSn: AYAR.panoSn, tasi: AYAR.tasi,
    surecKapat: AYAR.surecKapat, imha: AYAR.imha, biyo: { 'var': BIYO['var'], etkin: BIYO.etkin } }),
  ayarYaz: (a) => {
    if (a.a === 'kilitSn') AYAR.kilitSn = a.b;
    else if (a.a === 'panoSn') AYAR.panoSn = a.b;
    else if (a.a === 'tasi') AYAR.tasi = !!Number(a.b);
    else if (a.a === 'surecKapat') AYAR.surecKapat = !!Number(a.b);
    return { ok: true, kilitSn: AYAR.kilitSn, panoSn: AYAR.panoSn, tasi: AYAR.tasi,
      surecKapat: AYAR.surecKapat };
  },
  // (kilitSn 60 → 300 döngüsü)`
  pano: (a) => ({ ok: true, mesaj: 'Kopyalandı · ' + (a.b || 0) + ' sn sonra panodan silinecek' }),
  yedekAl: () => ({ ok: true, icerik: '{"bicim":"oxkasa"}', ad: 'OX-Kasa-yedek-test.oxkasa' }),
  yedekYukle: () => ({ ok: true, mesaj: 'Yedek yüklendi. Kilitlendi.' }),
  dosyaKaydet: () => ({ ok: true }),
  dosyaAc: () => ({ ok: true }),
  kasaSil: (a) => { if (a.a !== 'demir-at-kalede-9') return { ok: false, hata: 'Parola yanlış' }; KURULU = false; KILITLI = true; KAYITLAR.length = 0; DOSYALAR.length = 0; BIYO.etkin = false; return { ok: true }; },
  kurtarmaAc: (a) => {
    if (a.a !== 'JK4M-CBCK-SFEI-UV4V-XRCF-MOQI-QUZA') return { ok: false, hata: 'Kurtarma anahtarı geçersiz' };
    KILITLI = false;
    return { ok: true, kurtarma: 'AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-GGGG' };
  },
  guncellemeKontrol: () => ({ ok: true, guncel: true, mevcut: '1.0.0', surum: '1.0.0' }),
  guncellemeIndir: () => ({ ok: true }),
  guncellemeKur: () => ({ ok: true, mesaj: 'Kurulum ekranı açıldı' }),
  guncellemeAc: () => ({ ok: true }),
  sifreDegistir: (a) => (a.a === 'demir-at-kalede-9' ? { ok: true } : { ok: false, hata: 'Mevcut parola yanlış' }),
  imhaAyarla: (a) => {
    if (a.a === 'demir-at-kalede-9') return { ok: false, hata: 'İmha parolası ana parolayla aynı olamaz' };
    if (!a.a || a.a.length < 8) return { ok: false, hata: 'İmha parolası en az 8 karakter olmalı' };
    AYAR.imha = true;
    return { ok: true, mesaj: 'İmha parolası ayarlandı' };
  },
  imhaKaldir: () => {
    if (!AYAR.imha) return { ok: false, hata: 'İmha parolası ayarlı değil' };
    AYAR.imha = false;
    return { ok: true, mesaj: 'İmha parolası kaldırıldı' };
  },
};

sandbox.Android = {
  cagir(metot, argsJson, cbId) {
    cagrilanlar.push(metot);
    const a = JSON.parse(argsJson || '{}');
    cagriArg[metot] = a;
    let yanit;
    if (SUNUCU[metot]) yanit = SUNUCU[metot](a);
    else yanit = { ok: false, hata: 'bilinmeyen metot: ' + metot };
    setTimeout(() => { if (sandbox.__cevap) sandbox.__cevap(cbId, yanit); }, 0);
  }
};

try {
  vm.runInContext(fs.readFileSync(path.join(kok, 'app/assets/ui/uygulama.js'), 'utf8'), sandbox, { filename: 'uygulama.js' });
  ok(true, 'uygulama.js yüklendi (sözdizimi + ilk bağlama)');
} catch (e) {
  console.log(e.stack);
  ok(false, 'uygulama.js yüklendi: ' + e.message);
  process.exit(1);
}

function bekle(ms) { return new Promise((r) => setTimeout(r, ms || 30)); }
function gizli(sel) { return getir(sel).classList.contains('gizli'); }

(async function () {
  await bekle(60);

  // ---------- 1) ilk kurulum ----------
  ok(gizli('#ekran-kurulum') === false, 'ilk açılışta kurulum ekranı açık');
  ok(gizli('#ekran-kilit') === true && gizli('#ekran-kasa') === true, 'diğer ekranlar gizli');
  ok(cagrilanlar.indexOf('durum') >= 0, 'durum köprüsü çağrıldı');
  ok(cagrilanlar.indexOf('guncellemeKontrol') >= 0, 'açılışta güncelleme denetimi yapıldı');

  const p1 = getir('#k-parola');
  p1.value = '12345678';
  p1.uyar('input');
  ok(getir('#k-guc-yazi').textContent.indexOf('karakter') >= 0, 'parola güç göstergesi yazıyor');
  ok(getir('#k-guc-cubuk').style.width !== undefined, 'güç çubuğu genişliği ayarlandı');

  // parolalar uyuşmuyor
  getir('#k-parola').value = 'demir-at-kalede-9';
  getir('#k-parola2').value = 'baska-bir-parola';
  getir('#btn-kur').click();
  await bekle(40);
  ok(gizli('#k-hata') === false && getir('#k-hata').textContent.indexOf('aynı değil') >= 0, 'uyuşmayan parola uyarısı');

  // zayıf parola
  getir('#k-parola').value = '12345678';
  getir('#k-parola2').value = '12345678';
  getir('#btn-kur').click();
  await bekle(60);
  ok(cagrilanlar.indexOf('parolaGuc') >= 0, 'parola gücü köprüde denetlendi');
  ok(gizli('#k-hata') === false && getir('#k-hata').textContent.indexOf('tahmin') >= 0, 'zayıf parola reddedildi');

  // güçlü parola → kurtarma anahtarı bir kez gösterilir
  getir('#k-parola').value = 'demir-at-kalede-9';
  getir('#k-parola2').value = 'demir-at-kalede-9';
  getir('#btn-kur').click();
  await bekle(120);
  ok(gizli('#katman') === false, 'kurulumdan sonra kurtarma paneli açıldı');
  ok(getir('#panel').innerHTML.indexOf('JK4M-CBCK-SFEI-UV4V-XRCF-MOQI-QUZA') >= 0, 'kurtarma anahtarı gösterildi');
  getir('#p-kurtarma-kopyala').click();
  await bekle(30);
  ok(cagriArg.pano && cagriArg.pano.a === 'JK4M-CBCK-SFEI-UV4V-XRCF-MOQI-QUZA', 'kurtarma anahtarı panoya kopyalandı');
  getir('#p-kurtarma-tamam').click();
  await bekle(60);
  ok(gizli('#ekran-kasa') === false, '“Kaydettim” sonrası kasa ekranı açıldı');
  ok(gizli('#katman') === true, 'kurtarma paneli kapandı');
  ok(getir('#kasa-alt').textContent.indexOf('AES-256-GCM') >= 0, 'alt başlıkta şifreleme yöntemi yazıyor');

  // ---------- 2) kayıt listesi ----------
  KAYITLAR.push(
    { id: 'k1', tip: 'giris', ad: 'E-posta · Gmail', kullanici: 'ben@ornek.test', sifre: 'S3cret!parola',
      url: 'https://gmail.com', totp: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', etiket: 'posta', not: 'gizli not' },
    { id: 'k2', tip: 'kart', ad: 'Banka kartı', kullanici: 'BANKA', sifre: '4111111111111111' }
  );
  getir('#btn-ayarlar').click();   // panel aç/kapa üzerinden yeniden yükleme tetiklemek için
  await bekle(30);
  getir('#a-kapat').click();
  // kayıtları yenile: arama kutusuna yaz → listeyiCiz (veri S.kayitlar'da yok, önce yükle)
  sandbox.__olay({ olay: 'kilitlendi', veri: 'otomatik' });
  await bekle(30);
  ok(gizli('#ekran-kilit') === false, 'kilitlendi olayı kilit ekranına döndü');
  getir('#g-parola').value = 'yanlis';
  getir('#btn-ac').click();
  await bekle(60);
  ok(gizli('#g-hata') === false, 'yanlış parolada hata gösterildi');
  getir('#g-parola').value = 'demir-at-kalede-9';
  getir('#btn-ac').click();
  await bekle(80);
  ok(gizli('#ekran-kasa') === false, 'doğru parolayla kasa açıldı');
  ok(getir('#kayit-listesi').innerHTML.indexOf('data-kayit="k1"') >= 0, 'liste: Gmail kaydı çizildi');
  ok(getir('#kayit-listesi').innerHTML.indexOf('data-kayit="k2"') >= 0, 'liste: Banka kartı çizildi');
  ok(gizli('#liste-bos') === true, 'kayıt varken boş uyarısı gizli');

  // arama
  const arama = getir('#arama');
  arama.value = 'banka';
  arama.uyar('input');
  await bekle(20);
  ok(getir('#kayit-listesi').innerHTML.indexOf('data-kayit="k2"') >= 0 &&
     getir('#kayit-listesi').innerHTML.indexOf('data-kayit="k1"') < 0, 'arama süzgeci çalışıyor');
  arama.value = '';
  arama.uyar('input');
  await bekle(20);

  // ---------- 3) kayıt görüntüle ----------
  const satirlar = secimler('#kayit-listesi [data-kayit]');
  ok(satirlar.length === 2, 'iki kayıt satırı bulundu');
  const gmailSatir = satirlar.filter((e) => e.getAttribute('data-kayit') === 'k1')[0];
  gmailSatir.click();
  await bekle(60);
  ok(gizli('#katman') === false, 'kayda dokununca panel açıldı');
  ok(getir('#panel').innerHTML.indexOf('ben@ornek.test') >= 0, 'kullanıcı adı görünüyor');
  ok(getir('#p-sifre').textContent.indexOf('S3cret') < 0, 'parola başta maskeli');
  ok(getir('#p-totp-kod').textContent.indexOf('123') === 0, 'TOTP kodu gösteriliyor');
  getir('#p-goz').click();
  await bekle(40);
  ok(getir('#panel').innerHTML.indexOf('S3cret!parola') >= 0, '“Göster” parolayı açıyor');
  const kopyaDugmeleri = secimler('#panel [data-kopya]');
  ok(kopyaDugmeleri.length === 3, 'kopyala düğmeleri (kullanıcı, parola, adres)');
  const sifreKopya = kopyaDugmeleri.filter((e) => e.getAttribute('data-kopya') === 'sifre')[0];
  sifreKopya.click();
  await bekle(30);
  ok(cagriArg.pano && cagriArg.pano.a === 'S3cret!parola' && cagriArg.pano.b === 30,
     'parola panoya kopyalandı (pano temizleme süresiyle)');
  ok(getir('#toast').textContent.indexOf('Kopyalandı') >= 0, 'kopyalama bildirimi');

  // ---------- 4) düzenle ----------
  getir('#p-duzenle').click();
  await bekle(40);
  ok(getir('#panel').innerHTML.indexOf('value="E-posta · Gmail"') >= 0 &&
     getir('#panel').innerHTML.indexOf('value="ben@ornek.test"') >= 0, 'düzenleme formu mevcut değerlerle dolu');
  getir('#f-ad').value = 'E-posta · Gmail (iş)';
  getir('#f-uret').click();
  await bekle(40);
  ok(getir('#f-sifre').value === 'Xk9!mQ2w#Lp7$Vz4@Rt8', 'üretici parolayı forma yazdı');
  getir('#f-kaydet').click();
  await bekle(100);
  ok(cagriArg.kayitKaydet && cagriArg.kayitKaydet.k.ad === 'E-posta · Gmail (iş)', 'kayıt köprüye gönderildi');
  ok(KAYITLAR.filter((x) => x.id === 'k1').length === 1 && KAYITLAR.length === 2, 'güncelleme kopya oluşturmadı');
  ok(getir('#panel').innerHTML.indexOf('E-posta · Gmail (iş)') >= 0, 'kayıt paneli kaydedilen değerle yeniden açıldı');

  // ---------- 5) sil ----------
  getir('#p-sil').click();
  await bekle(40);
  ok(getir('#p-sil-onay') !== null, 'silme onay paneli açıldı');
  getir('#p-sil-onay').click();
  await bekle(120);
  ok(KAYITLAR.length === 1 && KAYITLAR[0].id === 'k2', 'kayıt silindi');
  ok(gizli('#katman') === true, 'silmeden sonra panel kapandı');

  // ---------- 6) üretici ----------
  getir('#btn-uret').click();
  await bekle(60);
  ok(getir('#u-sonuc').textContent === 'Xk9!mQ2w#Lp7$Vz4@Rt8', 'üretici parola üretti');
  const uretDgm = secimler('#panel [data-uret]');
  ok(uretDgm.length >= 4, 'üretici seçenekleri (büyük/küçük/rakam/sembol)');
  const sembolDgm = uretDgm.filter((e) => e.getAttribute('data-uret') === 'sembol')[0];
  sembolDgm.click();
  await bekle(60);
  ok(cagriArg.uret && cagriArg.uret.sembol === false, 'sembol seçeneği kapatıldı');
  getir('#u-kapat').click();
  await bekle(20);

  // ---------- 7) ayarlar ----------
  getir('#btn-ayarlar').click();
  await bekle(40);
  ok(gizli('#katman') === false, 'ayarlar paneli açıldı');
  ok(getir('#panel').innerHTML.indexOf('>Hemen<') >= 0, 'çıkışta kilitleme varsayılanı “Hemen” gösteriliyor');
  getir('#a-kilit').click();
  await bekle(60);
  ok(cagriArg.ayarYaz && cagriArg.ayarYaz.a === 'kilitSn' && cagriArg.ayarYaz.b === 15,
     'kilitleme ayarı köprüye yazıldı (Hemen → 15 sn)');
  ok(getir('#panel').innerHTML.indexOf('15 sn') >= 0, 'ayar değeri döndü (15 sn)');
  getir('#a-kilit').click();
  await bekle(60);
  ok(getir('#panel').innerHTML.indexOf('30 sn') >= 0, 'ayar döngüsü ilerledi (30 sn)');
  AYAR.kilitSn = 0;
  getir('#a-kilit').click();   // 30 → 60 … döngü; testte 0'a geri al
  await bekle(40);
  AYAR.kilitSn = 0;
  getir('#a-yedek').click();
  await bekle(80);
  ok(cagrilanlar.indexOf('yedekAl') >= 0 && cagrilanlar.indexOf('dosyaKaydet') >= 0, 'yedek al → dosyaya kaydet');
  // parola değiştirme
  getir('#a-parola').click();
  await bekle(30);
  getir('#pd-eski').value = 'yanlis-parola';
  getir('#pd-yeni').value = 'yeni-parola-44';
  getir('#pd-kaydet').click();
  await bekle(60);
  ok(gizli('#pd-hata') === false, 'yanlış mevcut parola reddedildi');
  getir('#pd-eski').value = 'demir-at-kalede-9';
  getir('#pd-kaydet').click();
  await bekle(80);
  ok(getir('#toast').textContent.indexOf('değiştirildi') >= 0 || gizli('#pd-hata') === true, 'parola değiştirildi');
  // imha parolası ayarı
  ok(getir('#panel').innerHTML.indexOf('İmha parolası') >= 0, 'ayarlarda imha parolası satırı var');
  getir('#a-imha').click();
  await bekle(30);
  getir('#im-parola').value = 'demir-at-kalede-9';
  getir('#im-parola2').value = 'demir-at-kalede-9';
  getir('#im-kaydet').click();
  await bekle(60);
  ok(gizli('#im-hata') === false && getir('#im-hata').textContent.indexOf('aynı olamaz') >= 0,
     'imha parolası ana parolayla aynı olamaz');
  getir('#im-parola').value = IMHA_PAROLA;
  getir('#im-parola2').value = 'baska-bir-sey';
  getir('#im-kaydet').click();
  await bekle(30);
  ok(getir('#im-hata').textContent.indexOf('aynı değil') >= 0, 'imha parolası tekrarı uyuşmuyor');
  getir('#im-parola2').value = IMHA_PAROLA;
  getir('#im-kaydet').click();
  await bekle(80);
  ok(cagriArg.imhaAyarla && cagriArg.imhaAyarla.a === IMHA_PAROLA, 'imha parolası köprüye yazıldı');
  ok(AYAR.imha === true, 'imha parolası ayarlandı');
  ok(getir('#panel').innerHTML.indexOf('Ayarlı') >= 0, 'ayarlarda imha parolası “Ayarlı” göründü');
  getir('#a-imha').click();
  await bekle(30);
  getir('#im-kaldir').click();
  await bekle(60);
  ok(cagrilanlar.indexOf('imhaKaldir') >= 0 && AYAR.imha === false, 'imha parolası kaldırıldı');
  // yeniden ayarla (kilit açma sınaması için)
  getir('#a-imha').click();
  await bekle(30);
  getir('#im-parola').value = IMHA_PAROLA;
  getir('#im-parola2').value = IMHA_PAROLA;
  getir('#im-kaydet').click();
  await bekle(80);
  ok(AYAR.imha === true, 'imha parolası yeniden ayarlandı');
  getir('#a-kapat').click();
  await bekle(20);

  // ---------- 7b) parmak izi ayarı ----------
  DOSYALAR.push(
    { id: 'a1b2c3d4e5f60708', ad: 'tatil.jpg', mime: 'image/jpeg', boyut: 2 * 1024 * 1024, sha256: 'a'.repeat(64), ts: 1700000000000 },
    { id: '0f1e2d3c4b5a6978', ad: 'rapor.pdf', mime: 'application/pdf', boyut: 15000, sha256: 'b'.repeat(64), ts: 1699999000000 }
  );
  getir('#btn-ayarlar').click();
  await bekle(40);
  ok(getir('#panel').innerHTML.indexOf('Parmak iziyle aç') >= 0, 'ayarlarda parmak izi satırı var');
  ok(getir('#panel').innerHTML.indexOf('>Kapalı<') >= 0, 'parmak izi başta kapalı');
  ok(getir('#panel').innerHTML.indexOf('Dosya eklerken orijinali sil') >= 0, 'ayarlarda “Taşı” seçeneği var');
  ok(getir('#panel').innerHTML.indexOf('Çıkışta süreci kapat') >= 0, 'ayarlarda “Çıkışta süreci kapat” var');
  getir('#a-surec').click();
  await bekle(60);
  ok(cagriArg.ayarYaz && cagriArg.ayarYaz.a === 'surecKapat' && cagriArg.ayarYaz.b === 0,
     'süreç kapatma ayarı köprüye yazıldı (kapat)');
  ok(getir('#panel').innerHTML.indexOf('>Kapalı<') >= 0, 'süreç kapatma “Kapalı” oldu');
  getir('#a-surec').click();
  await bekle(60);
  ok(AYAR.surecKapat === true, 'süreç kapatma yeniden açıldı');
  ok(getir('#panel').innerHTML.indexOf('>Açık<') >= 0, 'taşı varsayılan olarak açık');
  getir('#a-tasi').click();
  await bekle(60);
  ok(cagriArg.ayarYaz && cagriArg.ayarYaz.a === 'tasi' && cagriArg.ayarYaz.b === 0, 'taşı ayarı köprüye yazıldı (kapat)');
  ok(AYAR.tasi === false, 'taşı ayarı kapandı');
  getir('#a-tasi').click();
  await bekle(60);
  ok(AYAR.tasi === true, 'taşı ayarı yeniden açıldı');
  getir('#a-biyo-dgm').click();
  await bekle(60);
  ok(cagrilanlar.indexOf('biyoEtkinlestir') >= 0, 'parmak izi etkinleştirme istendi (eşzamansız)');
  ok(getir('#toast').textContent.indexOf('Parmak izini doğrula') >= 0, 'kullanıcıya parmak izi istemi bildirildi');
  // sonuç olayı gelir (parmak izi doğrulandı)
  BIYO.etkin = true;
  sandbox.__olay({ olay: 'biyoSonuc', veri: { islem: 'etkinlestir', ok: true,
    mesaj: 'Parmak iziyle açma etkinleştirildi', mod: 'guclu' } });
  await bekle(120);
  ok(getir('#panel').innerHTML.indexOf('>Açık<') >= 0, 'ayar düğmesi “Açık” oldu');
  ok(getir('#toast').textContent.indexOf('etkinleştirildi') >= 0, 'etkinleştirme bildirimi verildi');
  // bütünlük denetimi
  getir('#a-dogrula').click();
  await bekle(80);
  ok(cagrilanlar.indexOf('kasaDogrula') >= 0, 'kasa bütünlüğü denetlendi');
  ok(getir('#toast').textContent.indexOf('sağlam') >= 0, 'bütünlük sonucu bildirildi');
  getir('#a-tamyedek').click();
  await bekle(40);
  ok(cagrilanlar.indexOf('tamYedekKaydet') >= 0, 'tam yedek (zip) köprüsü çağrıldı');
  getir('#a-kapat').click();
  await bekle(20);

  // ---------- 7c) dosyalar bölümü ----------
  const sekmeler = secimler('#kasa-sekme [data-bolum]');
  ok(sekmeler.length === 2, 'iki sekme var (Kayıtlar / Dosyalar)');
  const dosyaSekme = sekmeler.filter((e) => e.getAttribute('data-bolum') === 'dosya')[0];
  dosyaSekme.click();
  await bekle(80);
  ok(gizli('#bolum-dosya') === false && gizli('#bolum-kayit') === true, 'Dosyalar sekmesi açıldı');
  ok(getir('#dosya-listesi').innerHTML.indexOf('data-dosya="a1b2c3d4e5f60708"') >= 0, 'dosya listesi: tatil.jpg');
  ok(getir('#dosya-listesi').innerHTML.indexOf('2.0 MB') >= 0 || getir('#dosya-listesi').innerHTML.indexOf('2 MB') >= 0,
     'dosya boyutu insan okur biçimde');
  ok(getir('#dosya-listesi').innerHTML.indexOf('rapor.pdf') >= 0, 'dosya listesi: rapor.pdf');

  getir('#btn-dosya-ekle').click();
  await bekle(40);
  ok(cagrilanlar.indexOf('dosyaSec') >= 0, '“Dosya ekle” seçiciyi açtı');
  sandbox.__olay({ olay: 'dosyalarEklendi', veri: { ok: true, liste: [{ id: '1111222233334444', ad: 'video.mp4' }] } });
  DOSYALAR.push({ id: '1111222233334444', ad: 'video.mp4', mime: 'video/mp4', boyut: 104857600, sha256: 'c'.repeat(64), ts: Date.now() });
  await bekle(60);
  ok(getir('#toast').textContent.indexOf('dosya') >= 0, 'ekleme bildirimi (toast)');
  ok(getir('#dosya-listesi').innerHTML.indexOf('data-dosya="1111222233334444"') >= 0, 'yeni dosya listede');
  ok(getir('#dosya-listesi').innerHTML.indexOf('100 MB') >= 0, 'video boyutu 100 MB olarak çizildi');

  // ---- "Taşı": orijinallerin silinmesi geri bildirimi ----
  sandbox.__olay({ olay: 'dosyalarTasindi', veri: { ok: true, toplam: 2, silinen: 2, kalan: 0, iptal: false,
    mesaj: '2 orijinal dosya cihazdan silindi' } });
  await bekle(30);
  ok(getir('#toast').textContent.indexOf('2 orijinal dosya cihazdan silindi') >= 0, 'taşıma başarısı bildirildi');
  ok(gizli('#tasindi-uyari') === true, 'başarılı taşımada kalıcı uyarı gizli');
  sandbox.__olay({ olay: 'dosyalarTasindi', veri: { ok: true, toplam: 2, silinen: 1, kalan: 1, iptal: false,
    mesaj: '1 orijinal silindi, 1 silinemedi (a.jpg)' } });
  await bekle(30);
  ok(gizli('#tasindi-uyari') === false && getir('#tasindi-uyari').textContent.indexOf('silinemedi') >= 0,
     'silinemeyen dosya için kalıcı uyarı gösterildi');
  sandbox.__olay({ olay: 'dosyalarTasindi', veri: { ok: true, toplam: 1, silinen: 0, kalan: 1, iptal: true,
    mesaj: 'Silme onayı verilmedi: orijinaller cihazda kaldı (kopya kasada)' } });
  await bekle(30);
  ok(getir('#toast').textContent.indexOf('onayı verilmedi') >= 0, 'onay verilmediğinde bilgi verildi');
  ok(gizli('#tasindi-uyari') === true, 'iptalde kalıcı uyarı gizli');

  const dosyaSatirlari = secimler('#dosya-listesi [data-dosya]');
  const fotoSatir = dosyaSatirlari.filter((e) => e.getAttribute('data-dosya') === 'a1b2c3d4e5f60708')[0];
  fotoSatir.click();
  await bekle(60);
  ok(gizli('#katman') === false, 'dosyaya dokununca panel açıldı');
  ok(getir('#panel').innerHTML.indexOf('src="m/a1b2c3d4e5f60708"') >= 0, 'resim için uygulama içi önizleme (m/…)');
  ok(getir('#panel').innerHTML.indexOf('SHA-256') >= 0, 'panelde SHA-256 gösteriliyor');
  getir('#d-disa').click();
  await bekle(40);
  ok(cagriArg.dosyaDisariAktar && cagriArg.dosyaDisariAktar.a === 'a1b2c3d4e5f60708', 'dışa aktar köprüsü çağrıldı');
  getir('#d-ac').click();
  await bekle(40);
  ok(cagriArg.dosyaAc && cagriArg.dosyaAc.a === 'a1b2c3d4e5f60708', 'aç köprüsü çağrıldı');
  getir('#d-sil').click();
  await bekle(40);
  getir('#d-sil-onay').click();
  await bekle(120);
  ok(DOSYALAR.filter((x) => x.id === 'a1b2c3d4e5f60708').length === 0, 'dosya silindi');
  ok(getir('#dosya-listesi').innerHTML.indexOf('data-dosya="a1b2c3d4e5f60708"') < 0, 'liste yenilendi (silinen yok)');

  // arama
  const dArama = getir('#dosya-arama');
  dArama.value = 'video';
  dArama.uyar('input');
  await bekle(30);
  ok(getir('#dosya-listesi').innerHTML.indexOf('video.mp4') >= 0 &&
     getir('#dosya-listesi').innerHTML.indexOf('rapor.pdf') < 0, 'dosya araması süzüyor');
  dArama.value = '';
  dArama.uyar('input');
  await bekle(20);

  // kayıtlar sekmesine geri dön
  sekmeler.filter((e) => e.getAttribute('data-bolum') === 'kayit')[0].click();
  await bekle(40);
  ok(gizli('#bolum-kayit') === false && gizli('#bolum-dosya') === true, 'Kayıtlar sekmesine dönüldü');

  // ---------- 8) güncelleme zorlaması ----------
  sandbox.__olay({ olay: 'guncelleme', veri: { ok: true, guncel: false, surum: '1.1.0', mevcut: '1.0.0',
    notlar: '- düzeltmeler', url: 'https://ornek.test/OX-Kasa-1.1.0.apk', sayfa: 'https://ornek.test/surum' } });
  await bekle(30);
  ok(gizli('#guncelleme-katman') === false, 'yeni sürüm gelince güncelleme ekranı açıldı (engelleyici)');
  ok(getir('#gunc-surum').textContent.indexOf('1.1.0') >= 0, 'yeni sürüm numarası yazıyor');
  getir('#gunc-indir').click();
  await bekle(80);
  ok(cagrilanlar.indexOf('guncellemeIndir') >= 0 && cagrilanlar.indexOf('guncellemeKur') >= 0,
     'indir → kur akışı çağrıldı');
  sandbox.__olay({ olay: 'guncelleme', veri: { durum: 'indiriliyor', yuzde: 42 } });
  await bekle(20);
  ok(getir('#gunc-cubuk').style.width === '42%', 'indirme yüzdesi çubuğa yansıdı');
  ok(sandbox.__geri() === true, 'geri tuşu güncelleme ekranını kapatmıyor');
  sandbox.__olay({ olay: 'kilitlendi', veri: 'ekran-kapandi' });
  ok(gizli('#guncelleme-katman') === false, 'kilitlenme güncelleme ekranını kapatmıyor');

  // ---------- 8b) parmak iziyle kilit açma ----------
  await bekle(60);
  ok(gizli('#ekran-kilit') === false, 'kilit ekranı açık');
  ok(gizli('#btn-biyo') === false, 'parmak izi düğmesi görünür');
  getir('#btn-biyo').click();
  await bekle(60);
  ok(cagrilanlar.indexOf('biyoAc') >= 0, 'parmak izi köprüsü çağrıldı');
  ok(gizli('#ekran-kasa') === true, 'sonuç olayı gelmeden ekran değişmedi (eşzamansız)');
  KILITLI = false;
  sandbox.__olay({ olay: 'biyoSonuc', veri: { islem: 'ac', ok: true, mod: 'guclu' } });
  await bekle(120);
  ok(gizli('#ekran-kasa') === false, 'biyoSonuc olayıyla kasa açıldı');
  // parmak izi reddedilirse hata gösterilir
  sandbox.__olay({ olay: 'kilitlendi', veri: 'ekran-kapandi' });
  await bekle(60);
  sandbox.__olay({ olay: 'biyoSonuc', veri: { islem: 'ac', ok: false, hata: 'Parmak izi iptal edildi' } });
  await bekle(60);
  ok(gizli('#g-hata') === false && getir('#g-hata').textContent.indexOf('iptal') >= 0,
     'parmak izi reddedilince hata gösterildi');
  // cihazda parmak izi yoksa düğme gizlenir
  BIYO.etkin = false;
  sandbox.__olay({ olay: 'kilitlendi', veri: 'ekran-kapandi' });
  await bekle(80);
  ok(gizli('#btn-biyo') === true, 'etkin değilken parmak izi düğmesi gizli');
  BIYO.etkin = true;

  // ---------- 9) kurtarma ile açma ----------
  sandbox.__olay({ olay: 'kilitlendi', veri: 'otomatik' });
  await bekle(30);
  getir('#btn-kurtarma-ac').click();
  await bekle(30);
  ok(gizli('#kurtarma-katman') === false, 'kurtarma paneli açıldı');
  getir('#kr-kod').value = 'YANLIS-KOD';
  getir('#kr-parola').value = 'yeni-parola-77';
  getir('#kr-ac').click();
  await bekle(60);
  ok(gizli('#kr-hata') === false, 'yanlış kurtarma anahtarı reddedildi');
  getir('#kr-kod').value = 'JK4M-CBCK-SFEI-UV4V-XRCF-MOQI-QUZA';
  getir('#kr-ac').click();
  await bekle(100);
  ok(gizli('#kurtarma-katman') === true, 'kurtarma paneli kapandı');
  ok(getir('#panel').innerHTML.indexOf('AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-GGGG') >= 0, 'yeni kurtarma anahtarı gösterildi');
  getir('#p-kurtarma-tamam').click();
  await bekle(60);
  ok(gizli('#ekran-kasa') === false, 'kurtarma sonrası kasa açıldı');

  // ---------- 10) dosya geri yükleme olayı ----------
  sandbox.__olay({ olay: 'dosyaIcerik', veri: { ok: true, icerik: '{"bicim":"oxkasa"}' } });
  await bekle(80);
  ok(cagrilanlar.indexOf('yedekYukle') >= 0, 'yedek dosyası köprüye gönderildi');
  ok(gizli('#ekran-kilit') === false, 'yedek yüklendikten sonra kilit ekranına dönüldü');

  // ---------- 11) kasa silme (uygulama engeli yokken) ----------
  getir('#g-parola').value = 'demir-at-kalede-9';
  getir('#btn-ac').click();
  await bekle(80);
  getir('#btn-ayarlar').click();
  await bekle(40);
  getir('#a-sil').click();
  await bekle(30);
  getir('#ks-parola').value = 'yanlis';
  getir('#ks-onay').click();
  await bekle(60);
  ok(gizli('#ks-hata') === false, 'yanlış parolayla kasa silinmiyor');
  getir('#ks-parola').value = 'demir-at-kalede-9';
  getir('#ks-onay').click();
  await bekle(100);
  ok(gizli('#ekran-kurulum') === false && KURULU === false, 'kasa silindi → kurulum ekranı');

  // ---------- 11b) imha parolası: aynı kutuya girilir, kasa açılır, dosyalar silinir ----------
  AYAR.imha = true;
  KURULU = true;
  KILITLI = true;
  sandbox.__olay({ olay: 'kilitlendi', veri: 'otomatik' });
  await bekle(60);
  ok(gizli('#ekran-kilit') === false, 'imha sınaması: kilit ekranı açık');
  getir('#g-parola').value = IMHA_PAROLA;
  getir('#btn-ac').click();
  await bekle(120);
  ok(cagriArg.ac && cagriArg.ac.a === IMHA_PAROLA, 'imha parolası aynı parola kutusundan girildi');
  ok(getir('#toast').textContent.indexOf('imha') >= 0, 'imha parolası kullanıldığı bildirildi');
  ok(gizli('#ekran-kasa') === false && KILITLI === false, 'imha parolasıyla kasa açıldı');
  ok(DOSYALAR.length === 0, 'imha parolasıyla dosyalar silindi');

  // ---------- 12) köprü çağrıları ----------
  ok(cagrilanlar.indexOf('durum') >= 0, 'durum çağrısı yapıldı (engel denetimi köprüde)');
  ok(cagrilanlar.indexOf('dosyalar') >= 0, 'dosyalar köprüsü çağrıldı');
  ok(cagrilanlar.indexOf('biyoDurum') >= 0, 'biyoDurum köprüsü çağrıldı');

  console.log();
  console.log('SONUC: ' + gecen + '/' + (gecen + kalan));
  process.exit(kalan > 0 ? 1 : 0);
})();
