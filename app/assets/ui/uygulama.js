/* OX Kasa — arayüz mantığı (çerçevesiz, bağımlılıksız) */
(function () {
  'use strict';

  var $ = function (s) { return document.querySelector(s); };
  var $$ = function (s) { return Array.prototype.slice.call(document.querySelectorAll(s)); };

  // ------------------------------------------------------------------ köprü
  var cbSayac = 0;
  var bekleyenCbs = {};
  var Android = window.Android;

  function cagir(metot, args) {
    return new Promise(function (coz) {
      var id = 'c' + (++cbSayac);
      bekleyenCbs[id] = coz;
      try {
        Android.cagir(metot, JSON.stringify(args || {}), id);
      } catch (e) {
        delete bekleyenCbs[id];
        coz({ ok: false, hata: 'köprü hatası: ' + e.message });
      }
      setTimeout(function () {
        if (bekleyenCbs[id]) { delete bekleyenCbs[id]; coz({ ok: false, hata: 'zaman aşımı' }); }
      }, 60000);
    });
  }
  window.__cevap = function (id, sonuc) {
    var f = bekleyenCbs[id];
    delete bekleyenCbs[id];
    if (f) f(sonuc || { ok: false, hata: 'boş yanıt' });
  };

  // ------------------------------------------------------------------ durum
  var S = {
    surum: '', ayar: { kilitSn: 0, panoSn: 30, tasi: true, surecKapat: true },
    biyo: { 'var': false, etkin: false, mod: '', sebep: '' },
    bolum: 'kayit', dosyalar: [], dosyaArama: '',
    gor: { liste: [], idx: 0 },
    kayitlar: [], arama: '', guncelleme: null,
    panelTur: null, kayitId: null, gosterildi: {}, surec: null,
    totpZaman: null, uretim: { uzunluk: 20, buyuk: true, kucuk: true, rakam: true, sembol: true, benzerHaric: true }
  };

  // ------------------------------------------------------------------ yardımcı
  function kacis(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function maske(s) {
    var n = Math.max(8, Math.min(24, String(s || '').length));
    return new Array(n + 1).join('•');
  }
  var toastZaman = null;
  function toast(mesaj) {
    var t = $('#toast');
    if (!t) return;
    t.textContent = mesaj;
    t.classList.remove('gizli');
    if (toastZaman) clearTimeout(toastZaman);
    toastZaman = setTimeout(function () { t.classList.add('gizli'); }, 2600);
  }
  function hataGoster(sel, mesaj) {
    var e = $(sel);
    if (!e) return;
    if (!mesaj) { e.classList.add('gizli'); e.textContent = ''; return; }
    e.textContent = mesaj;
    e.classList.remove('gizli');
  }
  function ekran(ad) {
    ['kurulum', 'kilit', 'kasa'].forEach(function (k) {
      var e = $('#ekran-' + k);
      if (!e) return;
      if (k === ad) e.classList.remove('gizli'); else e.classList.add('gizli');
    });
  }
  function panelAc(html, tur) {
    S.panelTur = tur || 'panel';
    var p = $('#panel');
    if (p) p.innerHTML = html;
    var k = $('#katman');
    if (k) k.classList.remove('gizli');
  }
  function panelKapat() {
    var k = $('#katman');
    if (k) k.classList.add('gizli');
    S.panelTur = null;
    S.kayitId = null;
    if (S.totpZaman) { clearInterval(S.totpZaman); S.totpZaman = null; }
  }
  function kurtarmaKapat() {
    var k = $('#kurtarma-katman');
    if (k) k.classList.add('gizli');
  }

  var TIP_AD = { giris: 'Giriş', kart: 'Kart', not: 'Not', kimlik: 'Kimlik', diger: 'Diğer' };
  var TIP_SIMGE = { giris: '🔑', kart: '💳', not: '📝', kimlik: '🪪', diger: '📄' };
  var TIP_RENK = {
    giris: 'linear-gradient(135deg,#1E4C40,#0F2A23)',
    kart: 'linear-gradient(135deg,#3B2A63,#1D1436)',
    not: 'linear-gradient(135deg,#3C3416,#1F1A08)',
    kimlik: 'linear-gradient(135deg,#14405C,#0A2333)',
    diger: 'linear-gradient(135deg,#2A2F3B,#15181F)'
  };

  function kayitBul(id) {
    for (var i = 0; i < S.kayitlar.length; i++) {
      if (S.kayitlar[i] && String(S.kayitlar[i].id) === String(id)) return S.kayitlar[i];
    }
    return null;
  }

  function gucHesapla(deger) {
    // kaba, arayüz için: uzunluk + sınıf çeşitliliği
    var n = String(deger || '').length;
    var puan = Math.min(4, Math.floor(n / 4));
    var sinif = 0;
    if (/[a-z]/.test(deger)) sinif++;
    if (/[A-Z]/.test(deger)) sinif++;
    if (/[0-9]/.test(deger)) sinif++;
    if (/[^A-Za-z0-9]/.test(deger)) sinif++;
    puan = Math.min(4, Math.round(puan * 0.6 + sinif * 0.7));
    return puan;
  }
  function gucCiz(deger) {
    var puan = gucHesapla(deger);
    var cubuk = $('#k-guc-cubuk');
    var yazi = $('#k-guc-yazi');
    if (!cubuk || !yazi) return;
    var renkler = ['#F0635B', '#F0A24F', '#F0B84F', '#7BC96F', '#2BAE8F'];
    var adlar = ['çok zayıf', 'zayıf', 'orta', 'güçlü', 'çok güçlü'];
    cubuk.style.width = (puan === 0 ? 6 : puan * 25) + '%';
    cubuk.style.background = renkler[puan];
    yazi.textContent = String(deger || '').length === 0 ? '—' : adlar[puan] + ' · ' + String(deger).length + ' karakter';
  }

  // ================================================================== KURULUM
  var kurulumBagli = false;
  function kurulumBasla() {
    ekran('kurulum');
    if (kurulumBagli) return;
    kurulumBagli = true;
    var p1 = $('#k-parola');
    if (p1) p1.addEventListener('input', function () { gucCiz(p1.value); });
    var dugme = $('#btn-kur');
    if (dugme) dugme.addEventListener('click', kurulumYap);
  }

  function kurulumYap() {
    var p1 = ($('#k-parola') || {}).value || '';
    var p2 = ($('#k-parola2') || {}).value || '';
    hataGoster('#k-hata', '');
    if (p1.length < 8) return hataGoster('#k-hata', 'Ana parola en az 8 karakter olmalı');
    if (p1 !== p2) return hataGoster('#k-hata', 'Parolalar aynı değil');
    var dugme = $('#btn-kur');
    if (dugme) dugme.disabled = true;
    cagir('parolaGuc', { a: p1 }).then(function (g) {
      if (g && g.zayif) {
        if (dugme) dugme.disabled = false;
        return hataGoster('#k-hata', 'Bu parola çok tahmin edilebilir. Daha güçlü bir parola seç (ör. birkaç kelimeyi yan yana yaz).');
      }
      return cagir('kur', { a: p1 }).then(function (r) {
        if (dugme) dugme.disabled = false;
        if (!r.ok) return hataGoster('#k-hata', r.hata || 'Kasa oluşturulamadı');
        S.kayitlar = [];
        kurtarmaKoduPaneli(r.kurtarma);
      });
    });
  }

  /** Kurulumdan sonra bir kez gösterilen kurtarma anahtarı. */
  function kurtarmaKoduPaneli(kod) {
    var h = '<h3>Kurtarma anahtarı</h3>' +
      '<div class="bilgi">Bu anahtar <b>yalnız bir kez</b> gösterilir. Parolanı unutursan veya ' +
      'parola kutusu bozulursa kasanı açmanın tek yolu budur. Kâğıda yaz, şifreli bir yerde sakla; ' +
      'kimseyle paylaşma.</div>' +
      '<div class="kutu"><div class="mono" id="p-kurtarma-kod">' + kacis(kod) + '</div></div>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="p-kurtarma-kopyala">Kopyala</button>' +
      '<button class="mini vurgulu" id="p-kurtarma-tamam">Kaydettim</button>' +
      '</div>' +
      '<div class="hata gizli" id="p-kurtarma-hata"></div>';
    panelAc(h, 'kurtarma');
    var kb = $('#p-kurtarma-kopyala');
    if (kb) kb.addEventListener('click', function () {
      cagir('pano', { a: kod, b: 60 }).then(function (r) { toast(r.ok ? r.mesaj : (r.hata || 'Kopyalanamadı')); });
    });
    var tb = $('#p-kurtarma-tamam');
    if (tb) tb.addEventListener('click', function () {
      panelKapat();
      kasaAc();
    });
  }

  // ================================================================== KİLİT AÇMA
  var kilitBagli = false;
  function kilitBasla() {
    ekran('kilit');
    if (!kilitBagli) {
      kilitBagli = true;
      var d = $('#btn-ac');
      if (d) d.addEventListener('click', kilitAc);
      var k = $('#btn-kurtarma-ac');
      if (k) k.addEventListener('click', kurtarmaPaneliniAc);
      var b = $('#btn-biyo');
      if (b) b.addEventListener('click', biyoIleAc);
    }
    biyoDurumYenile();
  }

  // ---------------------------------------------------------------- parmak izi
  function biyoDurumYenile() {
    return cagir('biyoDurum').then(function (r) {
      if (!r || r.ok === false) return S.biyo;
      S.biyo = {
        'var': !!r['var'], etkin: !!r.etkin,
        mod: String(r.mod || ''), sebep: String(r.sebep || '')
      };
      var b = $('#btn-biyo');
      if (b) b.classList.toggle('gizli', !S.biyo.etkin);
      return S.biyo;
    });
  }

  var biyoBekliyor = false;
  function biyoIleAc() {
    if (biyoBekliyor) return;
    hataGoster('#g-hata', '');
    biyoBekliyor = true;
    toast('Parmak izini doğrula…');
    cagir('biyoAc').then(function (r) {
      if (!r || !r.ok) {
        biyoBekliyor = false;
        hataGoster('#g-hata', (r && r.hata) || 'Parmak iziyle açılamadı');
        biyoDurumYenile();
      }
    });
  }

  function kilitAc() {
    var s = ($('#g-parola') || {}).value || '';
    hataGoster('#g-hata', '');
    if (!s) return hataGoster('#g-hata', 'Ana parolanı yaz');
    var d = $('#btn-ac');
    if (d) { d.disabled = true; d.textContent = 'Açılıyor…'; }
    cagir('ac', { a: s }).then(function (r) {
      if (d) { d.disabled = false; d.textContent = 'Kilidi aç'; }
      if (!r.ok) return hataGoster('#g-hata', r.hata || 'Açılamadı');
      var gp = $('#g-parola');
      if (gp) gp.value = '';
      if (r.imha) toast(r.mesaj || 'İmha parolası kullanıldı: dosyalar silindi');
      kasaAc();
    });
  }

  function kurtarmaPaneliniAc() {
    var h = '<h3>Kurtarma anahtarıyla aç</h3>' +
      '<div class="bilgi">Kurtarma anahtarını gir ve <b>yeni bir ana parola</b> belirle. ' +
      'Bu işlemden sonra eski kurtarma anahtarı geçersiz olur ve sana yeni bir tane gösterilir.</div>' +
      '<label for="kr-kod">Kurtarma anahtarı</label>' +
      '<input id="kr-kod" type="text" autocapitalize="characters" autocorrect="off" spellcheck="false" ' +
      'placeholder="XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX">' +
      '<label for="kr-parola">Yeni ana parola</label>' +
      '<input id="kr-parola" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="en az 8 karakter">' +
      '<button class="birincil" id="kr-ac">Kasayı aç</button>' +
      '<button class="baglanti" id="kr-vazgec">Vazgeç</button>' +
      '<div class="hata gizli" id="kr-hata"></div>';
    var p = $('#kurtarma-panel');
    if (p) p.innerHTML = h;
    var k = $('#kurtarma-katman');
    if (k) k.classList.remove('gizli');
    var v = $('#kr-vazgec');
    if (v) v.addEventListener('click', kurtarmaKapat);
    var b = $('#kr-ac');
    if (b) b.addEventListener('click', function () {
      var kod = ($('#kr-kod') || {}).value || '';
      var yeni = ($('#kr-parola') || {}).value || '';
      hataGoster('#kr-hata', '');
      if (!kod) return hataGoster('#kr-hata', 'Kurtarma anahtarını yaz');
      if (yeni.length < 8) return hataGoster('#kr-hata', 'Yeni parola en az 8 karakter olmalı');
      b.disabled = true;
      cagir('kurtarmaAc', { a: kod, b: yeni }).then(function (r) {
        b.disabled = false;
        if (!r.ok) return hataGoster('#kr-hata', r.hata || 'Kurtarma başarısız');
        kurtarmaKapat();
        S.kayitlar = [];
        kurtarmaKoduPaneli(r.kurtarma);
      });
    });
  }

  // ================================================================== KASA
  function kasaAc() {
    ekran('kasa');
    var alt = $('#kasa-alt');
    if (alt) alt.textContent = 'v' + (S.surum || '') + ' · AES-256-GCM · Argon2id';
    bagla();
    bolumCiz();
    ayarYenile();
    biyoDurumYenile();
    yukle();
    dosyalariYukle();
  }

  function ayarYenile() {
    return cagir('ayarOku').then(function (r) {
      if (!r || !r.ok) return;
      S.ayar = {
        kilitSn: r.kilitSn, panoSn: r.panoSn,
        tasi: r.tasi !== false, surecKapat: r.surecKapat !== false,
        imha: !!r.imha
      };
      if (r.biyo) S.biyo = { 'var': !!r.biyo['var'], etkin: !!r.biyo.etkin, mod: S.biyo.mod, sebep: S.biyo.sebep };
    });
  }

  var baglandi = false;
  function bagla() {
    if (baglandi) return;
    baglandi = true;
    var ekle = $('#btn-ekle');
    if (ekle) ekle.addEventListener('click', function () { kayitPaneli(null); });
    var fab = $('#fab-ekle');
    if (fab) fab.addEventListener('click', function () {
      if (S.bolum === 'dosya') dosyaSec(); else kayitPaneli(null);
    });
    $$('#kasa-sekme [data-bolum]').forEach(function (el) {
      el.addEventListener('click', function () {
        S.bolum = el.getAttribute('data-bolum') || 'kayit';
        bolumCiz();
        if (S.bolum === 'dosya') dosyalariYukle();
      });
    });
    var de = $('#btn-dosya-ekle');
    if (de) de.addEventListener('click', dosyaSec);
    var da = $('#dosya-arama');
    if (da) da.addEventListener('input', function () { S.dosyaArama = da.value || ''; dosyaListesiCiz(); });
    var ayar = $('#btn-ayarlar');
    if (ayar) ayar.addEventListener('click', ayarlarPaneli);
    var uret = $('#btn-uret');
    if (uret) uret.addEventListener('click', function () { ureticiPaneli(); });
    var arama = $('#arama');
    if (arama) arama.addEventListener('input', function () { S.arama = arama.value || ''; listeyiCiz(); });
    var katman = $('#katman');
    if (katman) katman.addEventListener('click', function (ev) {
      if (ev && ev.target && ev.target.id === 'katman') panelKapat();
    });
    goruntuleBagla();
    var kurKat = $('#kurtarma-katman');
    if (kurKat) kurKat.addEventListener('click', function (ev) {
      if (ev && ev.target && ev.target.id === 'kurtarma-katman') kurtarmaKapat();
    });
  }

  function yukle() {
    return cagir('kayitlar').then(function (r) {
      if (!r.ok) {
        if (/kilitli/i.test(r.hata || '')) { ekran('kilit'); return; }
        return toast(r.hata || 'Kayıtlar alınamadı');
      }
      S.kayitlar = Array.isArray(r.liste) ? r.liste : [];
      listeyiCiz();
    });
  }

  // ---------------------------------------------------------------- bölümler / dosyalar
  function bolumCiz() {
    var kayit = S.bolum !== 'dosya';
    var bk = $('#bolum-kayit');
    var bd = $('#bolum-dosya');
    if (bk) bk.classList.toggle('gizli', !kayit);
    if (bd) bd.classList.toggle('gizli', kayit);
    $$('#kasa-sekme [data-bolum]').forEach(function (el) {
      el.classList.toggle('aktif', el.getAttribute('data-bolum') === S.bolum);
    });
    var fab = $('#fab-ekle');
    if (fab) fab.setAttribute('title', kayit ? 'Kayıt ekle' : 'Dosya ekle');
  }

  function dosyaSec() {
    cagir('dosyaSec').then(function (r) {
      if (!r || !r.ok) toast((r && r.hata) || 'Dosya seçici açılamadı');
    });
  }

  function dosyalariYukle() {
    return cagir('dosyalar').then(function (r) {
      if (!r || !r.ok) { if (r && /kilitli/i.test(r.hata || '')) return; return; }
      S.dosyalar = Array.isArray(r.liste) ? r.liste : [];
      dosyaListesiCiz();
    });
  }

  function boyutYazi(n) {
    var b = Number(n) || 0;
    if (b < 1024) return b + ' B';
    if (b < 1024 * 1024) return (b / 1024).toFixed(b < 10240 ? 1 : 0) + ' KB';
    if (b < 1024 * 1024 * 1024) return (b / (1024 * 1024)).toFixed(b < 10485760 ? 1 : 0) + ' MB';
    return (b / (1024 * 1024 * 1024)).toFixed(2) + ' GB';
  }

  function dosyaSimge(mime) {
    var m = String(mime || '').toLowerCase();
    if (m.indexOf('image/') === 0) return '🖼';
    if (m.indexOf('video/') === 0) return '🎬';
    if (m.indexOf('audio/') === 0) return '🎵';
    if (m.indexOf('pdf') >= 0) return '📕';
    if (m.indexOf('zip') >= 0 || m.indexOf('rar') >= 0 || m.indexOf('compress') >= 0 || m.indexOf('tar') >= 0) return '🗜';
    if (m.indexOf('text') === 0) return '📝';
    if (m.indexOf('spreadsheet') >= 0 || m.indexOf('excel') >= 0) return '📊';
    if (m.indexOf('word') >= 0 || m.indexOf('document') >= 0) return '📄';
    return '📎';
  }

  function dosyaBul(id) {
    for (var i = 0; i < S.dosyalar.length; i++) {
      if (S.dosyalar[i] && String(S.dosyalar[i].id) === String(id)) return S.dosyalar[i];
    }
    return null;
  }

  function dosyaListesiCiz() {
    var liste = $('#dosya-listesi');
    var bos = $('#dosya-bos');
    if (!liste) return;
    var q = String(S.dosyaArama || '').trim().toLowerCase();
    var suz = S.dosyalar.filter(function (d) {
      if (!q) return true;
      return String(d.ad || '').toLowerCase().indexOf(q) >= 0
        || String(d.mime || '').toLowerCase().indexOf(q) >= 0;
    });
    suz.sort(function (a, b) { return (Number(b.ts) || 0) - (Number(a.ts) || 0); });
    var h = '';
    suz.forEach(function (d) {
      h += '<div class="kayit" data-dosya="' + kacis(d.id) + '">' +
        '<div class="kayit-simge" style="background:linear-gradient(135deg,#123a31,#0a1f1a)">' +
        dosyaSimge(d.mime) + '</div>' +
        '<div class="kayit-orta"><div class="kayit-ad">' + kacis(d.ad || 'dosya') + '</div>' +
        '<div class="kayit-alt">' + kacis(boyutYazi(d.boyut)) + ' · ' + kacis(tarihSaat(d.ts)) + '</div></div>' +
        '<div class="kayit-sag">›</div></div>';
    });
    liste.innerHTML = h;
    if (bos) bos.classList.toggle('gizli', !(suz.length === 0 && !q));
    $$('#dosya-listesi [data-dosya]').forEach(function (el) {
      el.addEventListener('click', function () { dosyaPaneli(el.getAttribute('data-dosya')); });
    });
  }

  function tarihSaat(ts) {
    var d = new Date(Number(ts) || Date.now());
    return ('0' + d.getDate()).slice(-2) + '.' + ('0' + (d.getMonth() + 1)).slice(-2) + '.' +
      d.getFullYear() + ' ' + ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2);
  }

  // ---------------------------------------------------------------- tam ekran görüntüleyici
  function medyaMi(d) {
    var m = String(d && d.mime || '');
    return m.indexOf('image/') === 0 || m.indexOf('video/') === 0 || m.indexOf('audio/') === 0;
  }

  function goruntuleAc(id) {
    var liste = S.dosyalar.filter(medyaMi).sort(function (a, b) {
      return (Number(b.ts) || 0) - (Number(a.ts) || 0);
    });
    var idx = 0;
    for (var i = 0; i < liste.length; i++) if (String(liste[i].id) === String(id)) idx = i;
    if (!liste.length) return;
    S.gor = { liste: liste, idx: idx };
    goruntuleCiz();
    var g = $('#goruntuleyici');
    if (g) g.classList.remove('gizli');
  }

  function goruntuleCiz() {
    var g = S.gor;
    var d = g.liste[g.idx];
    if (!d) return;
    var mime = String(d.mime || '');
    var ic = $('#gor-icerik');
    if (ic) {
      // önceki medya öğesini durdur/kaldır (bellekte çözülmüş kare kalmasın)
      ic.innerHTML = '';
      if (mime.indexOf('image/') === 0) {
        ic.innerHTML = '<img src="m/' + kacis(d.id) + '" alt="">';
      } else if (mime.indexOf('video/') === 0) {
        ic.innerHTML = '<video controls autoplay playsinline preload="auto" src="m/' + kacis(d.id) + '"></video>';
      } else if (mime.indexOf('audio/') === 0) {
        ic.innerHTML = '<audio controls autoplay src="m/' + kacis(d.id) + '"></audio>';
      } else {
        ic.innerHTML = '<div class="gor-not">Bu tür uygulama içinde gösterilemiyor.</div>';
      }
    }
    var ad = $('#gor-ad');
    if (ad) ad.textContent = d.ad || 'dosya';
    var sayi = $('#gor-sayi');
    if (sayi) sayi.textContent = (g.idx + 1) + ' / ' + g.liste.length + ' · ' + boyutYazi(d.boyut);
    var onceki = $('#gor-onceki');
    var sonraki = $('#gor-sonraki');
    if (onceki) onceki.disabled = g.idx <= 0;
    if (sonraki) sonraki.disabled = g.idx >= g.liste.length - 1;
  }

  function goruntuleGez(adim) {
    var g = S.gor;
    var yeni = g.idx + adim;
    if (yeni < 0 || yeni >= g.liste.length) return;
    g.idx = yeni;
    goruntuleCiz();
  }

  function goruntuleKapat() {
    var ic = $('#gor-icerik');
    if (ic) {
      var v = ic.querySelector ? ic.querySelector('video') : null;
      if (v && v.pause) { try { v.pause(); } catch (e) {} }
      ic.innerHTML = '';
    }
    var g = $('#goruntuleyici');
    if (g) g.classList.add('gizli');
    S.gor = { liste: [], idx: 0 };
  }

  function goruntuleBagla() {
    var k = $('#gor-kapat');
    if (k) k.addEventListener('click', goruntuleKapat);
    var o = $('#gor-onceki');
    if (o) o.addEventListener('click', function () { goruntuleGez(-1); });
    var s2 = $('#gor-sonraki');
    if (s2) s2.addEventListener('click', function () { goruntuleGez(1); });
    var ic = $('#gor-icerik');
    if (ic && ic.addEventListener) {
      var bx = null, by = null;
      ic.addEventListener('touchstart', function (ev) {
        var t = ev && ev.touches && ev.touches[0];
        if (!t) return;
        bx = t.clientX; by = t.clientY;
      });
      ic.addEventListener('touchend', function (ev) {
        if (bx == null) return;
        var t = ev && ev.changedTouches && ev.changedTouches[0];
        if (!t) { bx = null; return; }
        var dx = t.clientX - bx, dy = t.clientY - by;
        if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy) * 1.5) {
          goruntuleGez(dx < 0 ? 1 : -1);
        }
        bx = null; by = null;
      });
    }
  }

  function dosyaPaneli(id) {
    var d = dosyaBul(id);
    if (!d) return panelKapat();
    var mime = String(d.mime || '');
    var h = '<h3>' + kacis(d.ad || 'dosya') + '</h3>';
    var medya = mime.indexOf('image/') === 0 || mime.indexOf('video/') === 0 || mime.indexOf('audio/') === 0;
    if (mime.indexOf('image/') === 0) {
      h += '<div class="onizleme"><img src="m/' + kacis(d.id) + '" alt=""></div>';
    } else if (mime.indexOf('video/') === 0) {
      h += '<div class="onizleme"><video controls playsinline preload="metadata" src="m/' + kacis(d.id) + '"></video></div>';
    } else if (mime.indexOf('audio/') === 0) {
      h += '<div class="onizleme"><audio controls preload="metadata" src="m/' + kacis(d.id) + '"></audio></div>';
    }
    if (medya) {
      h += '<button class="mini genis" id="d-tamekran">⛶ Tam ekran görüntüleyici</button>';
    }
    h += '<div class="ayar-satir"><div><div class="ayar-ad">' + kacis(boyutYazi(d.boyut)) + '</div>' +
      '<div class="ayar-alt">Boyut · ' + kacis(tarihSaat(d.ts)) + '</div></div>' +
      '<div class="dosya-meta">' + dosyaSimge(mime) + ' ' + kacis(mime || 'bilinmiyor') + '</div></div>' +
      '<div class="kutu"><div class="dosya-id">SHA-256 ' + kacis(d.sha256 || '') + '</div></div>' +
      '<div class="ipucu">Dosya kasanın içinde AES-256-GCM ile şifreli durur; cihazda açık kopyası oluşmaz. ' +
      (S.ayar.tasi
        ? '“Taşı” açık: ekleme doğrulanınca orijinal dosya cihazdan silinir (silinemiyorsa bildirilir).'
        : '“Taşı” kapalı: orijinal dosya cihazda kalır; istersen dosya yöneticisinden sil.') + '</div>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="d-disa">Dışa aktar</button>' +
      '<button class="mini tehlike" id="d-sil">Sil</button>' +
      '<button class="mini vurgulu" id="d-ac">Aç</button></div>' +
      '<button class="mini genis" id="d-kapat">Kapat</button>';
    panelAc(h, 'dosya');

    var tam = $('#d-tamekran');
    if (tam) tam.addEventListener('click', function () { goruntuleAc(d.id); });
    var ac = $('#d-ac');
    if (ac) ac.addEventListener('click', function () {
      cagir('dosyaAc', { a: d.id }).then(function (r) {
        if (!r || !r.ok) toast((r && r.hata) || 'Dosya açılamadı');
      });
    });
    var disa = $('#d-disa');
    if (disa) disa.addEventListener('click', function () {
      cagir('dosyaDisariAktar', { a: d.id }).then(function (r) {
        if (!r || !r.ok) toast((r && r.hata) || 'Dışa aktarılamadı');
      });
    });
    var sil = $('#d-sil');
    if (sil) sil.addEventListener('click', function () {
      panelAc('<h3>Dosyayı sil</h3><div class="bilgi">“' + kacis(d.ad || 'dosya') +
        '” kasadan kalıcı olarak silinecek. Bu işlem geri alınamaz.</div>' +
        '<div class="dugme-satir"><button class="mini" id="d-sil-vazgec">Vazgeç</button>' +
        '<button class="mini tehlike" id="d-sil-onay">Sil</button></div>', 'dosya-sil');
      var v = $('#d-sil-vazgec');
      if (v) v.addEventListener('click', function () { dosyaPaneli(d.id); });
      var o = $('#d-sil-onay');
      if (o) o.addEventListener('click', function () {
        cagir('dosyaSil', { a: d.id }).then(function (r) {
          if (!r || !r.ok) return toast((r && r.hata) || 'Silinemedi');
          panelKapat();
          toast('Dosya silindi');
          dosyalariYukle();
        });
      });
    });
    var kapat = $('#d-kapat');
    if (kapat) kapat.addEventListener('click', panelKapat);
  }

  function listeyiCiz() {
    var liste = $('#kayit-listesi');
    var bos = $('#liste-bos');
    if (!liste) return;
    var q = String(S.arama || '').trim().toLowerCase();
    var suzulmus = S.kayitlar.filter(function (k) {
      if (!q) return true;
      var alanlar = [k.ad, k.kullanici, k.url, k.etiket, k.not];
      for (var i = 0; i < alanlar.length; i++) {
        if (String(alanlar[i] || '').toLowerCase().indexOf(q) >= 0) return true;
      }
      return false;
    });
    suzulmus.sort(function (a, b) {
      return String(a.ad || '').localeCompare(String(b.ad || ''), 'tr');
    });
    var h = '';
    suzulmus.forEach(function (k) {
      var tip = k.tip || 'giris';
      var alt = k.kullanici || k.url || k.etiket || TIP_AD[tip] || 'Kayıt';
      if (k.totp) alt = '⚙ ' + alt;
      h += '<div class="kayit" data-kayit="' + kacis(k.id) + '">' +
        '<div class="kayit-simge" style="background:' + kacis(TIP_RENK[tip] || TIP_RENK.diger) + '">' +
        (TIP_SIMGE[tip] || '📄') + '</div>' +
        '<div class="kayit-orta"><div class="kayit-ad">' + kacis(k.ad || '(adsız)') + '</div>' +
        '<div class="kayit-alt">' + kacis(alt) + '</div></div>' +
        '<div class="kayit-sag">›</div></div>';
    });
    liste.innerHTML = h;
    if (bos) {
      if (suzulmus.length === 0 && !q) bos.classList.remove('gizli'); else bos.classList.add('gizli');
    }
    $$('#kayit-listesi [data-kayit]').forEach(function (el) {
      el.addEventListener('click', function () {
        kayitPaneli(el.getAttribute('data-kayit'));
      });
    });
  }

  // ---------------------------------------------------------------- kayıt görüntüleme
  function kayitPaneli(id) {
    var k = id ? kayitBul(id) : null;
    S.kayitId = k ? k.id : null;
    if (!k) return kayitDuzenlePaneli(null);
    var tip = k.tip || 'giris';
    var h = '<h3>' + kacis(k.ad || '(adsız)') + '</h3>';
    if (k.kullanici) {
      h += '<div class="ayar-satir"><div><div class="ayar-ad secilebilir" id="p-kullanici">' +
        kacis(k.kullanici) + '</div><div class="ayar-alt">Kullanıcı adı</div></div>' +
        '<button class="mini" data-kopya="kullanici">Kopyala</button></div>';
    }
    if (k.sifre) {
      var gorunur = !!S.gosterildi[k.id];
      h += '<div class="ayar-satir"><div style="min-width:0"><div class="ayar-ad mono secilebilir" id="p-sifre">' +
        kacis(gorunur ? k.sifre : maske(k.sifre)) + '</div><div class="ayar-alt">Parola</div></div>' +
        '<button class="mini" id="p-goz">' + (gorunur ? 'Gizle' : 'Göster') + '</button>' +
        '<button class="mini vurgulu" data-kopya="sifre">Kopyala</button></div>';
    }
    if (k.totp) {
      h += '<div class="ayar-satir"><div><div class="ayar-ad"><span class="totp-kod" id="p-totp-kod">······</span>' +
        '<span class="totp-kalan" id="p-totp-kalan"></span></div><div class="ayar-alt">Tek kullanımlık kod (TOTP)</div></div>' +
        '<button class="mini" id="p-totp-yenile">⟳</button></div>';
    }
    if (k.url) {
      h += '<div class="ayar-satir"><div style="min-width:0"><div class="ayar-ad secilebilir">' +
        kacis(k.url) + '</div><div class="ayar-alt">Adres</div></div>' +
        '<button class="mini" data-kopya="url">Kopyala</button></div>';
    }
    if (k.not) {
      h += '<div class="ayar-satir"><div><div class="ayar-ad secilebilir" style="font-weight:500;white-space:pre-wrap">' +
        kacis(k.not) + '</div><div class="ayar-alt">Not</div></div></div>';
    }
    if (k.etiket) {
      h += '<div class="ayar-satir"><div><div class="ayar-ad">' + kacis(k.etiket) + '</div>' +
        '<div class="ayar-alt">Etiket</div></div></div>';
    }
    h += '<div class="dugme-satir">' +
      '<button class="mini" id="p-duzenle">Düzenle</button>' +
      '<button class="mini tehlike" id="p-sil">Sil</button>' +
      '<button class="mini vurgulu" id="p-kapat">Kapat</button></div>';
    panelAc(h, 'kayit');

    $$('#panel [data-kopya]').forEach(function (el) {
      el.addEventListener('click', function () {
        var alan = el.getAttribute('data-kopya');
        var deger = k[alan] || '';
        if (!deger) return;
        cagir('pano', { a: deger, b: S.ayar.panoSn }).then(function (r) {
          toast(r.ok ? (r.mesaj || 'Kopyalandı') : (r.hata || 'Kopyalanamadı'));
        });
      });
    });
    var goz = $('#p-goz');
    if (goz) goz.addEventListener('click', function () {
      S.gosterildi[k.id] = !S.gosterildi[k.id];
      kayitPaneli(k.id);
    });
    var duz = $('#p-duzenle');
    if (duz) duz.addEventListener('click', function () { kayitDuzenlePaneli(k); });
    var sil = $('#p-sil');
    if (sil) sil.addEventListener('click', function () {
      panelAc('<h3>Kaydı sil</h3><div class="bilgi">“' + kacis(k.ad || '') +
        '” kalıcı olarak silinecek. Bu işlem geri alınamaz.</div>' +
        '<div class="dugme-satir"><button class="mini" id="p-sil-vazgec">Vazgeç</button>' +
        '<button class="mini tehlike" id="p-sil-onay">Sil</button></div>', 'sil');
      var v = $('#p-sil-vazgec');
      if (v) v.addEventListener('click', function () { kayitPaneli(k.id); });
      var o = $('#p-sil-onay');
      if (o) o.addEventListener('click', function () {
        cagir('kayitSil', { a: k.id }).then(function (r) {
          if (!r.ok) return toast(r.hata || 'Silinemedi');
          S.gosterildi[k.id] = false;
          panelKapat();
          toast('Kayıt silindi');
          yukle();
        });
      });
    });
    var kapat = $('#p-kapat');
    if (kapat) kapat.addEventListener('click', panelKapat);

    totpBaslat(k);
  }

  function totpBaslat(k) {
    if (!k || !k.totp) return;
    var bitir = function () {
      if (S.totpZaman) { clearInterval(S.totpZaman); S.totpZaman = null; }
    };
    var yenile = function () {
      cagir('totp', { a: k.totp }).then(function (r) {
        var kodEl = $('#p-totp-kod');
        var kalanEl = $('#p-totp-kalan');
        if (!kodEl) { bitir(); return; }
        if (!r.ok) {
          kodEl.textContent = 'geçersiz';
          if (kalanEl) kalanEl.textContent = '';
          return;
        }
        var kod = String(r.kod || '');
        if (kod.length === 6) kod = kod.slice(0, 3) + ' ' + kod.slice(3);
        kodEl.textContent = kod;
        if (kalanEl) kalanEl.textContent = r.kalan + ' sn';
      });
    };
    yenile();
    bitir();
    S.totpZaman = setInterval(yenile, 1000);
    var y = $('#p-totp-yenile');
    if (y) y.addEventListener('click', yenile);
  }

  // ---------------------------------------------------------------- kayıt düzenleme
  function kayitDuzenlePaneli(k) {
    var tip = k && k.tip ? k.tip : 'giris';
    var h = '<h3>' + (k ? 'Kaydı düzenle' : 'Yeni kayıt') + '</h3>' +
      '<label>Kayıt türü</label>' +
      '<div class="secenek" id="f-tip">' +
      ['giris', 'kart', 'not', 'kimlik', 'diger'].map(function (t) {
        return '<button data-tip="' + t + '" class="' + (t === tip ? 'aktif' : '') + '">' +
          (TIP_SIMGE[t] || '') + ' ' + (TIP_AD[t] || t) + '</button>';
      }).join('') + '</div>' +
      '<label for="f-ad">Ad</label>' +
      '<input id="f-ad" type="text" autocomplete="off" placeholder="ör. E-posta · Gmail" value="' +
      kacis(k ? (k.ad || '') : '') + '">' +
      '<label for="f-kullanici">Kullanıcı adı / e-posta</label>' +
      '<input id="f-kullanici" type="text" autocomplete="off" autocapitalize="off" spellcheck="false" value="' +
      kacis(k ? (k.kullanici || '') : '') + '">' +
      '<label for="f-sifre">Parola</label>' +
      '<div class="alan">' +
      '<input id="f-sifre" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" value="' +
      kacis(k ? (k.sifre || '') : '') + '">' +
      '<button class="alan-gor" id="f-sifre-goz" title="Göster">👁</button>' +
      '</div>' +
      '<button class="mini genis" id="f-uret">⚙ Üretici ile parola oluştur</button>' +
      '<label for="f-totp">TOTP sırrı (isteğe bağlı)</label>' +
      '<input id="f-totp" type="text" autocomplete="off" autocapitalize="off" spellcheck="false" ' +
      'placeholder="otpauth://… ya da base32 sır" value="' + kacis(k ? (k.totp || '') : '') + '">' +
      '<label for="f-url">Adres (isteğe bağlı)</label>' +
      '<input id="f-url" type="text" autocomplete="off" autocapitalize="off" spellcheck="false" value="' +
      kacis(k ? (k.url || '') : '') + '">' +
      '<label for="f-etiket">Etiket (isteğe bağlı)</label>' +
      '<input id="f-etiket" type="text" autocomplete="off" value="' + kacis(k ? (k.etiket || '') : '') + '">' +
      '<label for="f-not">Not (isteğe bağlı)</label>' +
      '<textarea id="f-not" spellcheck="false">' + kacis(k ? (k.not || '') : '') + '</textarea>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="f-iptal">Vazgeç</button>' +
      '<button class="mini vurgulu" id="f-kaydet">Kaydet</button></div>' +
      '<div class="hata gizli" id="f-hata"></div>';
    panelAc(h, 'duzenle');

    var seciliTip = tip;
    $$('#panel [data-tip]').forEach(function (el) {
      el.addEventListener('click', function () {
        seciliTip = el.getAttribute('data-tip');
        $$('#panel [data-tip]').forEach(function (x) { x.classList.remove('aktif'); });
        el.classList.add('aktif');
      });
    });
    var goz = $('#f-sifre-goz');
    if (goz) goz.addEventListener('click', function () {
      var f = $('#f-sifre');
      if (f) f.type = (f.type === 'password') ? 'text' : 'password';
    });
    var uret = $('#f-uret');
    if (uret) uret.addEventListener('click', function () {
      cagir('uret', uretimArg(S.uretim)).then(function (r) {
        if (r && r.ok) {
          var f = $('#f-sifre');
          if (f) { f.value = r.sifre; f.type = 'text'; }
          toast('Parola üretildi · ' + Math.round(r.entropi || 0) + ' bit');
        }
      });
    });
    var iptal = $('#f-iptal');
    if (iptal) iptal.addEventListener('click', function () {
      if (k) kayitPaneli(k.id); else panelKapat();
    });
    var kaydet = $('#f-kaydet');
    if (kaydet) kaydet.addEventListener('click', function () {
      var veri = {
        id: k ? k.id : '',
        tip: seciliTip,
        ad: ($('#f-ad') || {}).value || '',
        kullanici: ($('#f-kullanici') || {}).value || '',
        sifre: ($('#f-sifre') || {}).value || '',
        url: ($('#f-url') || {}).value || '',
        not: ($('#f-not') || {}).value || '',
        totp: ($('#f-totp') || {}).value || '',
        etiket: ($('#f-etiket') || {}).value || ''
      };
      if (!veri.ad.trim()) return hataGoster('#f-hata', 'Kayıt adı gerekli');
      kaydet.disabled = true;
      cagir('kayitKaydet', { k: veri }).then(function (r) {
        kaydet.disabled = false;
        if (!r.ok) return hataGoster('#f-hata', r.hata || 'Kaydedilemedi');
        toast(r.mesaj || 'Kaydedildi');
        yukle().then(function () { if (r.id) kayitPaneli(r.id); else panelKapat(); });
      });
    });
  }

  // ---------------------------------------------------------------- üretici
  function uretimArg(u) {
    return {
      uzunluk: u.uzunluk, buyuk: u.buyuk, kucuk: u.kucuk, rakam: u.rakam,
      sembol: u.sembol, benzerHaric: u.benzerHaric
    };
  }

  function ureticiPaneli() {
    var u = S.uretim;
    var h = '<h3>Parola üretici</h3>' +
      '<div class="ayar-satir"><div><div class="ayar-ad">Uzunluk</div>' +
      '<div class="ayar-alt">' + u.uzunluk + ' karakter</div></div>' +
      '<input type="range" id="u-uzunluk" min="8" max="64" value="' + u.uzunluk + '" style="width:140px">' +
      '</div>' +
      '<div class="secenek" id="u-sec">' +
      '<button data-uret="buyuk" class="' + (u.buyuk ? 'aktif' : '') + '">A-Z</button>' +
      '<button data-uret="kucuk" class="' + (u.kucuk ? 'aktif' : '') + '">a-z</button>' +
      '<button data-uret="rakam" class="' + (u.rakam ? 'aktif' : '') + '">0-9</button>' +
      '<button data-uret="sembol" class="' + (u.sembol ? 'aktif' : '') + '">!#$</button>' +
      '<button data-uret="benzerHaric" class="' + (u.benzerHaric ? 'aktif' : '') + '">Benzer harf yok</button>' +
      '</div>' +
      '<div class="kutu"><div class="mono" id="u-sonuc">…</div></div>' +
      '<div class="ipucu" id="u-entropi"></div>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="u-kopyala">Kopyala</button>' +
      '<button class="mini vurgulu" id="u-uret">Yeni üret</button>' +
      '<button class="mini" id="u-kapat">Kapat</button></div>';
    panelAc(h, 'uretici');

    var uz = $('#u-uzunluk');
    if (uz) uz.addEventListener('input', function () {
      u.uzunluk = Math.max(8, Math.min(64, parseInt(uz.value, 10) || 20));
      ureticiPaneli();
      uretCiz();
    });
    $$('#panel [data-uret]').forEach(function (el) {
      el.addEventListener('click', function () {
        var alan = el.getAttribute('data-uret');
        u[alan] = !u[alan];
        if (!u.buyuk && !u.kucuk && !u.rakam && !u.sembol) u.kucuk = true;
        ureticiPaneli();
        uretCiz();
      });
    });
    var kapat = $('#u-kapat');
    if (kapat) kapat.addEventListener('click', panelKapat);
    var kop = $('#u-kopyala');
    if (kop) kop.addEventListener('click', function () {
      var s = ($('#u-sonuc') || {}).textContent || '';
      if (!s || s === '…') return;
      cagir('pano', { a: s, b: S.ayar.panoSn }).then(function (r) {
        toast(r.ok ? (r.mesaj || 'Kopyalandı') : (r.hata || 'Kopyalanamadı'));
      });
    });
    var yeni = $('#u-uret');
    if (yeni) yeni.addEventListener('click', uretCiz);
    uretCiz();
  }

  function uretCiz() {
    cagir('uret', uretimArg(S.uretim)).then(function (r) {
      var el = $('#u-sonuc');
      if (el && r && r.ok) el.textContent = r.sifre;
      var e = $('#u-entropi');
      if (e && r && r.ok) e.textContent = '≈ ' + Math.round(r.entropi || 0) + ' bit entropi';
    });
  }

  // ---------------------------------------------------------------- ayarlar
  function ayarlarPaneli() {
    var h = '<h3>Ayarlar</h3>' +
      '<div class="ayar-satir" id="a-parola"><div><div class="ayar-ad">Ana parolayı değiştir</div>' +
      '<div class="ayar-alt">Argon2id anahtarı yeniden türetilir</div></div>' +
      '<div class="ayar-deger">›</div></div>' +
      '<div class="ayar-satir" id="a-imha"><div><div class="ayar-ad">İmha parolası</div>' +
      '<div class="ayar-alt">' + (S.ayar.imha
        ? 'Ayarlı · kilit ekranında bu parola girilirse kasa açılır, dosyalar silinir; kayıtlar kalır'
        : 'Kilit ekranında bu parola girilirse kasa açılır, dosyalar silinir; kayıtlar kalır') + '</div></div>' +
      '<div class="ayar-deger">' + (S.ayar.imha ? 'Açık' : '›') + '</div></div>' +
      '<div class="ayar-satir" id="a-biyo"><div><div class="ayar-ad">Parmak iziyle aç</div>' +
      '<div class="ayar-alt">' + (S.biyo['var']
        ? (S.biyo.etkin && S.biyo.mod === 'zayif'
          ? '⚠ Zayıf (sınıf 2) sensör: anahtar kullanıcı doğrulaması istemez, onay uygulamada istenir. ' +
            'Mümkünse cihazın güçlü sensörlü modelini kullan.'
          : 'Anahtar donanım keystore’unda; parmak izi doğrulanmadan açılamaz')
        : ('Kullanılamıyor: ' + kacis(S.biyo.sebep || 'Android 9+ ve kayıtlı parmak izi gerekir'))) + '</div></div>' +
      '<button class="mini" id="a-biyo-dgm"' + (S.biyo['var'] ? '' : ' disabled') + '>' +
      (S.biyo.etkin ? 'Açık' : 'Kapalı') + '</button></div>' +
      '<div class="ayar-satir"><div><div class="ayar-ad">Dosya eklerken orijinali sil</div>' +
      '<div class="ayar-alt">Taşı: şifreli kopya kasaya alınır, galerideki aslı silinir</div></div>' +
      '<button class="mini" id="a-tasi">' + (S.ayar.tasi ? 'Açık' : 'Kapalı') + '</button></div>' +
      '<div class="ayar-satir" id="a-dogrula"><div><div class="ayar-ad">Kasa bütünlüğünü denetle</div>' +
      '<div class="ayar-alt">Bütün dosyalar çözülüp SHA-256 ile karşılaştırılır</div></div>' +
      '<div class="ayar-deger">✓</div></div>' +
      '<div class="ayar-satir" id="a-yedek"><div><div class="ayar-ad">Yedeği dosyaya kaydet</div>' +
      '<div class="ayar-alt">Yalnız kayıtlar · şifreli kasa dosyası (.oxkasa)</div></div>' +
      '<div class="ayar-deger">›</div></div>' +
      '<div class="ayar-satir" id="a-tamyedek"><div><div class="ayar-ad">Tam yedeği kaydet</div>' +
      '<div class="ayar-alt">Kasa + bütün dosyalar · .zip (şifreli)</div></div>' +
      '<div class="ayar-deger">›</div></div>' +
      '<div class="ayar-satir" id="a-geri"><div><div class="ayar-ad">Yedekten geri yükle</div>' +
      '<div class="ayar-alt">.oxkasa ya da .zip · kasa o parolayla açılır</div></div>' +
      '<div class="ayar-deger">›</div></div>' +
      '<div class="ayar-satir"><div><div class="ayar-ad">Çıkışta süreci kapat</div>' +
      '<div class="ayar-alt">Bellekte kalan kalıntılar da bırakılır; uygulama sıfırdan açılır ' +
      '(parola / parmak izi sorulur)</div></div>' +
      '<button class="mini" id="a-surec">' + (S.ayar.surecKapat ? 'Açık' : 'Kapalı') + '</button></div>' +
      '<div class="ayar-satir"><div><div class="ayar-ad">Uygulamadan çıkınca kilitle</div>' +
      '<div class="ayar-alt">Hemen: anahtar bellekten silinir, önbellek + pano temizlenir</div></div>' +
      '<button class="mini" id="a-kilit">' + kilitAdi(S.ayar.kilitSn) + '</button></div>' +
      '<div class="ayar-satir"><div><div class="ayar-ad">Panoyu temizle</div>' +
      '<div class="ayar-alt">Kopyalanan sır kaç saniye sonra silinsin</div></div>' +
      '<button class="mini" id="a-pano">' + panoAdi(S.ayar.panoSn) + '</button></div>' +
      '<div class="ayar-satir" id="a-gunc"><div><div class="ayar-ad">Güncellemeyi denetle</div>' +
      '<div class="ayar-alt" id="a-gunc-alt">Sürüm ' + kacis(S.surum || '?') + '</div></div>' +
      '<div class="ayar-deger">⟳</div></div>' +
      '<div class="ayar-satir"><div><div class="ayar-ad">Kriptografi</div>' +
      '<div class="ayar-alt">AES-256-GCM · Argon2id (64 MiB, t=3, p=4) · HKDF-SHA256<br>Cihazdan çıkan veri: yok</div></div></div>' +
      '<div class="dugme-satir">' +
      '<button class="mini tehlike" id="a-sil">Kasayı sil</button>' +
      '<button class="mini vurgulu" id="a-kapat">Kapat</button></div>';
    panelAc(h, 'ayar');

    var kapat = $('#a-kapat');
    if (kapat) kapat.addEventListener('click', panelKapat);
    var parola = $('#a-parola');
    if (parola) parola.addEventListener('click', parolaDegistirPaneli);
    var imha = $('#a-imha');
    if (imha) imha.addEventListener('click', imhaPaneli);
    var yedek = $('#a-yedek');
    if (yedek) yedek.addEventListener('click', function () {
      cagir('yedekAl').then(function (r) {
        if (!r.ok) return toast(r.hata || 'Yedek alınamadı');
        cagir('dosyaKaydet', { a: r.icerik, b: r.ad || 'OX-Kasa-yedek.oxkasa' }).then(function (x) {
          toast(x.ok ? 'Kaydetme ekranı açıldı' : (x.hata || 'Açılamadı'));
        });
      });
    });
    var geri = $('#a-geri');
    if (geri) geri.addEventListener('click', function () {
      cagir('yedekAc').then(function (r) {
        if (!r.ok) toast(r.hata || 'Dosya seçilemedi');
      });
    });
    var tamyedek = $('#a-tamyedek');
    if (tamyedek) tamyedek.addEventListener('click', function () {
      cagir('tamYedekKaydet').then(function (r) {
        if (!r || !r.ok) toast((r && r.hata) || 'Tam yedek alınamadı');
      });
    });
    var biyoDgm = $('#a-biyo-dgm');
    if (biyoDgm) biyoDgm.addEventListener('click', function () {
      if (!S.biyo['var']) return toast('Kullanılamıyor: ' + (S.biyo.sebep || 'parmak izi yok'));
      if (S.biyo.etkin) {
        cagir('biyoKapat').then(function (r) {
          toast((r && r.mesaj) || 'Parmak iziyle açma kapatıldı');
          ayarYenile().then(ayarlarPaneli);
        });
        return;
      }
      biyoDgm.disabled = true;
      toast('Parmak izini doğrula…');
      cagir('biyoEtkinlestir').then(function (r) {
        if (!r || !r.ok) {
          biyoDgm.disabled = false;
          toast((r && r.hata) || 'Parmak izi başlatılamadı');
        }
      });
    });
    var tasiDgm = $('#a-tasi');
    if (tasiDgm) tasiDgm.addEventListener('click', function () {
      var yeni = !S.ayar.tasi;
      cagir('ayarYaz', { a: 'tasi', b: yeni ? 1 : 0 }).then(function (r) {
        if (r && r.ok) {
          S.ayar.tasi = !!r.tasi;
          toast(S.ayar.tasi ? 'Dosyalar kasaya taşınacak (orijinal silinir)' : 'Dosyalar kopyalanacak (orijinal kalır)');
        }
        ayarlarPaneli();
      });
    });
    var surecDgm = $('#a-surec');
    if (surecDgm) surecDgm.addEventListener('click', function () {
      var yeni = !S.ayar.surecKapat;
      cagir('ayarYaz', { a: 'surecKapat', b: yeni ? 1 : 0 }).then(function (r) {
        if (r && r.ok) {
          S.ayar.surecKapat = r.surecKapat !== false;
          toast(S.ayar.surecKapat ? 'Çıkışta süreç kapatılacak' : 'Çıkışta süreç açık kalacak');
        }
        ayarlarPaneli();
      });
    });
    var dogrula = $('#a-dogrula');
    if (dogrula) dogrula.addEventListener('click', function () {
      dogrula.disabled = true;
      toast('Dosyalar denetleniyor…');
      cagir('kasaDogrula').then(function (r) {
        dogrula.disabled = false;
        if (!r || !r.ok) return toast((r && r.hata) || 'Denetlenemedi');
        var bozuk = (r.bozuk && r.bozuk.length) || 0;
        toast(bozuk === 0 ? ('Bütün dosyalar sağlam (' + (r.saglam || 0) + ')')
          : (bozuk + ' dosya bozuk: ' + String((r.bozuk || []).join(', '))));
      });
    });
    var kilit = $('#a-kilit');
    if (kilit) kilit.addEventListener('click', function () {
      var sira = [0, 15, 30, 60, 300];
      var i = sira.indexOf(Number(S.ayar.kilitSn));
      var yeni = sira[(i + 1) % sira.length];
      cagir('ayarYaz', { a: 'kilitSn', b: yeni }).then(function (r) {
        if (r.ok) { S.ayar.kilitSn = r.kilitSn; S.ayar.panoSn = r.panoSn; }
        ayarlarPaneli();
      });
    });
    var pano = $('#a-pano');
    if (pano) pano.addEventListener('click', function () {
      var sira = [0, 15, 30, 60, 300];
      var i = sira.indexOf(Number(S.ayar.panoSn));
      var yeni = sira[(i + 1) % sira.length];
      cagir('ayarYaz', { a: 'panoSn', b: yeni }).then(function (r) {
        if (r.ok) { S.ayar.kilitSn = r.kilitSn; S.ayar.panoSn = r.panoSn; }
        ayarlarPaneli();
      });
    });
    var gunc = $('#a-gunc');
    if (gunc) gunc.addEventListener('click', function () {
      var alt = $('#a-gunc-alt');
      if (alt) alt.textContent = 'Denetleniyor…';
      cagir('guncellemeKontrol').then(function (r) {
        if (!r.ok) { if (alt) alt.textContent = r.hata || 'Denetlenemedi'; return; }
        if (r.guncel) { if (alt) alt.textContent = 'Sürüm güncel (' + (S.surum || '?') + ')'; toast('Uygulama güncel'); }
        else guncellemeGoster(r);
      });
    });
    var sil = $('#a-sil');
    if (sil) sil.addEventListener('click', kasaSilPaneli);
  }

  function kilitAdi(sn) {
    if (Number(sn) === 0) return 'Hemen';
    if (Number(sn) < 60) return sn + ' sn';
    return (sn / 60) + ' dk';
  }
  function panoAdi(sn) {
    if (Number(sn) === 0) return 'Temizleme yok';
    return sn + ' sn';
  }

  function parolaDegistirPaneli() {
    var h = '<h3>Ana parolayı değiştir</h3>' +
      '<label for="pd-eski">Mevcut parola</label>' +
      '<input id="pd-eski" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false">' +
      '<label for="pd-yeni">Yeni parola</label>' +
      '<input id="pd-yeni" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="en az 8 karakter">' +
      '<div class="hata gizli" id="pd-hata"></div>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="pd-iptal">Vazgeç</button>' +
      '<button class="mini vurgulu" id="pd-kaydet">Değiştir</button></div>';
    panelAc(h, 'parola');
    var iptal = $('#pd-iptal');
    if (iptal) iptal.addEventListener('click', ayarlarPaneli);
    var kaydet = $('#pd-kaydet');
    if (kaydet) kaydet.addEventListener('click', function () {
      var eski = ($('#pd-eski') || {}).value || '';
      var yeni = ($('#pd-yeni') || {}).value || '';
      hataGoster('#pd-hata', '');
      if (yeni.length < 8) return hataGoster('#pd-hata', 'Yeni parola en az 8 karakter olmalı');
      kaydet.disabled = true;
      cagir('sifreDegistir', { a: eski, b: yeni }).then(function (r) {
        kaydet.disabled = false;
        if (!r.ok) return hataGoster('#pd-hata', r.hata || 'Değiştirilemedi');
        toast(r.mesaj || 'Parola değiştirildi');
        ayarlarPaneli();
      });
    });
  }

  // ---------------------------------------------------------------- imha parolası
  function imhaPaneli() {
    var varMi = !!S.ayar.imha;
    var h = '<h3>İmha parolası</h3>' +
      '<div class="bilgi">İmha parolası <b>ana paroladan farklı</b> olmalı ve <b>aynı kilit ekranına</b> yazılır. ' +
      'Bu parola girildiğinde kasa yine açılır; ancak <b>içindeki bütün dosyalar (fotoğraf, video, belge) ' +
      'kalıcı olarak silinir</b>. Parola kayıtları, notlar, kartlar ve TOTP kodları aynen kalır. ' +
      'Daha önce kaydedilmiş tam yedekler (zip) bundan etkilenmez.' +
      (varMi ? ' Şu an <b>ayarlı</b>.' : '') + '</div>' +
      '<label for="im-parola">' + (varMi ? 'Yeni imha parolası' : 'İmha parolası') + '</label>' +
      '<input id="im-parola" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" ' +
      'spellcheck="false" placeholder="en az 8 karakter">' +
      '<label for="im-parola2">Tekrar</label>' +
      '<input id="im-parola2" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false">' +
      '<div class="hata gizli" id="im-hata"></div>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="im-iptal">Vazgeç</button>' +
      (varMi ? '<button class="mini tehlike" id="im-kaldir">Kaldır</button>' : '') +
      '<button class="mini vurgulu" id="im-kaydet">' + (varMi ? 'Değiştir' : 'Ayarla') + '</button></div>';
    panelAc(h, 'imha');
    var iptal = $('#im-iptal');
    if (iptal) iptal.addEventListener('click', ayarlarPaneli);
    var kaydet = $('#im-kaydet');
    if (kaydet) kaydet.addEventListener('click', function () {
      var p1 = ($('#im-parola') || {}).value || '';
      var p2 = ($('#im-parola2') || {}).value || '';
      hataGoster('#im-hata', '');
      if (p1.length < 8) return hataGoster('#im-hata', 'İmha parolası en az 8 karakter olmalı');
      if (p1 !== p2) return hataGoster('#im-hata', 'Parolalar aynı değil');
      kaydet.disabled = true;
      cagir('imhaAyarla', { a: p1 }).then(function (r) {
        kaydet.disabled = false;
        if (!r.ok) return hataGoster('#im-hata', r.hata || 'Ayarlanamadı');
        toast(r.mesaj || 'İmha parolası ayarlandı');
        ayarYenile().then(ayarlarPaneli);
      });
    });
    var kaldir = $('#im-kaldir');
    if (kaldir) kaldir.addEventListener('click', function () {
      kaldir.disabled = true;
      cagir('imhaKaldir').then(function (r) {
        kaldir.disabled = false;
        if (!r.ok) return hataGoster('#im-hata', r.hata || 'Kaldırılamadı');
        toast(r.mesaj || 'İmha parolası kaldırıldı');
        ayarYenile().then(ayarlarPaneli);
      });
    });
  }

  function kasaSilPaneli() {
    var h = '<h3>Kasayı sil</h3>' +
      '<div class="bilgi">Bütün kayıtların ve kasan bu cihazdan kalıcı olarak silinir. ' +
      'Yedeğin yoksa geri alınamaz. Bunu yapmak için ana parolanı yaz.</div>' +
      '<label for="ks-parola">Ana parola</label>' +
      '<input id="ks-parola" type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false">' +
      '<div class="hata gizli" id="ks-hata"></div>' +
      '<div class="dugme-satir">' +
      '<button class="mini" id="ks-iptal">Vazgeç</button>' +
      '<button class="mini tehlike" id="ks-onay">Sil</button></div>';
    panelAc(h, 'sil');
    var iptal = $('#ks-iptal');
    if (iptal) iptal.addEventListener('click', ayarlarPaneli);
    var onay = $('#ks-onay');
    if (onay) onay.addEventListener('click', function () {
      var s = ($('#ks-parola') || {}).value || '';
      hataGoster('#ks-hata', '');
      onay.disabled = true;
      cagir('kasaSil', { a: s }).then(function (r) {
        onay.disabled = false;
        if (!r.ok) return hataGoster('#ks-hata', r.hata || 'Silinemedi');
        S.kayitlar = [];
        panelKapat();
        toast('Kasa silindi');
        kurulumBasla();
      });
    });
  }

  // ================================================================== GÜNCELLEME
  function guncellemeZorla() {
    cagir('guncellemeKontrol').then(function (r) {
      if (r && r.ok && r.guncel === false) guncellemeGoster(r);
      else guncellemeGoster({ surum: '?', notlar: '', url: '', mevcut: S.surum });
    });
  }

  function guncellemeGoster(r) {
    S.guncelleme = r || {};
    var kat = $('#guncelleme-katman');
    if (!kat) return;
    kat.classList.remove('gizli');
    var surum = $('#gunc-surum');
    if (surum) surum.textContent = 'Yeni sürüm: v' + (S.guncelleme.surum || '?') +
      ' · Mevcut: v' + (S.guncelleme.mevcut || S.surum || '?');
    var notlar = $('#gunc-notlar');
    if (notlar) notlar.textContent = S.guncelleme.notlar || '';
    hataGoster('#gunc-hata', '');
  }

  function guncellemeBagla() {
    var indir = $('#gunc-indir');
    if (indir) indir.addEventListener('click', function () {
      var r = S.guncelleme || {};
      if (!r.url) return hataGoster('#gunc-hata', 'İndirme adresi yok. Sayfayı tarayıcıda açıp APK’yı elle indir.');
      hataGoster('#gunc-hata', '');
      indir.disabled = true;
      indir.textContent = 'İndiriliyor…';
      var yuz = $('#gunc-yuzde');
      if (yuz) yuz.classList.remove('gizli');
      cagir('guncellemeIndir', { a: r.url }).then(function (x) {
        indir.disabled = false;
        indir.textContent = 'İndir ve kur';
        if (!x.ok) return hataGoster('#gunc-hata', x.hata || 'İndirilemedi');
        cagir('guncellemeKur').then(function (k) {
          if (!k.ok) return hataGoster('#gunc-hata', k.hata || 'Kurulum açılamadı');
          toast('Kurulum ekranı açıldı');
        });
      });
    });
    var tar = $('#gunc-tarayici');
    if (tar) tar.addEventListener('click', function () {
      var r = S.guncelleme || {};
      cagir('guncellemeAc', { a: r.sayfa || r.url || '' });
    });
  }

  // ================================================================== OLAYLAR
  window.__olay = function (zarf) {
    var ad = zarf && zarf.olay;
    var v = zarf ? zarf.veri : null;
    if (ad === 'kilitlendi') {
      biyoBekliyor = false;
      var tu = document.getElementById('tasindi-uyari');
      if (tu) { tu.textContent = ''; tu.classList.add('gizli'); }
      goruntuleKapat();
      var dl = $('#dosya-listesi');
      if (dl) dl.innerHTML = '';
      S.kayitlar = [];
      S.dosyalar = [];
      S.gosterildi = {};
      panelKapat();
      kilitBasla();
      var alt = $('#kilit-alt');
      if (alt) alt.textContent = (v === 'ekran-kapandi') ? 'Ekran kapandı · kasa kilitlendi'
        : (v === 'otomatik' ? 'Otomatik kilitlendi' : 'Kasa kilitli');
      var gp = $('#g-parola');
      if (gp) gp.value = '';
      hataGoster('#g-hata', '');
    } else if (ad === 'guncelleme') {
      if (v && v.guncel === false) guncellemeGoster(v);
      else if (v && v.durum === 'indiriliyor') {
        var yuz = $('#gunc-yuzde');
        if (yuz) yuz.classList.remove('gizli');
        var cubuk = $('#gunc-cubuk');
        if (cubuk && v.yuzde >= 0) cubuk.style.width = v.yuzde + '%';
      }
    } else if (ad === 'guncellemeEngel') {
      guncellemeZorla();
    } else if (ad === 'dosyaKaydedildi') {
      toast(v && v.ok ? (v.mesaj || 'Yedek kaydedildi') : ((v && v.hata) || 'Kaydedilemedi'));
    } else if (ad === 'biyoSonuc') {
      biyoBekliyor = false;
      var islem = v && v.islem;
      if (islem === 'ac') {
        if (v && v.ok) {
          var gpb = $('#g-parola');
          if (gpb) gpb.value = '';
          hataGoster('#g-hata', '');
          kasaAc();
        } else {
          hataGoster('#g-hata', (v && v.hata) || 'Parmak iziyle açılamadı');
          biyoDurumYenile();
        }
      } else if (islem === 'etkinlestir') {
        toast(v && v.ok ? (v.mesaj || 'Parmak iziyle açma etkinleştirildi')
          : ((v && v.hata) || 'Parmak izi etkinleştirilemedi'));
        ayarYenile().then(function () {
          if (S.panelTur === 'ayar') ayarlarPaneli();
          biyoDurumYenile();
        });
      }
    } else if (ad === 'dosyalarTasindi') {
      if (!v) return;
      if (v.mesaj) toast(v.mesaj);
      var tasindiUyari = document.getElementById('tasindi-uyari');
      if (tasindiUyari) {
        if (v.kalan > 0 && !v.iptal) {
          // silinemeyenler için kalıcı uyarı (toast kaçabilir)
          tasindiUyari.textContent = '⚠ ' + v.mesaj;
          tasindiUyari.classList.remove('gizli');
        } else {
          tasindiUyari.textContent = '';
          tasindiUyari.classList.add('gizli');
        }
      }
    } else if (ad === 'dosyalarEklendi') {
      if (v && v.ok) {
        var eklenen = (v.liste && v.liste.length) ? v.liste.length : 0;
        toast(eklenen > 0 ? (eklenen + ' dosya şifrelenip kasaya eklendi') : (v.mesaj || 'Dosya eklendi'));
        S.bolum = 'dosya';
        bolumCiz();
        dosyalariYukle();
      } else {
        toast((v && v.hata) || 'Dosya eklenemedi');
      }
    } else if (ad === 'dosyaAcildi') {
      if (v && !v.ok) toast(v.hata || 'Dosya açılamadı');
    } else if (ad === 'dosyaDisaAktarildi') {
      toast(v && v.ok ? (v.mesaj || 'Dışa aktarıldı') : ((v && v.hata) || 'Dışa aktarılamadı'));
    } else if (ad === 'yedekYuklendi') {
      if (!v || !v.ok) { toast((v && v.hata) || 'Yedek yüklenemedi'); return; }
      S.kayitlar = [];
      S.dosyalar = [];
      panelKapat();
      toast(v.mesaj || 'Tam yedek yüklendi');
      kilitBasla();
      biyoDurumYenile();
      var gp2 = $('#g-parola');
      if (gp2) gp2.value = '';
    } else if (ad === 'dosyaIcerik') {
      if (!v || !v.ok) return toast((v && v.hata) || 'Dosya okunamadı');
      cagir('yedekYukle', { a: v.icerik }).then(function (r) {
        if (!r.ok) return toast(r.hata || 'Yedek yüklenemedi');
        S.kayitlar = [];
        panelKapat();
        toast(r.mesaj || 'Yedek yüklendi');
        kilitBasla();
        biyoDurumYenile();
        var gp = $('#g-parola');
        if (gp) gp.value = '';
      });
    } else if (ad === 'hata') {
      toast(typeof v === 'string' ? v : (v && v.hata) || 'Bir hata oluştu');
    }
  };

  window.__geri = function () {
    var gor = $('#goruntuleyici');
    if (gor && !gor.classList.contains('gizli')) { goruntuleKapat(); return true; }
    var gunc = $('#guncelleme-katman');
    if (gunc && !gunc.classList.contains('gizli')) return true;
    var kur = $('#kurtarma-katman');
    if (kur && !kur.classList.contains('gizli')) { kurtarmaKapat(); return true; }
    var kat = $('#katman');
    if (kat && !kat.classList.contains('gizli')) { panelKapat(); return true; }
    return false;
  };

  // ================================================================== BAŞLAT
  function guncellemeDene(sessiz) {
    return cagir('guncellemeKontrol').then(function (r) {
      if (!r || !r.ok) return;
      if (r.guncel === false) guncellemeGoster(r);
      else if (!sessiz) toast('Uygulama güncel (' + (S.surum || '?') + ')');
    });
  }

  function basla() {
    guncellemeBagla();
    cagir('durum').then(function (d) {
      if (!d || d.ok === false) {
        // Köprü hazır değilse yine de kilidi göster
        ekran('kilit');
        kilitBasla();
        return;
      }
      S.surum = d.surum || '';
      if (d.ayar) S.ayar = d.ayar;
      var alt = $('#kasa-alt');
      if (alt) alt.textContent = 'v' + S.surum + ' · AES-256-GCM · Argon2id';
      if (d.engel) { guncellemeZorla(); return; }
      if (!d.kurulu) {
        kurulumBasla();
      } else {
        kilitBasla();
        biyoDurumYenile();
      }
      guncellemeDene(true);
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', basla);
  } else {
    basla();
  }
})();
