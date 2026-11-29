/* SMM Köməkçisi — bütün məlumat telefonda (localStorage) saxlanır. */
(function () {
  'use strict';

  // ---------- Native körpü (Android) və brauzer üçün ehtiyat ----------
  const N = window.Android || null;
  const native = {
    copy(text) {
      if (N && N.copy) { N.copy(text); return Promise.resolve(); }
      if (navigator.clipboard) return navigator.clipboard.writeText(text);
      return Promise.reject(new Error('no clipboard'));
    },
    share(text, title) {
      if (N && N.share) { N.share(text, title || 'SMM Köməkçisi'); return; }
      if (navigator.share) { navigator.share({ title, text }).catch(() => {}); return; }
      native.copy(text).then(() => toast('Kopyalandı'));
    },
    open(url) {
      if (N && N.openUrl) { N.openUrl(url); return; }
      window.open(url, '_blank');
    },
    schedule(id, ts, title, body) { if (N && N.schedule) N.schedule(id, ts, title, body); },
    cancel(id) { if (N && N.cancel) N.cancel(id); },
  };

  // ---------- Saxlama ----------
  const KEY = 'smm.v1';
  const DEFAULT_PRICES = [
    { id: 'p1', name: 'Post dizaynı', price: 15 },
    { id: 'p2', name: 'Reels montajı', price: 30 },
    { id: 'p3', name: 'Story dizaynı', price: 8 },
    { id: 'p4', name: 'Karusel (slayd post)', price: 25 },
    { id: 'p5', name: 'Kontent plan (aylıq)', price: 60 },
    { id: 'p6', name: 'Hesabın idarəsi (aylıq)', price: 250 },
    { id: 'p7', name: 'Reklamın idarəsi (aylıq)', price: 100 },
    { id: 'p8', name: 'Foto/video çəkiliş (saat)', price: 40 },
  ];
  const DEFAULT_CHECK = [
    'İlk 3 saniyədə güclü hook var',
    'Video 9:16 (şaquli) formatdadır',
    'Işıq yaxşıdır, üz aydın görünür',
    'Səs aydındır, küy yoxdur',
    'Kamera linzası silinib',
    'Subtitr əlavə olunub',
    'Musiqi səsi danışığı batırmır',
    'Sonda aydın çağırış (CTA) var',
    'Cover (üz qabığı) şəkli seçilib',
    'Caption yazılıb, açar sözlər əvvəldədir',
    '3-5 uyğun hashtag seçilib',
    'Paylaşma vaxtı plana yazılıb',
  ];

  function blank() {
    return {
      posts: [], captions: [], hashtags: [], clients: [], stats: [], reels: [],
      prices: DEFAULT_PRICES.map(p => ({ ...p })),
      checklist: DEFAULT_CHECK.map((t, i) => ({ id: 'c' + i, text: t, done: false })),
      calc: { qty: {}, discount: 0, client: '' },
    };
  }
  let db;
  try {
    db = Object.assign(blank(), JSON.parse(localStorage.getItem(KEY) || '{}'));
  } catch (e) { db = blank(); }
  function save() {
    try { localStorage.setItem(KEY, JSON.stringify(db)); }
    catch (e) { toast('Yadda saxlamaq alınmadı'); }
  }

  // ---------- Köməkçilər ----------
  const $ = (s, r = document) => r.querySelector(s);
  const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const pad = n => String(n).padStart(2, '0');
  const iso = d => d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate());
  const todayIso = () => iso(new Date());
  const MONTHS = ['Yanvar', 'Fevral', 'Mart', 'Aprel', 'May', 'İyun', 'İyul', 'Avqust', 'Sentyabr', 'Oktyabr', 'Noyabr', 'Dekabr'];
  const DOW = ['B.e', 'Ç.a', 'Ç', 'C.a', 'C', 'Ş', 'B'];
  function fmtDate(s) {
    if (!s) return '';
    const [y, m, d] = s.split('-').map(Number);
    return d + ' ' + MONTHS[m - 1] + (y !== new Date().getFullYear() ? ' ' + y : '');
  }
  function num(v) { const n = parseFloat(String(v).replace(',', '.')); return isNaN(n) ? 0 : n; }
  function fmtNum(n) { return Math.round(n).toLocaleString('az-AZ').replace(/,/g, ' '); }
  function hashId(s) { let h = 0; for (const c of s) h = (h * 31 + c.charCodeAt(0)) | 0; return Math.abs(h); }

  let toastTimer;
  function toast(msg) {
    const t = $('#toast'); t.textContent = msg; t.hidden = false;
    clearTimeout(toastTimer); toastTimer = setTimeout(() => { t.hidden = true; }, 1800);
  }
  function copy(text, msg) { native.copy(text).then(() => toast(msg || 'Kopyalandı ✓')).catch(() => toast('Kopyalamaq alınmadı')); }

  const STATUS_POST = [['ideya', 'İdeya'], ['hazirlanir', 'Hazırlanır'], ['hazir', 'Hazırdır'], ['paylasildi', 'Paylaşıldı']];
  const STATUS_CLIENT = [['maraqlanir', 'Maraqlanır'], ['danisiq', 'Danışıq gedir'], ['yazildi', 'Yazıldı'], ['odedi', 'Ödədi'], ['imtina', 'İmtina etdi']];
  const TYPES = ['Reels', 'Post', 'Karusel', 'Story', 'Canlı yayım'];
  const PLATFORMS = ['Instagram', 'TikTok', 'Facebook', 'YouTube', 'Telegram'];
  const label = (list, k) => (list.find(x => x[0] === k) || [k, k])[1];
  const badge = (list, k) => `<span class="badge s-${esc(k)}">${esc(label(list, k))}</span>`;

  // ---------- Forma pəncərəsi ----------
  function openSheet(title, html, onMount) {
    $('#sheetTitle').textContent = title;
    $('#sheetBody').innerHTML = html;
    $('#sheetBackdrop').hidden = false;
    if (onMount) onMount($('#sheetBody'));
  }
  function closeSheet() { $('#sheetBackdrop').hidden = true; $('#sheetBody').innerHTML = ''; }
  $('#sheetClose').onclick = closeSheet;
  $('#sheetBackdrop').addEventListener('click', e => { if (e.target.id === 'sheetBackdrop') closeSheet(); });

  function fieldHtml(f, v) {
    const val = v == null ? (f.def == null ? '' : f.def) : v;
    const id = 'f_' + f.k;
    if (f.type === 'check') return `<div class="field check"><label><input type="checkbox" id="${id}" ${val ? 'checked' : ''}> ${esc(f.label)}</label></div>`;
    let input;
    if (f.type === 'textarea') input = `<textarea id="${id}" placeholder="${esc(f.ph || '')}">${esc(val)}</textarea>`;
    else if (f.type === 'select') input = `<select id="${id}">${f.options.map(o => { const [k, l] = Array.isArray(o) ? o : [o, o]; return `<option value="${esc(k)}" ${k === val ? 'selected' : ''}>${esc(l)}</option>`; }).join('')}</select>`;
    else input = `<input id="${id}" type="${f.type || 'text'}" ${f.type === 'number' ? 'inputmode="decimal" step="any"' : ''} value="${esc(val)}" placeholder="${esc(f.ph || '')}">`;
    return `<div class="field"><label for="${id}">${esc(f.label)}</label>${input}</div>`;
  }
  function form({ title, fields, item, onSave, onDelete, extra }) {
    const rows = [];
    for (let i = 0; i < fields.length; i++) {
      const f = fields[i];
      if (f.half && fields[i + 1] && fields[i + 1].half) {
        rows.push(`<div class="two">${fieldHtml(f, item && item[f.k])}${fieldHtml(fields[i + 1], item && item[fields[i + 1].k])}</div>`);
        i++;
      } else rows.push(fieldHtml(f, item && item[f.k]));
    }
    const html = rows.join('') + (extra || '') +
      `<button class="btn block" id="fSave">Yadda saxla</button>` +
      (onDelete ? `<button class="btn danger block" id="fDel" style="margin-top:8px">Sil</button>` : '');
    openSheet(title, html, body => {
      $('#fSave', body).onclick = () => {
        const out = {};
        for (const f of fields) {
          const el = $('#f_' + f.k, body);
          out[f.k] = f.type === 'check' ? el.checked : el.value.trim();
        }
        const req = fields.find(f => f.req && !out[f.k]);
        if (req) { toast(req.label + ' boş ola bilməz'); return; }
        onSave(out); save(); closeSheet(); render();
      };
      if (onDelete) $('#fDel', body).onclick = () => {
        if (confirm('Silinsin?')) { onDelete(); save(); closeSheet(); render(); toast('Silindi'); }
      };
    });
  }
  function upsert(list, item, data) {
    if (item) Object.assign(item, data);
    else { item = { id: uid(), created: Date.now(), ...data }; list.push(item); }
    return item;
  }
  function remove(list, item) { const i = list.indexOf(item); if (i >= 0) list.splice(i, 1); }

  // ---------- Xatırlatmalar ----------
  function reminderTs(p) {
    if (!p.remind || !p.date || p.status === 'paylasildi') return 0;
    const [y, m, d] = p.date.split('-').map(Number);
    const [hh, mm] = (p.time || '10:00').split(':').map(Number);
    return new Date(y, m - 1, d, hh, mm).getTime();
  }
  function syncReminder(p) {
    const id = hashId(p.id);
    native.cancel(id);
    const ts = reminderTs(p);
    if (ts > Date.now()) native.schedule(id, ts, '⏰ Paylaşma vaxtıdır: ' + (p.title || ''), (p.type || '') + ' · ' + (p.platform || ''));
  }

  // ---------- Vəziyyət ----------
  const state = {
    tab: 'plan', sub: null,
    calMonth: (() => { const d = new Date(); return new Date(d.getFullYear(), d.getMonth(), 1); })(),
    selDay: todayIso(),
    textsTab: 'captions', textCat: 'Hamısı', textQ: '',
    clientFilter: 'all', clientQ: '',
  };

  // =====================================================================
  // 1) KONTENT PLANLAYICI
  // =====================================================================
  const postFields = [
    { k: 'title', label: 'Başlıq / mövzu', req: true, ph: 'məs. Kursun 3 üstünlüyü' },
    { k: 'date', label: 'Tarix', type: 'date', half: true },
    { k: 'time', label: 'Saat', type: 'time', half: true, def: '19:00' },
    { k: 'type', label: 'Növ', type: 'select', options: TYPES, half: true },
    { k: 'platform', label: 'Platforma', type: 'select', options: PLATFORMS, half: true },
    { k: 'status', label: 'Status', type: 'select', options: STATUS_POST },
    { k: 'caption', label: 'Caption (mətn)', type: 'textarea' },
    { k: 'notes', label: 'Qeydlər', type: 'textarea', ph: 'Çəkiliş fikirləri, lazım olanlar…' },
    { k: 'remind', label: 'Vaxtı gələndə xatırlat (bildiriş)', type: 'check', def: true },
  ];
  function editPost(p, date, preset) {
    form({
      title: p ? 'Postu redaktə et' : 'Yeni post',
      fields: postFields.map(f => f.k === 'date' ? { ...f, def: date || state.selDay } : f),
      item: p || preset,
      onSave: d => { const it = upsert(db.posts, p, d); syncReminder(it); },
      onDelete: p ? () => { native.cancel(hashId(p.id)); remove(db.posts, p); } : null,
      extra: p && p.caption ? `<button class="btn secondary block" id="cpCap" style="margin-bottom:8px">📋 Caption-u kopyala</button>` : '',
    });
    const b = $('#cpCap'); if (b) b.onclick = () => copy(p.caption);
  }
  function postItem(p) {
    return `<div class="item" data-post="${p.id}">
      <div class="row between"><div class="item-title grow">${esc(p.title)}</div>${badge(STATUS_POST, p.status || 'ideya')}</div>
      <div class="item-sub">${p.date ? fmtDate(p.date) + (p.time ? ' · ' + esc(p.time) : '') : 'Tarixsiz'} · ${esc(p.type || '')} · ${esc(p.platform || '')}${p.date && p.remind && p.status !== 'paylasildi' ? ' · ⏰' : ''}</div>
    </div>`;
  }
  function renderPlan(v) {
    const m = state.calMonth;
    const first = new Date(m.getFullYear(), m.getMonth(), 1);
    const offset = (first.getDay() + 6) % 7;
    const start = new Date(first); start.setDate(1 - offset);
    const byDay = {};
    db.posts.forEach(p => { if (p.date) (byDay[p.date] = byDay[p.date] || []).push(p); });
    let cells = DOW.map(d => `<div class="cal-dow">${d}</div>`).join('');
    const t = todayIso();
    for (let i = 0; i < 42; i++) {
      const d = new Date(start); d.setDate(start.getDate() + i);
      const k = iso(d), n = (byDay[k] || []).length;
      cells += `<button class="cal-day ${d.getMonth() !== m.getMonth() ? 'other' : ''} ${k === t ? 'today' : ''} ${k === state.selDay ? 'sel' : ''}" data-day="${k}">
        ${d.getDate()}<span class="dots">${'<i class="dot"></i>'.repeat(Math.min(n, 3))}</span></button>`;
    }
    const dayPosts = (byDay[state.selDay] || []).sort((a, b) => (a.time || '').localeCompare(b.time || ''));
    const upcoming = db.posts.filter(p => p.date && p.date > t && p.status !== 'paylasildi').sort((a, b) => (a.date + a.time).localeCompare(b.date + b.time)).slice(0, 5);
    const ideas = db.posts.filter(p => !p.date);
    const counts = STATUS_POST.map(([k, l]) => `<span class="chip">${l}: <b>${db.posts.filter(p => (p.status || 'ideya') === k).length}</b></span>`).join('');

    v.innerHTML = `
      <div class="chips">${counts}</div>
      <div class="card">
        <div class="cal-head">
          <button class="icon-btn small" id="calPrev">‹</button>
          <strong>${MONTHS[m.getMonth()]} ${m.getFullYear()}</strong>
          <button class="icon-btn small" id="calNext">›</button>
        </div>
        <div class="cal-grid">${cells}</div>
      </div>
      <div class="row between"><div class="section-title">${state.selDay === t ? 'Bu gün' : fmtDate(state.selDay)}</div>
        <button class="btn sm secondary" id="addDay">＋ Bu günə əlavə et</button></div>
      ${dayPosts.length ? dayPosts.map(postItem).join('') : '<div class="empty small">Bu gün üçün plan yoxdur</div>'}
      ${upcoming.length ? `<div class="section-title">Yaxınlaşanlar</div>${upcoming.map(postItem).join('')}` : ''}
      ${ideas.length ? `<div class="section-title">Tarixsiz ideyalar</div>${ideas.map(postItem).join('')}` : ''}
    `;
    $('#calPrev').onclick = () => { state.calMonth = new Date(m.getFullYear(), m.getMonth() - 1, 1); render(); };
    $('#calNext').onclick = () => { state.calMonth = new Date(m.getFullYear(), m.getMonth() + 1, 1); render(); };
    $('#addDay').onclick = () => editPost(null, state.selDay);
    v.querySelectorAll('[data-day]').forEach(b => b.onclick = () => { state.selDay = b.dataset.day; render(); });
    v.querySelectorAll('[data-post]').forEach(el => el.onclick = () => editPost(db.posts.find(p => p.id === el.dataset.post)));
  }

  // =====================================================================
  // 2) CAPTION VƏ HASHTAG BANKI
  // =====================================================================
  const captionFields = [
    { k: 'title', label: 'Ad', req: true, ph: 'məs. Kurs elanı' },
    { k: 'cat', label: 'Kateqoriya', ph: 'məs. Reklam, Məlumat, Bayram' },
    { k: 'text', label: 'Mətn', type: 'textarea', req: true },
  ];
  const hashtagFields = [
    { k: 'name', label: 'Dəstin adı', req: true, ph: 'məs. Dırnaq kursu' },
    { k: 'tags', label: 'Hashtaglar', type: 'textarea', req: true, ph: '#dırnaq #manikür #bakı' },
  ];
  function normTags(s) {
    return s.split(/[\s,]+/).filter(Boolean).map(t => '#' + t.replace(/^#+/, '')).join(' ');
  }
  function renderTexts(v) {
    const isCap = state.textsTab === 'captions';
    const q = state.textQ.toLowerCase();
    let html = `<div class="chips">
      <button class="chip ${isCap ? 'active' : ''}" data-tt="captions">📝 Caption-lar (${db.captions.length})</button>
      <button class="chip ${!isCap ? 'active' : ''}" data-tt="hashtags"># Hashtag dəstləri (${db.hashtags.length})</button>
    </div>
    <input class="search" id="tq" placeholder="Axtar…" value="${esc(state.textQ)}">`;
    if (isCap) {
      const cats = ['Hamısı', ...new Set(db.captions.map(c => c.cat).filter(Boolean))];
      if (cats.length > 1) html += `<div class="chips">${cats.map(c => `<button class="chip ${c === state.textCat ? 'active' : ''}" data-cat="${esc(c)}">${esc(c)}</button>`).join('')}</div>`;
      const list = db.captions.filter(c => (state.textCat === 'Hamısı' || c.cat === state.textCat) && (!q || (c.title + ' ' + c.text).toLowerCase().includes(q)));
      html += list.length ? list.map(c => `<div class="item" data-cap="${c.id}">
          <div class="row between"><div class="item-title grow">${esc(c.title)}</div>${c.cat ? `<span class="badge">${esc(c.cat)}</span>` : ''}</div>
          <div class="item-sub clamp">${esc(c.text)}</div>
          <div class="btn-row"><button class="btn sm" data-copy="${c.id}">📋 Kopyala</button><button class="btn sm secondary" data-share="${c.id}">↗ Paylaş</button></div>
        </div>`).join('') : `<div class="empty">Hələ caption yoxdur.<br>Yuxarıdakı ＋ ilə yaxşı alınan mətnlərini saxla.</div>`;
    } else {
      const list = db.hashtags.filter(h => !q || (h.name + ' ' + h.tags).toLowerCase().includes(q));
      html += list.length ? list.map(h => `<div class="item" data-ht="${h.id}">
          <div class="row between"><div class="item-title grow">${esc(h.name)}</div><span class="badge">${h.tags.split(' ').filter(Boolean).length} teq</span></div>
          <div class="item-sub">${esc(h.tags)}</div>
          <div class="btn-row"><button class="btn sm" data-copyh="${h.id}">📋 Kopyala</button></div>
        </div>`).join('') : `<div class="empty">Hələ hashtag dəsti yoxdur.<br>Instagram indi hər posta 3-5 uyğun hashtag tövsiyə edir.</div>`;
    }
    v.innerHTML = html;
    v.querySelectorAll('[data-tt]').forEach(b => b.onclick = () => { state.textsTab = b.dataset.tt; render(); });
    v.querySelectorAll('[data-cat]').forEach(b => b.onclick = () => { state.textCat = b.dataset.cat; render(); });
    const tq = $('#tq');
    tq.oninput = () => { state.textQ = tq.value; const pos = tq.selectionStart; render(); const n = $('#tq'); n.focus(); n.setSelectionRange(pos, pos); };
    v.querySelectorAll('[data-copy]').forEach(b => b.onclick = e => { e.stopPropagation(); copy(db.captions.find(c => c.id === b.dataset.copy).text); });
    v.querySelectorAll('[data-share]').forEach(b => b.onclick = e => { e.stopPropagation(); native.share(db.captions.find(c => c.id === b.dataset.share).text); });
    v.querySelectorAll('[data-copyh]').forEach(b => b.onclick = e => { e.stopPropagation(); copy(db.hashtags.find(h => h.id === b.dataset.copyh).tags); });
    v.querySelectorAll('[data-cap]').forEach(el => el.onclick = () => editCaption(db.captions.find(c => c.id === el.dataset.cap)));
    v.querySelectorAll('[data-ht]').forEach(el => el.onclick = () => editHashtag(db.hashtags.find(h => h.id === el.dataset.ht)));
  }
  function editCaption(c) {
    form({ title: c ? 'Caption' : 'Yeni caption', fields: captionFields, item: c,
      onSave: d => upsert(db.captions, c, d), onDelete: c ? () => remove(db.captions, c) : null });
  }
  function editHashtag(h) {
    form({ title: h ? 'Hashtag dəsti' : 'Yeni hashtag dəsti', fields: hashtagFields, item: h,
      onSave: d => { d.tags = normTags(d.tags); upsert(db.hashtags, h, d); }, onDelete: h ? () => remove(db.hashtags, h) : null });
  }

  // =====================================================================
  // 3) MÜŞTƏRİ İZLƏYİCİSİ
  // =====================================================================
  const clientFields = [
    { k: 'name', label: 'Ad', req: true },
    { k: 'phone', label: 'Telefon', type: 'tel', ph: '050 123 45 67' },
    { k: 'insta', label: 'Instagram', ph: '@istifadəçi' },
    { k: 'interest', label: 'Nə ilə maraqlanır', ph: 'məs. Dırnaq kursu' },
    { k: 'status', label: 'Status', type: 'select', options: STATUS_CLIENT },
    { k: 'amount', label: 'Məbləğ (AZN)', type: 'number', half: true },
    { k: 'next', label: 'Növbəti əlaqə', type: 'date', half: true },
    { k: 'note', label: 'Qeyd', type: 'textarea' },
  ];
  function waNumber(phone) {
    let d = String(phone || '').replace(/\D/g, '');
    if (d.startsWith('00')) d = d.slice(2);
    if (d.startsWith('0')) d = '994' + d.slice(1);
    else if (d.length === 9) d = '994' + d;
    return d;
  }
  function renderClients(v) {
    const q = state.clientQ.toLowerCase();
    const f = state.clientFilter;
    const t = todayIso();
    const list = db.clients
      .filter(c => (f === 'all' || (f === 'due' ? c.next && c.next <= t && !['odedi', 'imtina'].includes(c.status) : c.status === f)))
      .filter(c => !q || [c.name, c.phone, c.insta, c.interest, c.note].join(' ').toLowerCase().includes(q))
      .sort((a, b) => (b.created || 0) - (a.created || 0));
    const due = db.clients.filter(c => c.next && c.next <= t && !['odedi', 'imtina'].includes(c.status)).length;
    const paid = db.clients.filter(c => c.status === 'odedi');
    const income = paid.reduce((s, c) => s + num(c.amount), 0);
    const conv = db.clients.length ? Math.round(paid.length / db.clients.length * 100) : 0;
    v.innerHTML = `
      <div class="kpis">
        <div class="kpi"><div class="v">${db.clients.length}</div><div class="l">Ümumi müraciət</div></div>
        <div class="kpi"><div class="v">${paid.length} <span class="small muted">(${conv}%)</span></div><div class="l">Ödəyənlər</div></div>
        <div class="kpi"><div class="v">${fmtNum(income)} ₼</div><div class="l">Gəlir</div></div>
        <div class="kpi"><div class="v ${due ? 'down' : ''}">${due}</div><div class="l">Bu gün əlaqə saxla</div></div>
      </div>
      <input class="search" id="cq" placeholder="Ad, nömrə və ya qeyd ilə axtar…" value="${esc(state.clientQ)}">
      <div class="chips">
        <button class="chip ${f === 'all' ? 'active' : ''}" data-cf="all">Hamısı</button>
        <button class="chip ${f === 'due' ? 'active' : ''}" data-cf="due">⏰ Əlaqə vaxtı (${due})</button>
        ${STATUS_CLIENT.map(([k, l]) => `<button class="chip ${f === k ? 'active' : ''}" data-cf="${k}">${l} (${db.clients.filter(c => c.status === k).length})</button>`).join('')}
      </div>
      ${list.length ? list.map(c => `<div class="item" data-cl="${c.id}">
        <div class="row between"><div class="item-title grow">${esc(c.name)}</div>${badge(STATUS_CLIENT, c.status || 'maraqlanir')}</div>
        <div class="item-sub">${[c.interest, c.phone, c.insta].filter(Boolean).map(esc).join(' · ')}</div>
        ${c.next ? `<div class="item-sub ${c.next <= t && !['odedi', 'imtina'].includes(c.status) ? 'down' : ''}">Növbəti əlaqə: ${fmtDate(c.next)}</div>` : ''}
        ${c.phone || c.insta ? `<div class="btn-row">
          ${c.phone ? `<button class="btn sm" data-call="${c.id}">📞 Zəng</button><button class="btn sm secondary" data-wa="${c.id}">💬 WhatsApp</button>` : ''}
          ${c.insta ? `<button class="btn sm secondary" data-ig="${c.id}">📷 Instagram</button>` : ''}
        </div>` : ''}
      </div>`).join('') : `<div class="empty">${db.clients.length ? 'Uyğun müştəri tapılmadı' : 'Hələ müştəri yoxdur.<br>DM-dən yazan hər kəsi ＋ ilə əlavə et.'}</div>`}
    `;
    const cq = $('#cq');
    cq.oninput = () => { state.clientQ = cq.value; const pos = cq.selectionStart; render(); const n = $('#cq'); n.focus(); n.setSelectionRange(pos, pos); };
    v.querySelectorAll('[data-cf]').forEach(b => b.onclick = () => { state.clientFilter = b.dataset.cf; render(); });
    const find = id => db.clients.find(c => c.id === id);
    v.querySelectorAll('[data-call]').forEach(b => b.onclick = e => { e.stopPropagation(); native.open('tel:' + find(b.dataset.call).phone.replace(/[^\d+]/g, '')); });
    v.querySelectorAll('[data-wa]').forEach(b => b.onclick = e => { e.stopPropagation(); native.open('https://wa.me/' + waNumber(find(b.dataset.wa).phone)); });
    v.querySelectorAll('[data-ig]').forEach(b => b.onclick = e => { e.stopPropagation(); native.open('https://instagram.com/' + find(b.dataset.ig).insta.replace(/^@/, '').trim()); });
    v.querySelectorAll('[data-cl]').forEach(el => el.onclick = () => editClient(find(el.dataset.cl)));
  }
  function editClient(c) {
    form({ title: c ? 'Müştəri' : 'Yeni müştəri', fields: clientFields, item: c,
      onSave: d => upsert(db.clients, c, d), onDelete: c ? () => remove(db.clients, c) : null });
  }

  // =====================================================================
  // 4) STATİSTİKA DƏFTƏRİ
  // =====================================================================
  const statFields = [
    { k: 'date', label: 'Tarix', type: 'date', req: true },
    { k: 'followers', label: 'İzləyici sayı', type: 'number', req: true, half: true },
    { k: 'reach', label: 'Reach (çatma)', type: 'number', half: true },
    { k: 'views', label: 'Baxış sayı', type: 'number', half: true },
    { k: 'visits', label: 'Profil ziyarəti', type: 'number', half: true },
    { k: 'interactions', label: 'Qarşılıqlı əlaqə', type: 'number', half: true },
    { k: 'posts', label: 'Paylaşılan post sayı', type: 'number', half: true },
    { k: 'note', label: 'Qeyd', type: 'textarea', ph: 'Bu həftə nə işlədi, nə işləmədi?' },
  ];
  function lineChart(points, color) {
    const W = 340, H = 160, P = 28;
    if (points.length < 2) return '<div class="empty small">Qrafik üçün ən azı 2 qeyd lazımdır</div>';
    const ys = points.map(p => p.y);
    let min = Math.min(...ys), max = Math.max(...ys);
    if (min === max) { min -= 1; max += 1; }
    const x = i => P + i * (W - P - 8) / (points.length - 1);
    const y = val => H - P + 6 - (val - min) / (max - min) * (H - P - 12);
    const path = points.map((p, i) => (i ? 'L' : 'M') + x(i).toFixed(1) + ' ' + y(p.y).toFixed(1)).join(' ');
    const area = path + ` L ${x(points.length - 1).toFixed(1)} ${H - P + 6} L ${x(0).toFixed(1)} ${H - P + 6} Z`;
    const step = Math.max(1, Math.ceil(points.length / 5));
    const labels = points.map((p, i) => (i % step === 0 || i === points.length - 1) ? `<text x="${x(i)}" y="${H - 6}" font-size="10" text-anchor="${i === points.length - 1 ? 'end' : i === 0 ? 'start' : 'middle'}" fill="currentColor" opacity=".6">${esc(p.l)}</text>` : '').join('');
    const dots = points.map((p, i) => `<circle cx="${x(i)}" cy="${y(p.y)}" r="3" fill="${color}"/>`).join('');
    return `<svg viewBox="0 0 ${W} ${H}" role="img">
      <text x="2" y="${y(max) + 4}" font-size="10" fill="currentColor" opacity=".6">${fmtNum(max)}</text>
      <text x="2" y="${y(min) + 4}" font-size="10" fill="currentColor" opacity=".6">${fmtNum(min)}</text>
      <line x1="${P}" x2="${W - 8}" y1="${H - P + 6}" y2="${H - P + 6}" stroke="currentColor" opacity=".15"/>
      <path d="${area}" fill="${color}" opacity=".12"/>
      <path d="${path}" fill="none" stroke="${color}" stroke-width="2.5" stroke-linejoin="round" stroke-linecap="round"/>
      ${dots}${labels}</svg>`;
  }
  function delta(a, b) {
    if (a == null || b == null || b === 0) return '';
    const d = a - b, pc = Math.round(d / b * 100);
    return `<span class="${d >= 0 ? 'up' : 'down'} small">${d >= 0 ? '▲' : '▼'} ${fmtNum(Math.abs(d))} (${pc >= 0 ? '+' : ''}${pc}%)</span>`;
  }
  function renderStats(v) {
    const s = [...db.stats].sort((a, b) => a.date.localeCompare(b.date));
    const last = s[s.length - 1], prev = s[s.length - 2];
    const val = (r, k) => r && r[k] !== '' && r[k] != null ? num(r[k]) : null;
    const kpi = (k, l) => `<div class="kpi"><div class="v">${val(last, k) == null ? '—' : fmtNum(val(last, k))}</div><div class="l">${l} ${delta(val(last, k), val(prev, k))}</div></div>`;
    const accent = getComputedStyle(document.documentElement).getPropertyValue('--accent').trim() || '#6d28d9';
    const accent2 = getComputedStyle(document.documentElement).getPropertyValue('--accent-2').trim() || '#db2777';
    const pts = k => s.filter(r => val(r, k) != null).map(r => ({ y: val(r, k), l: r.date.slice(8) + '.' + r.date.slice(5, 7) }));
    v.innerHTML = s.length ? `
      <div class="small muted" style="margin-bottom:8px">Son qeyd: ${fmtDate(last.date)}${prev ? ' · əvvəlki ilə müqayisə' : ''}</div>
      <div class="kpis">${kpi('followers', 'İzləyici')}${kpi('reach', 'Reach')}${kpi('views', 'Baxış')}${kpi('visits', 'Profil ziyarəti')}</div>
      <div class="card chart"><h3>İzləyici artımı</h3>${lineChart(pts('followers'), accent)}</div>
      ${pts('reach').length > 1 ? `<div class="card chart"><h3>Reach</h3>${lineChart(pts('reach'), accent2)}</div>` : ''}
      <div class="section-title">Bütün qeydlər</div>
      ${[...s].reverse().map(r => `<div class="item" data-st="${r.id}">
        <div class="row between"><div class="item-title">${fmtDate(r.date)}</div><span class="badge">${fmtNum(num(r.followers))} izləyici</span></div>
        <div class="item-sub">${[r.reach && 'Reach ' + fmtNum(num(r.reach)), r.views && 'Baxış ' + fmtNum(num(r.views)), r.visits && 'Ziyarət ' + fmtNum(num(r.visits))].filter(Boolean).join(' · ')}${r.note ? '<br>' + esc(r.note) : ''}</div>
      </div>`).join('')}
    ` : `<div class="empty">Hələ qeyd yoxdur.<br>Hər həftə Instagram Insights-dakı rəqəmləri ＋ ilə bura yaz, proqram böyüməni qrafikdə göstərəcək.</div>`;
    v.querySelectorAll('[data-st]').forEach(el => el.onclick = () => editStat(db.stats.find(r => r.id === el.dataset.st)));
  }
  function editStat(r) {
    form({ title: r ? 'Statistika qeydi' : 'Yeni qeyd', fields: statFields.map(f => f.k === 'date' ? { ...f, def: todayIso() } : f), item: r,
      onSave: d => upsert(db.stats, r, d), onDelete: r ? () => remove(db.stats, r) : null });
  }

  // =====================================================================
  // 5) REELS İDEYA KÖMƏKÇİSİ
  // =====================================================================
  const HOOKS = [
    '{mövzu} haqqında heç kimin demədiyi 3 şey',
    '{mövzu} edirsənsə, dayan! Əvvəl bunu izlə',
    'Ən çox edilən {mövzu} səhvi — sən də edirsən?',
    '{müddət} əvvəl {köhnə vəziyyət} idim, indi isə…',
    '{mövzu} üçün 30 saniyəlik bələdçi',
    'Mənə ən çox verilən sual: {sual}',
    'Bunu bilsəydim, {nəticə} çox tez olardı',
    '{A} yoxsa {B}? Hansı daha yaxşıdır?',
    '{mövzu} ilə bağlı 1 sirr, yadda saxla 📌',
    'Yeni başlayanlar üçün {mövzu}: 3 addım',
    'Bu videonu {auditoriya} üçün çəkdim',
    'Pul xərcləmədən {nəticə} əldə etməyin yolu',
    '{mövzu} haqqında doğru bildiyin 3 yanlış fikir',
    'Bir günüm: {peşə} olmaq necədir?',
    'Bunu yadda saxla, sonra lazım olacaq 👇',
  ];
  const STRUCTURE = [
    ['0–3 san', 'Hook', 'Diqqəti tut: sual, təəccüb və ya vəd'],
    ['3–8 san', 'Problem', 'İzləyicinin ağrısını və ya istəyini göstər'],
    ['8–25 san', 'Dəyər', 'Həll, məsləhət və ya göstəriş, qısa və konkret'],
    ['25–30 san', 'Sübut', 'Nəticə, rəy və ya əvvəl/sonra'],
    ['Son', 'CTA', 'Nə etsinlər: "Yadda saxla", "DM-ə yaz", "İzlə"'],
  ];
  const reelFields = [
    { k: 'title', label: 'Mövzu', req: true },
    { k: 'hook', label: 'Hook (ilk 3 saniyə)', type: 'textarea' },
    { k: 'body', label: 'Əsas hissə (problem + dəyər + sübut)', type: 'textarea' },
    { k: 'cta', label: 'CTA (son çağırış)', ph: 'məs. Qeydiyyat üçün DM-ə yaz' },
    { k: 'shots', label: 'Kadrlar / çəkiliş siyahısı', type: 'textarea' },
    { k: 'status', label: 'Status', type: 'select', options: STATUS_POST },
  ];
  function editReel(r, preset) {
    form({ title: r ? 'Reels ssenarisi' : 'Yeni Reels ssenarisi', fields: reelFields.map(f => preset && f.k === 'hook' ? { ...f, def: preset } : f), item: r,
      onSave: d => upsert(db.reels, r, d), onDelete: r ? () => remove(db.reels, r) : null,
      extra: r ? `<div class="btn-row" style="margin:-4px 0 12px"><button class="btn sm secondary" id="rCopy">📋 Ssenarini kopyala</button><button class="btn sm secondary" id="rPlan">📅 Plana əlavə et</button></div>` : '' });
    if (r) {
      $('#rCopy').onclick = () => copy(`🎬 ${r.title}\n\nHOOK: ${r.hook || ''}\n\n${r.body || ''}\n\nCTA: ${r.cta || ''}${r.shots ? '\n\nKADRLAR:\n' + r.shots : ''}`);
      $('#rPlan').onclick = () => { closeSheet(); editPost(null, todayIso(), { title: r.title, type: 'Reels', platform: 'Instagram', status: 'hazirlanir', notes: [r.hook, r.body, r.cta].filter(Boolean).join('\n\n'), remind: true }); };
    }
  }
  function renderReels(v) {
    const done = db.checklist.filter(c => c.done).length;
    v.innerHTML = `
      <div class="row between"><div class="section-title">Mənim ssenarilərim (${db.reels.length})</div><button class="btn sm" id="newReel">＋ Yeni</button></div>
      ${db.reels.length ? db.reels.slice().reverse().map(r => `<div class="item" data-rl="${r.id}">
        <div class="row between"><div class="item-title grow">${esc(r.title)}</div>${badge(STATUS_POST, r.status || 'ideya')}</div>
        ${r.hook ? `<div class="item-sub clamp">🪝 ${esc(r.hook)}</div>` : ''}
      </div>`).join('') : '<div class="empty small">Hələ ssenari yoxdur. Aşağıdakı hook-lardan birini seç və ya ＋ Yeni bas.</div>'}

      <div class="section-title">Hook şablonları</div>
      <div class="card">
        <div class="small muted" style="margin-bottom:8px">{mötərizədəki} yerləri öz mövzunla əvəz et. Toxun, kopyala və ya ssenari başlat.</div>
        ${HOOKS.map((h, i) => `<div class="row between" style="padding:8px 0;border-bottom:1px solid var(--line)">
          <div class="grow">${esc(h)}</div>
          <button class="btn sm secondary" data-hc="${i}">📋</button><button class="btn sm" data-hs="${i}">＋</button></div>`).join('')}
      </div>

      <div class="section-title">Ssenari quruluşu (30 saniyəlik Reels)</div>
      <div class="card">${STRUCTURE.map(s => `<div style="padding:6px 0;border-bottom:1px solid var(--line)"><span class="badge">${s[0]}</span> <b>${s[1]}</b><div class="item-sub">${s[2]}</div></div>`).join('')}</div>

      <div class="row between"><div class="section-title">Çəkilişdən əvvəl yoxla (${done}/${db.checklist.length})</div><button class="btn sm secondary" id="ckReset">Sıfırla</button></div>
      <div class="card check-list">${db.checklist.map(c => `<label><input type="checkbox" data-ck="${c.id}" ${c.done ? 'checked' : ''}><span class="${c.done ? 'done' : ''}">${esc(c.text)}</span></label>`).join('')}</div>
    `;
    $('#newReel').onclick = () => editReel(null);
    v.querySelectorAll('[data-rl]').forEach(el => el.onclick = () => editReel(db.reels.find(r => r.id === el.dataset.rl)));
    v.querySelectorAll('[data-hc]').forEach(b => b.onclick = () => copy(HOOKS[b.dataset.hc]));
    v.querySelectorAll('[data-hs]').forEach(b => b.onclick = () => editReel(null, HOOKS[b.dataset.hs]));
    v.querySelectorAll('[data-ck]').forEach(cb => cb.onchange = () => { db.checklist.find(c => c.id === cb.dataset.ck).done = cb.checked; save(); render(); });
    $('#ckReset').onclick = () => { db.checklist.forEach(c => { c.done = false; }); save(); render(); };
  }

  // =====================================================================
  // 6) QİYMƏT KALKULYATORU
  // =====================================================================
  function calcTotals() {
    let sum = 0;
    const lines = [];
    db.prices.forEach(p => {
      const q = num(db.calc.qty[p.id]);
      if (q > 0) { const t = q * num(p.price); sum += t; lines.push({ name: p.name, q, price: num(p.price), t }); }
    });
    const disc = Math.min(100, Math.max(0, num(db.calc.discount)));
    const total = sum * (1 - disc / 100);
    return { lines, sum, disc, total };
  }
  function offerText() {
    const { lines, sum, disc, total } = calcTotals();
    const who = db.calc.client ? `Hörmətli ${db.calc.client},\n\n` : 'Salam!\n\n';
    return who + 'Sizin üçün hazırladığım SMM xidmət təklifi:\n\n' +
      lines.map(l => `• ${l.name} — ${l.q} × ${fmtNum(l.price)} ₼ = ${fmtNum(l.t)} ₼`).join('\n') +
      (disc ? `\n\nCəmi: ${fmtNum(sum)} ₼\nEndirim: ${disc}%` : '') +
      `\n\n💰 Yekun məbləğ: ${fmtNum(total)} ₼\n\nSualınız olarsa, məmnuniyyətlə cavablandıraram.`;
  }
  function renderCalc(v) {
    const { lines, total } = calcTotals();
    v.innerHTML = `
      <div class="card">
        <div class="field"><label>Müştərinin adı (təklif üçün)</label><input id="cClient" value="${esc(db.calc.client)}" placeholder="istəyə görə"></div>
        <div class="calc-line small muted"><div>Xidmət</div><div style="text-align:center">Say</div><div style="text-align:center">Qiymət ₼</div></div>
        ${db.prices.map(p => `<div class="calc-line"><div>${esc(p.name)}</div>
          <input type="number" inputmode="numeric" min="0" data-q="${p.id}" value="${esc(db.calc.qty[p.id] || '')}" placeholder="0">
          <input type="number" inputmode="decimal" min="0" data-p="${p.id}" value="${esc(p.price)}"></div>`).join('')}
        <div class="field" style="margin-top:12px"><label>Endirim (%)</label><input id="cDisc" type="number" inputmode="decimal" min="0" max="100" value="${esc(db.calc.discount || '')}" placeholder="0"></div>
        <div class="row between"><span class="muted">Yekun:</span><span class="total" id="cTotal">${fmtNum(total)} ₼</span></div>
      </div>
      <div class="card" id="offerCard" ${lines.length ? '' : 'hidden'}>
        <h3>Müştəriyə təklif mətni</h3>
        <pre class="offer" id="offer">${esc(offerText())}</pre>
        <div class="btn-row"><button class="btn" id="oCopy">📋 Kopyala</button><button class="btn secondary" id="oShare">↗ Göndər</button><button class="btn secondary" id="cReset">Sıfırla</button></div>
      </div>
      <button class="btn secondary block" id="editServices">✏️ Xidmət siyahısını dəyiş</button>
    `;
    const refresh = () => {
      save();
      const t = calcTotals();
      $('#cTotal').textContent = fmtNum(t.total) + ' ₼';
      $('#offerCard').hidden = !t.lines.length;
      $('#offer').textContent = offerText();
    };
    v.querySelectorAll('[data-q]').forEach(i => i.oninput = () => { db.calc.qty[i.dataset.q] = i.value; refresh(); });
    v.querySelectorAll('[data-p]').forEach(i => i.oninput = () => { db.prices.find(p => p.id === i.dataset.p).price = num(i.value); refresh(); });
    $('#cDisc').oninput = e => { db.calc.discount = e.target.value; refresh(); };
    $('#cClient').oninput = e => { db.calc.client = e.target.value; refresh(); };
    $('#oCopy').onclick = () => copy(offerText());
    $('#oShare').onclick = () => native.share(offerText(), 'SMM təklifi');
    $('#cReset').onclick = () => { db.calc = { qty: {}, discount: 0, client: '' }; save(); render(); };
    $('#editServices').onclick = editServices;
  }
  function editServices() {
    const html = `<div class="small muted" style="margin-bottom:10px">Hər sətirdə bir xidmət: <b>Ad = qiymət</b></div>
      <div class="field"><textarea id="svc" style="min-height:220px">${esc(db.prices.map(p => p.name + ' = ' + p.price).join('\n'))}</textarea></div>
      <button class="btn block" id="svcSave">Yadda saxla</button>
      <button class="btn secondary block" id="svcDef" style="margin-top:8px">Standart siyahını qaytar</button>`;
    openSheet('Xidmətlər', html, () => {
      $('#svcSave').onclick = () => {
        const old = db.prices;
        db.prices = $('#svc').value.split('\n').map(l => l.trim()).filter(Boolean).map((l, i) => {
          const m = l.match(/^(.*?)\s*[=:–-]\s*([\d.,]+)\s*₼?$/);
          const name = (m ? m[1] : l).trim();
          const prevItem = old.find(p => p.name === name);
          return { id: prevItem ? prevItem.id : 's' + uid() + i, name, price: m ? num(m[2]) : 0 };
        });
        save(); closeSheet(); render(); toast('Yadda saxlandı');
      };
      $('#svcDef').onclick = () => { db.prices = DEFAULT_PRICES.map(p => ({ ...p })); save(); closeSheet(); render(); };
    });
  }

  // =====================================================================
  // YEDƏK (ehtiyat nüsxə)
  // =====================================================================
  function renderBackup(v) {
    const n = db.posts.length + db.captions.length + db.hashtags.length + db.clients.length + db.stats.length + db.reels.length;
    v.innerHTML = `
      <div class="card">
        <h3>💾 Ehtiyat nüsxə</h3>
        <p class="small muted">Bütün məlumatlar yalnız bu telefonda saxlanır (${n} qeyd). Proqramı silsən və ya telefonu dəyişsən, itməsin deyə vaxtaşırı ehtiyat nüsxə götür və onu özünə (Telegram, WhatsApp, email) göndər.</p>
        <div class="btn-row"><button class="btn" id="bExport">↗ Ehtiyat nüsxəni göndər</button><button class="btn secondary" id="bCopy">📋 Kopyala</button></div>
      </div>
      <div class="card">
        <h3>📥 Bərpa et</h3>
        <p class="small muted">Əvvəl saxladığın ehtiyat nüsxə mətnini bura yapışdır. Diqqət: indiki məlumatlar onunla əvəz olunacaq.</p>
        <div class="field"><textarea id="bText" placeholder='{"posts":[...]}'></textarea></div>
        <button class="btn secondary block" id="bImport">Bərpa et</button>
      </div>
      <p class="small muted" style="text-align:center">SMM Köməkçisi · v1.0</p>
    `;
    const dump = () => JSON.stringify({ app: 'smm-komekcisi', v: 1, at: new Date().toISOString(), data: db });
    $('#bExport').onclick = () => native.share(dump(), 'SMM Köməkçisi ehtiyat nüsxə ' + todayIso());
    $('#bCopy').onclick = () => copy(dump());
    $('#bImport').onclick = () => {
      try {
        const obj = JSON.parse($('#bText').value);
        const data = obj.data || obj;
        if (!data || !Array.isArray(data.posts)) throw new Error('format');
        if (!confirm('İndiki məlumatlar əvəz olunsun?')) return;
        db = Object.assign(blank(), data); save();
        db.posts.forEach(syncReminder);
        toast('Bərpa olundu ✓'); render();
      } catch (e) { toast('Mətn düzgün deyil'); }
    };
  }

  // =====================================================================
  // DAHA ÇOX menyusu
  // =====================================================================
  const SUBS = {
    reels: { title: 'Reels ideyaları', icon: '🎬', desc: 'Hook şablonları, ssenari, yoxlama siyahısı', render: renderReels, add: () => editReel(null) },
    calc: { title: 'Qiymət kalkulyatoru', icon: '💰', desc: 'Paket qiyməti və hazır təklif mətni', render: renderCalc },
    backup: { title: 'Ehtiyat nüsxə', icon: '💾', desc: 'Məlumatları saxla və bərpa et', render: renderBackup },
  };
  function renderMore(v) {
    v.innerHTML = `<div class="menu-list">${Object.entries(SUBS).map(([k, s]) => `<div class="item" data-sub="${k}">
      <span class="ico">${s.icon}</span><div class="grow"><div class="item-title">${s.title}</div><div class="item-sub">${s.desc}</div></div><span class="muted">›</span></div>`).join('')}</div>`;
    v.querySelectorAll('[data-sub]').forEach(el => el.onclick = () => { state.sub = el.dataset.sub; render(); window.scrollTo(0, 0); });
  }

  // ---------- Əsas render ----------
  const TABS = {
    plan: { title: 'Kontent plan', render: renderPlan, add: () => editPost(null) },
    texts: { title: 'Mətn bankı', render: renderTexts, add: () => (state.textsTab === 'captions' ? editCaption(null) : editHashtag(null)) },
    clients: { title: 'Müştərilər', render: renderClients, add: () => editClient(null) },
    stats: { title: 'Statistika', render: renderStats, add: () => editStat(null) },
    more: { title: 'Daha çox', render: renderMore },
  };
  function current() {
    if (state.tab === 'more' && state.sub) return SUBS[state.sub];
    return TABS[state.tab];
  }
  function render() {
    const c = current();
    $('#pageTitle').textContent = c.title;
    $('#backBtn').hidden = !(state.tab === 'more' && state.sub);
    $('#addBtn').style.visibility = c.add ? 'visible' : 'hidden';
    c.render($('#view'));
  }
  $('#addBtn').onclick = () => { const c = current(); if (c.add) c.add(); };
  $('#backBtn').onclick = () => { state.sub = null; render(); };
  document.querySelectorAll('.tabbar button').forEach(b => b.onclick = () => {
    state.tab = b.dataset.tab; state.sub = null;
    document.querySelectorAll('.tabbar button').forEach(x => x.classList.toggle('active', x === b));
    render(); window.scrollTo(0, 0);
  });

  // Android "geri" düyməsi üçün: true qaytarsa, proqram bağlanmır
  window.smmBack = function () {
    if (!$('#sheetBackdrop').hidden) { closeSheet(); return true; }
    if (state.tab === 'more' && state.sub) { state.sub = null; render(); return true; }
    if (state.tab !== 'plan') { document.querySelector('.tabbar button[data-tab="plan"]').click(); return true; }
    return false;
  };

  // Bildirişlər telefon yenidən açılanda itə bilər — hər açılışda yenidən qur
  db.posts.forEach(syncReminder);
  render();
})();
