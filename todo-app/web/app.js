'use strict';
(() => {
  // In der Android-App stellt der native Teil diese Schnittstelle bereit (Erinnerungen, Dateien, Systemleisten).
  const native = window.AndroidBridge || null;
  const STORE_KEY = 'aufgaben.v1';

  const AREAS = {
    privat: { name: 'Privat', color: '#0f9d7a', icon: 'home' },
    arbeit: { name: 'Arbeit', color: '#3b5bdb', icon: 'work' },
  };
  const PRIOS = [
    { v: 4, name: 'Dringend', color: '#e03131' },
    { v: 3, name: 'Hoch', color: '#f76707' },
    { v: 2, name: 'Mittel', color: '#f2b000' },
    { v: 1, name: 'Niedrig', color: '#94a3b8' },
  ];
  const PALETTE = ['#e03131', '#f76707', '#f2b000', '#2f9e44', '#0ca678', '#1098ad', '#1c7ed6', '#4263eb', '#7048e8', '#ae3ec9', '#d6336c', '#868e96'];
  const EFFORTS = [5, 15, 30, 60, 120, 240, 480];
  const REPEATS = { none: 'Nie', daily: 'Täglich', weekdays: 'Werktags (Mo–Fr)', weekly: 'Wöchentlich', biweekly: 'Alle 2 Wochen', monthly: 'Monatlich', yearly: 'Jährlich' };
  const REMINDERS = [['none', 'Keine Erinnerung'], ['0', 'Zur Deadline'], ['15', '15 Min vorher'], ['60', '1 Std vorher'], ['180', '3 Std vorher'], ['1440', '1 Tag vorher'], ['custom', 'Eigener Zeitpunkt …']];
  const WD = ['So', 'Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa'];
  const MON = ['Jan.', 'Feb.', 'März', 'Apr.', 'Mai', 'Juni', 'Juli', 'Aug.', 'Sep.', 'Okt.', 'Nov.', 'Dez.'];

  // ---------- Hilfsfunktionen ----------
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const pad = n => String(n).padStart(2, '0');
  const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
  const icon = (name, cls = '') => `<svg class="ic ${cls}" aria-hidden="true"><use href="#i-${name}"/></svg>`;
  const clone = o => JSON.parse(JSON.stringify(o));

  const ymd = d => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  const parseYmd = s => { const [y, m, d] = s.split('-').map(Number); return new Date(y, m - 1, d); };
  const today = () => ymd(new Date());
  const addDays = (s, n) => { const d = parseYmd(s); d.setDate(d.getDate() + n); return ymd(d); };
  const dayDiff = (a, b) => Math.round((parseYmd(b) - parseYmd(a)) / 864e5);
  const atTime = (dateStr, timeStr) => { const d = parseYmd(dateStr); const [h, m] = timeStr.split(':').map(Number); d.setHours(h, m, 0, 0); return d.getTime(); };
  const parseLocalDT = s => { const [d, t] = s.split('T'); return atTime(d, (t || '00:00').slice(0, 5)); };
  const toLocalDT = ms => { const d = new Date(ms); return `${ymd(d)}T${pad(d.getHours())}:${pad(d.getMinutes())}`; };
  const fmtTime = t => t.replace(/^0(\d)/, '$1');

  function fmtDate(s) {
    const d = parseYmd(s);
    return `${d.getDate()}. ${MON[d.getMonth()]}` + (d.getFullYear() !== new Date().getFullYear() ? ` ${d.getFullYear()}` : '');
  }
  function fmtWhen(ms) {
    const d = new Date(ms); const s = ymd(d); const diff = dayDiff(today(), s);
    const time = `${d.getHours()}:${pad(d.getMinutes())}`;
    if (diff === 0) return `heute ${time}`;
    if (diff === 1) return `morgen ${time}`;
    if (diff === -1) return `gestern ${time}`;
    return `${WD[d.getDay()]}, ${fmtDate(s)} ${time}`;
  }
  function fmtEffort(min) {
    if (!min) return '';
    if (min < 60) return `${min} Min`;
    if (min % 480 === 0) return min === 480 ? '1 Tag' : `${min / 480} Tage`;
    const h = Math.floor(min / 60), m = min % 60;
    return m ? `${h} Std ${m} Min` : `${h} Std`;
  }
  function fmtHours(min, short) {
    if (min < 60) return short ? `${min} m` : `${min} Min`;
    return String(Math.round(min / 6) / 10).replace('.', ',') + (short ? ' h' : ' Std');
  }

  // ---------- Daten ----------
  function defaultCategories() {
    const mk = (area, name, color) => ({ id: uid(), area, name, color });
    return [
      mk('privat', 'Haushalt', '#0ca678'), mk('privat', 'Einkaufen', '#f76707'), mk('privat', 'Gesundheit', '#d6336c'),
      mk('privat', 'Finanzen', '#7048e8'), mk('privat', 'Freizeit', '#1c7ed6'),
      mk('arbeit', 'Projekte', '#4263eb'), mk('arbeit', 'Meetings', '#1098ad'), mk('arbeit', 'Kommunikation', '#f2b000'),
      mk('arbeit', 'Verwaltung', '#868e96'), mk('arbeit', 'Weiterbildung', '#ae3ec9'),
    ];
  }
  function normTask(t) {
    const n = Object.assign({
      area: 'privat', title: '', notes: '', categoryId: null, priority: 2, due: null, dueTime: null, effort: null,
      reminder: { mode: 'none', before: 0, at: null }, repeat: 'none', subtasks: [], done: false, doneAt: null,
      createdAt: Date.now(), snoozedUntil: null,
    }, t);
    if (!AREAS[n.area]) n.area = 'privat';
    if (!n.reminder || typeof n.reminder !== 'object') n.reminder = { mode: 'none', before: 0, at: null };
    if (!Array.isArray(n.subtasks)) n.subtasks = [];
    if (!REPEATS[n.repeat]) n.repeat = 'none';
    n.priority = Math.min(4, Math.max(1, Number(n.priority) || 2));
    return n;
  }
  function normalize(s) {
    s = Object.assign({ v: 1, area: 'privat', tasks: [], categories: null, settings: {}, filter: {} }, s || {});
    if (!Array.isArray(s.categories)) s.categories = defaultCategories();
    s.categories = s.categories.filter(c => c && c.id && AREAS[c.area]);
    s.settings = Object.assign({ sort: 'due', theme: 'auto', reminderTime: '09:00', doneOpen: false }, s.settings);
    s.filter = Object.assign({ privat: 'all', arbeit: 'all' }, s.filter);
    if (!AREAS[s.area]) s.area = 'privat';
    s.tasks = (Array.isArray(s.tasks) ? s.tasks : []).filter(t => t && t.id && t.title).map(normTask);
    return s;
  }
  function load() {
    try { const raw = localStorage.getItem(STORE_KEY); if (raw) return normalize(JSON.parse(raw)); } catch (e) { /* defekt: neu anfangen */ }
    return normalize(null);
  }
  function persist() {
    try { localStorage.setItem(STORE_KEY, JSON.stringify(state)); } catch (e) { snack('Speichern fehlgeschlagen'); }
  }
  function save() { persist(); syncReminders(); }

  let state = load();
  let searchQuery = '';

  const find = id => state.tasks.find(t => t.id === id);
  const prio = v => PRIOS.find(p => p.v === v) || PRIOS[2];
  const catById = id => state.categories.find(c => c.id === id) || null;
  const areaCats = (area = state.area) => state.categories.filter(c => c.area === area);
  const areaTasks = (area = state.area) => state.tasks.filter(t => t.area === area);

  // ---------- Fälligkeit & Erinnerung ----------
  function isOverdue(t) {
    if (t.done || !t.due) return false;
    if (t.dueTime) return Date.now() > atTime(t.due, t.dueTime);
    return t.due < today();
  }
  function dueInfo(t) {
    if (!t.due) return null;
    const diff = dayDiff(today(), t.due);
    const time = t.dueTime ? ' ' + fmtTime(t.dueTime) : '';
    const overdue = isOverdue(t);
    let text, cls = '';
    if (diff === 0) { text = 'Heute' + time; cls = overdue ? 'overdue' : 'today'; }
    else if (diff === 1) { text = 'Morgen' + time; cls = 'soon'; }
    else if (diff === -1) { text = 'Gestern' + time; cls = 'overdue'; }
    else if (diff < 0) { text = `${fmtDate(t.due)} · seit ${-diff} Tagen`; cls = 'overdue'; }
    else if (diff < 7) { text = WD[parseYmd(t.due).getDay()] + ', ' + fmtDate(t.due) + time; }
    else { text = fmtDate(t.due) + time; }
    if (t.done) cls = '';
    return { text, cls, diff, overdue };
  }
  // Zeitpunkt der Benachrichtigung (ms) oder null
  function reminderMs(t) {
    if (t.done) return null;
    if (t.snoozedUntil) return t.snoozedUntil;
    const r = t.reminder;
    if (!r || r.mode === 'none') return null;
    if (r.mode === 'custom') return r.at ? parseLocalDT(r.at) : null;
    if (r.mode === 'before') {
      if (!t.due) return null;
      return atTime(t.due, t.dueTime || state.settings.reminderTime) - (Number(r.before) || 0) * 60000;
    }
    return null;
  }
  // Text der Benachrichtigung: „heute/morgen“ bezogen auf den Tag, an dem sie erscheint
  function notifText(t, atMs) {
    const parts = [];
    if (t.due) {
      const diff = dayDiff(ymd(new Date(atMs)), t.due);
      const time = t.dueTime ? ' ' + fmtTime(t.dueTime) + ' Uhr' : '';
      const day = diff === 0 ? 'heute' : diff === 1 ? 'morgen' : diff < 0 ? 'seit ' + fmtDate(t.due) : WD[parseYmd(t.due).getDay()] + ', ' + fmtDate(t.due);
      parts.push('Fällig ' + day + time);
    }
    parts.push(prio(t.priority).name);
    const c = catById(t.categoryId);
    parts.push(AREAS[t.area].name + (c ? ' › ' + c.name : ''));
    if (t.effort) parts.push('Aufwand ' + fmtEffort(t.effort));
    return parts.join(' · ');
  }

  let webTimers = [];
  function syncReminders() {
    const now = Date.now();
    const list = [];
    for (const t of state.tasks) {
      const at = reminderMs(t);
      if (at && at > now) {
        list.push({ id: t.id, at, title: t.title, text: notifText(t, at), color: prio(t.priority).v >= 3 ? prio(t.priority).color : AREAS[t.area].color, recurring: t.repeat !== 'none' });
      }
    }
    if (native) {
      try { native.syncReminders(JSON.stringify(list)); } catch (e) { console.error(e); }
      return;
    }
    // Browser-Vorschau: Erinnerung nur, solange die Seite offen ist
    webTimers.forEach(clearTimeout); webTimers = [];
    for (const r of list) {
      const delay = r.at - now;
      if (delay > 2147483000) continue;
      webTimers.push(setTimeout(() => {
        if ('Notification' in window && Notification.permission === 'granted') {
          try { new Notification(r.title, { body: r.text, tag: r.id }); } catch (e) { /* mobil nur über Service Worker */ }
        }
        snack('🔔 ' + r.title);
      }, delay));
    }
  }
  function nativeInfo() {
    if (!native) return { notif: 'Notification' in window ? Notification.permission : 'unsupported', exact: true };
    try { return JSON.parse(native.getInfo()); } catch (e) { return {}; }
  }
  function ensurePermission() {
    if (native) {
      const info = nativeInfo();
      if (info.notif !== 'granted') native.requestNotificationPermission();
      else if (info.exact === false) snack('Für pünktliche Erinnerungen bitte „Wecker & Erinnerungen“ erlauben', () => native.openExactAlarmSettings(), 'Öffnen');
    } else if ('Notification' in window && Notification.permission === 'default') {
      Notification.requestPermission().then(() => refreshSettings());
    }
  }

  // ---------- Erledigen & Wiederholen ----------
  function nextDate(s, rep) {
    const d = parseYmd(s);
    switch (rep) {
      case 'daily': d.setDate(d.getDate() + 1); break;
      case 'weekdays': do { d.setDate(d.getDate() + 1); } while (d.getDay() === 0 || d.getDay() === 6); break;
      case 'weekly': d.setDate(d.getDate() + 7); break;
      case 'biweekly': d.setDate(d.getDate() + 14); break;
      case 'monthly': case 'yearly': {
        const day = d.getDate();
        d.setDate(1);
        if (rep === 'monthly') d.setMonth(d.getMonth() + 1); else d.setFullYear(d.getFullYear() + 1);
        const last = new Date(d.getFullYear(), d.getMonth() + 1, 0).getDate();
        d.setDate(Math.min(day, last));
        break;
      }
      default: d.setDate(d.getDate() + 1);
    }
    return ymd(d);
  }
  function makeNext(t) {
    const base = t.due || today();
    let nd = nextDate(base, t.repeat);
    const td = today();
    while (nd < td) nd = nextDate(nd, t.repeat);
    const shift = dayDiff(base, nd);
    const n = clone(t);
    Object.assign(n, { id: uid(), done: false, doneAt: null, createdAt: Date.now(), snoozedUntil: null, due: nd });
    n.subtasks = n.subtasks.map(s => ({ id: uid(), title: s.title, done: false }));
    if (n.reminder.mode === 'custom' && n.reminder.at) n.reminder.at = toLocalDT(parseLocalDT(n.reminder.at) + shift * 864e5);
    return n;
  }
  // Erledigt markieren; liefert Funktion zum Rückgängigmachen
  function complete(t) {
    const prev = { repeat: t.repeat, snoozedUntil: t.snoozedUntil };
    t.done = true; t.doneAt = Date.now(); t.snoozedUntil = null;
    let next = null;
    if (t.repeat !== 'none') {
      next = makeNext(t);
      state.tasks.push(next);
      t.repeat = 'none';
    }
    return {
      next,
      undo() {
        t.done = false; t.doneAt = null; t.repeat = prev.repeat; t.snoozedUntil = prev.snoozedUntil;
        if (next) state.tasks = state.tasks.filter(x => x !== next);
      },
    };
  }
  function toggleDone(id, el) {
    const t = find(id); if (!t) return;
    if (t.done) { t.done = false; t.doneAt = null; save(); render(); return; }
    const finish = () => {
      const res = complete(t);
      save(); render();
      snack(res.next ? `Erledigt · nächste Fälligkeit ${dueInfo(res.next).text}` : 'Erledigt ✓', () => { res.undo(); save(); render(); });
    };
    if (el) { el.classList.add('leaving'); setTimeout(finish, 260); } else finish();
  }

  // Aktionen aus Benachrichtigungen (Erledigt / Später / Öffnen)
  function applyNativeActions() {
    if (!native) return;
    let arr = [];
    try { arr = JSON.parse(native.consumeActions() || '[]'); } catch (e) { arr = []; }
    if (!arr.length) return;
    let openId = null, changed = false;
    for (const a of arr) {
      const t = find(a.id); if (!t) continue;
      if (a.type === 'done' && !t.done) { complete(t); changed = true; }
      else if (a.type === 'snooze' && !t.done) { t.snoozedUntil = a.until; changed = true; }
      else if (a.type === 'open') openId = a.id;
    }
    if (changed) save();
    render();
    if (openId) {
      const t = find(openId);
      if (t) { closeAll(); if (t.area !== state.area) setArea(t.area); openEditor(t.id); }
    }
  }

  // ---------- Darstellung ----------
  let nativeDark = null;
  let lastBars = '';
  function isDark() {
    const t = state.settings.theme;
    if (t === 'dark') return true;
    if (t === 'light') return false;
    if (native) { if (nativeDark === null) nativeDark = !!nativeInfo().dark; return nativeDark; }
    return window.matchMedia && matchMedia('(prefers-color-scheme: dark)').matches;
  }
  function applyTheme() {
    const dark = isDark();
    document.documentElement.classList.toggle('dark', dark);
    const accent = AREAS[state.area].color;
    const meta = $('meta[name="theme-color"]'); if (meta) meta.content = accent;
    const bars = accent + (dark ? '#0f1318' : '#f3f5f8') + dark;
    if (native && bars !== lastBars) {
      lastBars = bars;
      try { native.setBars(accent, dark ? '#0f1318' : '#f3f5f8', !dark); } catch (e) { /* ältere Version */ }
    }
  }

  function setArea(area) {
    if (!AREAS[area] || area === state.area) return;
    state.area = area; persist(); render();
    window.scrollTo(0, 0);
  }

  function render() {
    document.body.dataset.area = state.area;
    applyTheme();
    for (const b of $$('.switch button')) {
      const a = b.dataset.area;
      const open = state.tasks.filter(t => t.area === a && !t.done);
      const over = open.filter(isOverdue).length;
      const active = a === state.area;
      b.classList.toggle('active', active);
      b.setAttribute('aria-selected', String(active));
      const badge = $('.badge', b);
      badge.textContent = open.length ? String(open.length) : '';
      badge.classList.toggle('alert', over > 0);
      badge.title = over ? `${over} überfällig` : '';
    }
    $('#sort').value = state.settings.sort;
    renderStats();
    renderFilters();
    renderList();
  }

  function currentFilter() {
    const f = state.filter[state.area] || 'all';
    if (['all', 'today', 'overdue', 'quick', 'nodate'].includes(f) || catById(f)) return f;
    return 'all';
  }
  function matchesFilter(t, f) {
    switch (f) {
      case 'all': return true;
      case 'today': return !!t.due && (t.due <= today());
      case 'overdue': return isOverdue(t);
      case 'quick': return !!t.effort && t.effort <= 15;
      case 'nodate': return !t.due;
      default: return t.categoryId === f;
    }
  }
  function matchesSearch(t, q) {
    if (!q) return true;
    const c = catById(t.categoryId);
    const hay = [t.title, t.notes, c ? c.name : '', ...t.subtasks.map(s => s.title)].join(' ').toLowerCase();
    return q.split(/\s+/).every(w => hay.includes(w));
  }

  function renderStats() {
    const open = areaTasks().filter(t => !t.done);
    const td = today();
    const overdue = open.filter(isOverdue).length;
    const dueToday = open.filter(t => t.due === td && !isOverdue(t)).length;
    const effort = open.reduce((s, t) => s + (t.effort || 0), 0);
    const effortToday = open.filter(t => t.due && t.due <= td).reduce((s, t) => s + (t.effort || 0), 0);
    const f = currentFilter();
    const tile = (key, label, value, cls) =>
      `<button class="stat ${cls || ''} ${f === key ? 'sel' : ''}" data-filter="${key}"><b>${value}</b><span>${label}</span></button>`;
    $('#stats').innerHTML =
      tile('all', 'offen', open.length) +
      tile('today', 'heute fällig', dueToday, dueToday ? 'warn' : '') +
      tile('overdue', 'überfällig', overdue, overdue ? 'alert' : '') +
      `<div class="stat" title="Geschätzter Aufwand aller offenen Aufgaben"><b>${effort ? fmtHours(effort, true) : '–'}</b><span>${effortToday ? 'heute ' + fmtHours(effortToday, true) : 'Aufwand'}</span></div>`;
  }

  function renderFilters() {
    const f = currentFilter();
    const open = areaTasks().filter(t => !t.done);
    const chip = (key, label, count, extra = '') =>
      `<button class="fchip ${f === key ? 'sel' : ''}" data-filter="${key}">${extra}${label}${count != null ? ` <small>${count}</small>` : ''}</button>`;
    let html = chip('all', 'Alle', null);
    html += chip('today', 'Heute', open.filter(t => matchesFilter(t, 'today')).length, icon('cal'));
    if (f === 'overdue') html += chip('overdue', 'Überfällig', open.filter(isOverdue).length, icon('alert'));
    html += chip('quick', '≤ 15 Min', open.filter(t => matchesFilter(t, 'quick')).length, icon('bolt'));
    for (const c of areaCats()) html += chip(c.id, esc(c.name), open.filter(t => t.categoryId === c.id).length, `<i class="dot" style="--c:${c.color}"></i>`);
    if (f === 'nodate') html += chip('nodate', 'Ohne Deadline', open.filter(t => !t.due).length);
    $('#filters').innerHTML = html;
    const sel = $('.fchip.sel', $('#filters'));
    if (sel && sel.scrollIntoView && f !== 'all') sel.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }

  const cmpDue = (a, b) => (dueKey(a) - dueKey(b)) || (b.priority - a.priority) || (a.createdAt - b.createdAt);
  const cmpPrio = (a, b) => (b.priority - a.priority) || (dueKey(a) - dueKey(b)) || (a.createdAt - b.createdAt);
  function dueKey(t) { return t.due ? atTime(t.due, t.dueTime || '23:59') : 8.64e15; }

  function groupTasks(list, mode) {
    const groups = [];
    const push = (title, cls, items, cmp) => {
      if (items.length) groups.push({ title, cls, items: items.sort(cmp), effort: items.reduce((s, t) => s + (t.effort || 0), 0) });
    };
    if (mode === 'prio') {
      for (const p of PRIOS) push(`<i class="dot" style="--c:${p.color}"></i>${p.name}`, '', list.filter(t => t.priority === p.v), cmpDue);
    } else if (mode === 'effort') {
      const cmpEff = (a, b) => ((a.effort || 0) - (b.effort || 0)) || cmpPrio(a, b);
      push('Schnell erledigt · bis 15 Min', '', list.filter(t => t.effort && t.effort <= 15), cmpEff);
      push('Bis 1 Std', '', list.filter(t => t.effort > 15 && t.effort <= 60), cmpEff);
      push('Bis 4 Std', '', list.filter(t => t.effort > 60 && t.effort <= 240), cmpEff);
      push('Mehr als 4 Std', '', list.filter(t => t.effort > 240), cmpEff);
      push('Ohne Schätzung', '', list.filter(t => !t.effort), cmpPrio);
    } else if (mode === 'cat') {
      for (const c of areaCats()) push(`<i class="dot" style="--c:${c.color}"></i>${esc(c.name)}`, '', list.filter(t => t.categoryId === c.id), cmpDue);
      push('Ohne Kategorie', '', list.filter(t => !catById(t.categoryId)), cmpDue);
    } else {
      const td = today();
      const by = { overdue: [], today: [], tomorrow: [], week: [], later: [], nodate: [] };
      for (const t of list) {
        let k;
        if (!t.due) k = 'nodate';
        else if (isOverdue(t)) k = 'overdue';
        else {
          const d = dayDiff(td, t.due);
          k = d <= 0 ? 'today' : d === 1 ? 'tomorrow' : d < 7 ? 'week' : 'later';
        }
        by[k].push(t);
      }
      push('Überfällig', 'g-overdue', by.overdue, cmpPrio);
      push('Heute', 'g-today', by.today, cmpPrio);
      push('Morgen', '', by.tomorrow, cmpPrio);
      push('Nächste 7 Tage', '', by.week, cmpDue);
      push('Später', '', by.later, cmpDue);
      push('Ohne Deadline', '', by.nodate, cmpPrio);
    }
    return groups;
  }

  function card(t) {
    const p = prio(t.priority);
    const c = catById(t.categoryId);
    const di = dueInfo(t);
    const rem = reminderMs(t);
    const overdue = isOverdue(t);
    const meta = [];
    if (di) meta.push(`<span class="chip due ${di.cls}">${icon('cal')}${esc(di.text)}</span>`);
    if (c) meta.push(`<span class="chip cat" style="--c:${c.color}"><i class="dot"></i>${esc(c.name)}</span>`);
    if (t.effort) meta.push(`<span class="chip">${icon('clock')}${fmtEffort(t.effort)}</span>`);
    if (t.subtasks.length) meta.push(`<span class="chip">${icon('list')}${t.subtasks.filter(s => s.done).length}/${t.subtasks.length}</span>`);
    if (rem) meta.push(`<span class="chip ${rem < Date.now() ? 'muted' : 'rem'}">${icon('bell')}${fmtWhen(rem)}</span>`);
    if (t.repeat !== 'none') meta.push(`<span class="chip">${icon('repeat')}${REPEATS[t.repeat].replace(/ \(.*\)/, '')}</span>`);
    if (t.notes) meta.push(`<span class="chip icon-only" title="Notiz">${icon('note')}</span>`);
    return `<article class="card prio-${t.priority}${t.done ? ' is-done' : ''}${overdue ? ' is-overdue' : ''}" data-id="${t.id}" style="--p:${p.color}">
      <button class="check" data-act="toggle" aria-label="${t.done ? 'Wieder öffnen' : 'Erledigt'}">${icon('check')}</button>
      <div class="body" data-act="edit">
        <div class="title">${t.priority >= 3 ? `<span class="pflag" title="${p.name}">${icon('flag')}</span>` : ''}${esc(t.title)}</div>
        ${meta.length ? `<div class="meta">${meta.join('')}</div>` : ''}
      </div>
    </article>`;
  }

  function renderList() {
    const f = currentFilter();
    const q = searchQuery.trim().toLowerCase();
    const tasks = areaTasks().filter(t => matchesFilter(t, f) && matchesSearch(t, q));
    const open = tasks.filter(t => !t.done);
    const done = tasks.filter(t => t.done).sort((a, b) => (b.doneAt || 0) - (a.doneAt || 0));
    const fLabel = { all: 'Alle Aufgaben', today: 'Heute fällig', overdue: 'Überfällig', quick: 'Schnell erledigt', nodate: 'Ohne Deadline' }[f] || (catById(f) ? catById(f).name : '');
    $('#list-title').textContent = q ? `Suche: „${searchQuery.trim()}“` : fLabel;
    let html = '';
    if (!open.length) {
      const anyOpen = areaTasks().some(t => !t.done);
      html += q || f !== 'all'
        ? `<div class="empty"><div class="big">🔍</div><b>Nichts gefunden</b>Keine offenen Aufgaben für diese Auswahl.</div>`
        : anyOpen ? '' : `<div class="empty"><div class="big">${state.area === 'arbeit' ? '💼' : '🌿'}</div><b>Alles erledigt!</b>Tippe auf <b style="display:inline">+</b>, um eine neue Aufgabe für ${AREAS[state.area].name} anzulegen.</div>`;
    }
    for (const g of groupTasks(open, state.settings.sort)) {
      html += `<section class="group ${g.cls}"><h2>${g.title}<span class="count">${g.items.length}</span>${g.effort ? `<span class="geffort">${icon('clock')}${fmtHours(g.effort)}</span>` : ''}</h2>${g.items.map(card).join('')}</section>`;
    }
    if (done.length) {
      const openDone = state.settings.doneOpen || !!q;
      html += `<section class="group done-group${openDone ? ' open' : ''}"><button class="done-toggle" data-act="done-toggle">${icon('chev')}Erledigt <span class="count">${done.length}</span></button>`;
      if (openDone) html += done.slice(0, 100).map(card).join('') + `<button class="link-btn danger" data-act="clear-done">Erledigte in ${AREAS[state.area].name} löschen</button>`;
      html += '</section>';
    }
    $('#list').innerHTML = html;
  }

  // ---------- Snackbar ----------
  let snackTimer = null;
  function snack(text, action, label = 'Rückgängig') {
    const el = $('#snack');
    el.innerHTML = `<span>${esc(text)}</span>${action ? `<button>${esc(label)}</button>` : ''}`;
    if (action) $('button', el).onclick = () => { hideSnack(); action(); };
    el.classList.add('show');
    clearTimeout(snackTimer);
    snackTimer = setTimeout(hideSnack, action ? 6000 : 3000);
  }
  function hideSnack() { $('#snack').classList.remove('show'); }

  // ---------- Sheets & Dialoge ----------
  const stack = [];
  function openSheet(html, opts = {}) {
    const wrap = document.createElement('div');
    wrap.className = 'sheet-wrap ' + (opts.cls || '');
    wrap.innerHTML = `<div class="scrim"></div><div class="sheet" role="dialog" aria-modal="true">${html}</div>`;
    $('#sheet-root').appendChild(wrap);
    // erzwingt Layout, damit die Einblend-Animation läuft
    void wrap.offsetWidth;
    wrap.classList.add('open');
    stack.push({ wrap, onClose: opts.onClose });
    $('.scrim', wrap).addEventListener('click', () => closeSheet(wrap));
    document.body.style.overflow = 'hidden';
    return wrap;
  }
  function closeSheet(wrap) {
    const i = stack.findIndex(e => e.wrap === wrap);
    if (i < 0) return;
    const [e] = stack.splice(i, 1);
    if (e.onClose) e.onClose();
    e.wrap.classList.remove('open');
    setTimeout(() => e.wrap.remove(), 280);
    if (!stack.length) document.body.style.overflow = '';
  }
  function closeTop() { if (!stack.length) return false; closeSheet(stack[stack.length - 1].wrap); return true; }
  function closeAll() { while (stack.length) closeTop(); }

  function askConfirm(text, okLabel = 'OK', danger = false) {
    return new Promise(resolve => {
      const w = openSheet(`<div class="dialog"><p>${esc(text)}</p><div class="row end">
        <button class="btn ghost" data-r="0">Abbrechen</button>
        <button class="btn ${danger ? 'danger' : 'primary'}" data-r="1">${esc(okLabel)}</button></div></div>`,
      { cls: 'is-dialog', onClose: () => resolve(false) });
      $$('[data-r]', w).forEach(b => b.addEventListener('click', () => { resolve(b.dataset.r === '1'); closeSheet(w); }));
    });
  }
  function askText(title, value = '', placeholder = '') {
    return new Promise(resolve => {
      const w = openSheet(`<div class="dialog"><h3>${esc(title)}</h3>
        <input class="inp" value="${esc(value)}" placeholder="${esc(placeholder)}" maxlength="40" enterkeyhint="done">
        <div class="row end"><button class="btn ghost" data-r="0">Abbrechen</button><button class="btn primary" data-r="1">OK</button></div></div>`,
      { cls: 'is-dialog', onClose: () => resolve(null) });
      const inp = $('input', w);
      const done = ok => { resolve(ok ? inp.value.trim() || null : null); closeSheet(w); };
      $$('[data-r]', w).forEach(b => b.addEventListener('click', () => done(b.dataset.r === '1')));
      inp.addEventListener('keydown', e => { if (e.key === 'Enter') done(true); });
      setTimeout(() => inp.focus(), 50);
    });
  }

  // ---------- Editor ----------
  function openEditor(id) {
    const existing = id ? find(id) : null;
    const f = currentFilter();
    const preset = {};
    if (!existing) {
      if (catById(f)) preset.categoryId = f;
      if (f === 'today' || f === 'overdue') preset.due = today();
      if (f === 'quick') preset.effort = 15;
    }
    const d = existing ? clone(existing) : normTask(Object.assign({ id: uid(), area: state.area, createdAt: Date.now() }, preset));

    const w = openSheet(`
      <header class="sheet-head">
        <button class="icon-btn" data-act="close" aria-label="Schließen">${icon('x')}</button>
        <h2>${existing ? 'Aufgabe bearbeiten' : 'Neue Aufgabe'}</h2>
        <button class="btn primary sm" data-act="save">${icon('check')}Speichern</button>
      </header>
      <div class="sheet-body">
        <input class="title-input" id="e-title" placeholder="Was ist zu tun?" maxlength="200" enterkeyhint="done" value="${esc(d.title)}">
        <div class="seg area-seg" id="e-area"></div>
        <div class="field"><label>${icon('flag')}Priorität</label><div class="prio-row" id="e-prio"></div></div>
        <div class="field"><label>${icon('tag')}Kategorie</label><div class="chips wrap" id="e-cat"></div></div>
        <div class="field"><label>${icon('cal')}Deadline</label>
          <div class="chips" id="e-dueq"></div>
          <div class="row"><input class="inp grow" type="date" id="e-due"><input class="inp" style="width:120px" type="time" id="e-time">
            <button class="icon-btn" data-act="clear-time" aria-label="Uhrzeit entfernen" id="e-time-x">${icon('x')}</button></div>
        </div>
        <div class="field"><label>${icon('clock')}Aufwand</label>
          <div class="chips wrap" id="e-effort"></div>
          <div class="row"><span>Eigener Wert:</span><input class="inp" style="width:110px" type="number" inputmode="numeric" min="0" max="10000" step="5" id="e-effort-min" placeholder="–"><span>Minuten</span></div>
        </div>
        <div class="field"><label>${icon('bell')}Erinnerung</label>
          <select id="e-rem">${REMINDERS.map(([v, l]) => `<option value="${v}">${l}</option>`).join('')}</select>
          <div class="row" id="e-rem-at-row" hidden><input class="inp grow" type="datetime-local" id="e-rem-at"></div>
          <p class="hint" id="e-rem-hint"></p>
        </div>
        <div class="field"><label>${icon('repeat')}Wiederholen</label>
          <select id="e-rep">${Object.entries(REPEATS).map(([v, l]) => `<option value="${v}">${l}</option>`).join('')}</select>
          <p class="hint" id="e-rep-hint" hidden></p>
        </div>
        <div class="field"><label>${icon('list')}Unteraufgaben</label>
          <div class="subs" id="e-subs"></div>
          <div class="row"><input class="inp grow" id="e-sub-new" placeholder="Schritt hinzufügen …" maxlength="200" enterkeyhint="enter">
            <button class="btn sm" data-act="sub-add" aria-label="Hinzufügen">${icon('plus')}</button></div>
        </div>
        <div class="field"><label>${icon('note')}Notizen</label><textarea id="e-notes" rows="3" placeholder="Details, Links, Gedanken …">${esc(d.notes)}</textarea></div>
        ${existing ? `<div class="field" style="background:none;box-shadow:none;padding:6px 0">
          <button class="btn ghost danger wide" data-act="delete">${icon('trash')}Aufgabe löschen</button></div>` : ''}
      </div>`, { cls: 'full' });

    const R = {
      area() {
        $('#e-area', w).innerHTML = Object.entries(AREAS).map(([k, a]) =>
          `<button data-act="area" data-v="${k}" class="${d.area === k ? 'sel' : ''}">${icon(a.icon)}${a.name}</button>`).join('');
      },
      prio() {
        $('#e-prio', w).innerHTML = PRIOS.map(p =>
          `<button class="prio-btn ${d.priority === p.v ? 'sel' : ''}" data-act="prio" data-v="${p.v}" style="--pc:${p.color}">${icon('flag')}${p.name}</button>`).join('');
      },
      cat() {
        $('#e-cat', w).innerHTML =
          `<button class="ochip ${!catById(d.categoryId) ? 'sel' : ''}" data-act="cat" data-v="">Keine</button>` +
          areaCats(d.area).map(c => `<button class="ochip ${d.categoryId === c.id ? 'sel' : ''}" data-act="cat" data-v="${c.id}"><i class="dot" style="--c:${c.color}"></i>${esc(c.name)}</button>`).join('') +
          `<button class="ochip add" data-act="cat-new">${icon('plus')}Neu</button>`;
      },
      due() {
        const td = today();
        const dow = parseYmd(td).getDay();
        const sat = dow === 6 || dow === 0 ? td : addDays(td, 6 - dow);
        const mon = addDays(td, ((8 - dow) % 7) || 7);
        const q = [['Heute', td], ['Morgen', addDays(td, 1)]];
        if (sat > addDays(td, 1)) q.push(['Wochenende', sat]);
        q.push(['Nächste Woche', mon], ['In 1 Monat', nextDate(td, 'monthly')], ['Keine', '']);
        $('#e-dueq', w).innerHTML = q.map(([l, v]) => `<button class="ochip ${(d.due || '') === v ? 'sel' : ''}" data-act="due" data-v="${v}">${l}</button>`).join('');
        $('#e-due', w).value = d.due || '';
        $('#e-time', w).value = d.dueTime || '';
        $('#e-time', w).disabled = !d.due;
        $('#e-time-x', w).hidden = !d.dueTime;
        R.rem();
      },
      effort() {
        $('#e-effort', w).innerHTML = `<button class="ochip ${!d.effort ? 'sel' : ''}" data-act="effort" data-v="0">Keiner</button>` +
          EFFORTS.map(m => `<button class="ochip ${d.effort === m ? 'sel' : ''}" data-act="effort" data-v="${m}">${fmtEffort(m)}</button>`).join('');
        const inp = $('#e-effort-min', w);
        if (document.activeElement !== inp) inp.value = d.effort && !EFFORTS.includes(d.effort) ? d.effort : '';
      },
      rem() {
        const sel = $('#e-rem', w);
        const r = d.reminder;
        sel.value = r.mode === 'none' ? 'none' : r.mode === 'custom' ? 'custom' : String(r.before);
        if (!sel.value) sel.value = 'custom';
        $('#e-rem-at-row', w).hidden = r.mode !== 'custom';
        if (r.mode === 'custom') $('#e-rem-at', w).value = r.at || '';
        const hint = $('#e-rem-hint', w);
        const ms = reminderMs(d);
        hint.className = 'hint';
        if (r.mode === 'none') { hint.innerHTML = ''; return; }
        if (r.mode === 'before' && !d.due) { hint.className = 'hint warn'; hint.innerHTML = icon('alert') + 'Bitte zuerst eine Deadline wählen.'; return; }
        if (!ms) { hint.innerHTML = ''; return; }
        if (ms <= Date.now()) { hint.className = 'hint warn'; hint.innerHTML = icon('alert') + `Der Zeitpunkt (${fmtWhen(ms)}) liegt in der Vergangenheit.`; return; }
        const info = nativeInfo();
        const perm = info.notif === 'granted' ? '' : ' Beim Speichern wirst du nach der Erlaubnis für Benachrichtigungen gefragt.';
        const extra = d.snoozedUntil ? ' (verschoben)' : (!d.dueTime && r.mode === 'before' ? ` · ohne Uhrzeit gilt ${fmtTime(state.settings.reminderTime)} Uhr` : '');
        hint.className = 'hint ok';
        hint.innerHTML = icon('bell') + `<span>Benachrichtigung ${fmtWhen(ms)}${extra}.${perm}</span>`;
      },
      rep() {
        $('#e-rep', w).value = d.repeat;
        const h = $('#e-rep-hint', w);
        h.hidden = d.repeat === 'none';
        h.textContent = d.due ? 'Beim Erledigen wird automatisch die nächste Aufgabe angelegt.' : 'Ohne Deadline startet die Wiederholung ab heute.';
      },
      subs() {
        $('#e-subs', w).innerHTML = d.subtasks.map(s => `<div class="sub ${s.done ? 'done' : ''}" data-sid="${s.id}">
          <button class="check" data-act="sub-toggle" aria-label="Abhaken">${icon('check')}</button>
          <input value="${esc(s.title)}" data-act="sub-title" maxlength="200">
          <button class="icon-btn" data-act="sub-del" aria-label="Entfernen">${icon('trash')}</button></div>`).join('');
      },
    };
    Object.values(R).forEach(fn => fn());

    const resetSnooze = () => { d.snoozedUntil = null; };
    w.addEventListener('click', async e => {
      const b = e.target.closest('[data-act]'); if (!b) return;
      const v = b.dataset.v;
      switch (b.dataset.act) {
        case 'close': closeSheet(w); break;
        case 'save': saveDraft(); break;
        case 'area':
          if (d.area !== v) { d.area = v; if (catById(d.categoryId) && catById(d.categoryId).area !== v) d.categoryId = null; R.area(); R.cat(); }
          break;
        case 'prio': d.priority = Number(v); R.prio(); break;
        case 'cat': d.categoryId = v || null; R.cat(); break;
        case 'cat-new': {
          const name = await askText(`Neue Kategorie (${AREAS[d.area].name})`, '', 'z. B. Garten');
          if (name) {
            const used = areaCats(d.area).map(c => c.color);
            const c = { id: uid(), area: d.area, name, color: PALETTE.find(p => !used.includes(p)) || PALETTE[Math.floor(Math.random() * PALETTE.length)] };
            state.categories.push(c); persist(); d.categoryId = c.id; R.cat(); render();
          }
          break;
        }
        case 'due':
          d.due = v || null; if (!d.due) d.dueTime = null; resetSnooze(); R.due(); R.rep(); break;
        case 'clear-time': d.dueTime = null; resetSnooze(); R.due(); break;
        case 'effort': d.effort = Number(v) || null; R.effort(); break;
        case 'sub-add': addSub(); break;
        case 'sub-toggle': { const s = d.subtasks.find(x => x.id === b.closest('.sub').dataset.sid); if (s) { s.done = !s.done; R.subs(); } break; }
        case 'sub-del': d.subtasks = d.subtasks.filter(x => x.id !== b.closest('.sub').dataset.sid); R.subs(); break;
        case 'delete':
          if (await askConfirm(`„${d.title}“ wirklich löschen?`, 'Löschen', true)) {
            const idx = state.tasks.findIndex(t => t.id === d.id);
            const [removed] = state.tasks.splice(idx, 1);
            save(); render(); closeSheet(w);
            snack('Aufgabe gelöscht', () => { state.tasks.splice(idx, 0, removed); save(); render(); });
          }
          break;
      }
    });
    w.addEventListener('input', e => {
      const el = e.target;
      if (el.id === 'e-title') { d.title = el.value; el.classList.remove('shake'); }
      else if (el.id === 'e-notes') d.notes = el.value;
      else if (el.id === 'e-effort-min') { const n = Math.round(Number(el.value)); d.effort = n > 0 ? n : null; R.effort(); }
      else if (el.dataset.act === 'sub-title') { const s = d.subtasks.find(x => x.id === el.closest('.sub').dataset.sid); if (s) s.title = el.value; }
    });
    w.addEventListener('change', e => {
      const el = e.target;
      if (el.id === 'e-due') { d.due = el.value || null; if (!d.due) d.dueTime = null; resetSnooze(); R.due(); R.rep(); }
      else if (el.id === 'e-time') { d.dueTime = el.value || null; resetSnooze(); R.due(); }
      else if (el.id === 'e-rem') {
        resetSnooze();
        if (el.value === 'none') d.reminder = { mode: 'none', before: 0, at: null };
        else if (el.value === 'custom') {
          const base = reminderMs(d) || (d.due ? atTime(d.due, d.dueTime || state.settings.reminderTime) : Math.ceil((Date.now() + 3600000) / 900000) * 900000);
          d.reminder = { mode: 'custom', before: 0, at: toLocalDT(base) };
        } else d.reminder = { mode: 'before', before: Number(el.value), at: null };
        R.rem();
      } else if (el.id === 'e-rem-at') { resetSnooze(); d.reminder.at = el.value || null; R.rem(); }
      else if (el.id === 'e-rep') { d.repeat = el.value; R.rep(); }
    });
    w.addEventListener('keydown', e => {
      if (e.key !== 'Enter') return;
      if (e.target.id === 'e-sub-new') { e.preventDefault(); addSub(); }
      else if (e.target.id === 'e-title') { e.preventDefault(); e.target.blur(); }
    });
    function addSub() {
      const inp = $('#e-sub-new', w);
      const title = inp.value.trim();
      if (!title) return;
      d.subtasks.push({ id: uid(), title, done: false });
      inp.value = ''; R.subs(); inp.focus();
    }
    function saveDraft() {
      d.title = d.title.trim();
      if (!d.title) {
        const ti = $('#e-title', w); ti.classList.remove('shake'); void ti.offsetWidth; ti.classList.add('shake'); ti.focus();
        return;
      }
      addSub();
      d.subtasks = d.subtasks.filter(s => s.title.trim());
      if (d.repeat !== 'none' && !d.due) d.due = today();
      if (!d.due) d.dueTime = null;
      const target = find(d.id);
      if (target) Object.assign(target, d); else state.tasks.push(d);
      save();
      if (d.area !== state.area) snack(`In ${AREAS[d.area].name} gespeichert`, () => setArea(d.area), 'Anzeigen');
      render();
      closeSheet(w);
      const ms = reminderMs(d);
      if (ms && ms > Date.now()) ensurePermission();
    }
    if (!existing) setTimeout(() => $('#e-title', w).focus(), 300);
  }

  // ---------- Einstellungen ----------
  let settingsWrap = null;
  let catArea = null;
  let openCat = null;
  function openSettings() {
    catArea = state.area; openCat = null;
    settingsWrap = openSheet(`
      <header class="sheet-head">
        <button class="icon-btn" data-act="close" aria-label="Schließen">${icon('x')}</button>
        <h2>Einstellungen</h2>
      </header>
      <div class="sheet-body" id="settings-body"></div>`, { cls: 'full', onClose: () => { settingsWrap = null; } });
    refreshSettings();
    const w = settingsWrap;
    w.addEventListener('click', async e => {
      const b = e.target.closest('[data-act]'); if (!b) return;
      const row = b.closest('[data-cid]');
      const cat = row ? catById(row.dataset.cid) : null;
      switch (b.dataset.act) {
        case 'close': closeSheet(w); break;
        case 'perm':
          if (native) native.requestNotificationPermission();
          else if ('Notification' in window) Notification.requestPermission().then(refreshSettings);
          break;
        case 'perm-settings': native && native.openNotificationSettings(); break;
        case 'exact': native && native.openExactAlarmSettings(); break;
        case 'test':
          if (native) { native.testReminder(5); snack('Test-Benachrichtigung kommt in 5 Sekunden'); }
          else snack('Test nur in der Android-App möglich');
          break;
        case 'theme': state.settings.theme = b.dataset.v; persist(); render(); refreshSettings(); break;
        case 'cat-area': catArea = b.dataset.v; openCat = null; refreshSettings(); break;
        case 'cat-color': openCat = openCat === cat.id ? null : cat.id; refreshSettings(); break;
        case 'cat-pick': {
          const c = catById(b.closest('[data-for]').dataset.for);
          if (c) { c.color = b.dataset.v; persist(); render(); refreshSettings(); }
          break;
        }
        case 'cat-del': {
          const n = state.tasks.filter(t => t.categoryId === cat.id).length;
          if (await askConfirm(`Kategorie „${cat.name}“ löschen?${n ? ` ${n} Aufgabe(n) bleiben erhalten, nur ohne Kategorie.` : ''}`, 'Löschen', true)) {
            state.categories = state.categories.filter(c => c !== cat);
            state.tasks.forEach(t => { if (t.categoryId === cat.id) t.categoryId = null; });
            save(); render(); refreshSettings();
          }
          break;
        }
        case 'cat-add': {
          const name = await askText(`Neue Kategorie (${AREAS[catArea].name})`, '', 'z. B. Garten');
          if (name) {
            const used = areaCats(catArea).map(c => c.color);
            state.categories.push({ id: uid(), area: catArea, name, color: PALETTE.find(p => !used.includes(p)) || PALETTE[0] });
            persist(); render(); refreshSettings();
          }
          break;
        }
        case 'export': exportData(); break;
        case 'import': importData(); break;
        case 'clear-done': clearDone(); break;
      }
    });
    w.addEventListener('change', e => {
      const el = e.target;
      if (el.id === 's-remtime' && el.value) { state.settings.reminderTime = el.value; save(); render(); }
      else if (el.dataset.act === 'cat-name') {
        const c = catById(el.closest('[data-cid]').dataset.cid);
        if (c && el.value.trim()) { c.name = el.value.trim(); save(); render(); } else if (c) el.value = c.name;
      }
    });
  }
  function refreshSettings() {
    if (!settingsWrap) return;
    const body = $('#settings-body', settingsWrap);
    const info = nativeInfo();
    const granted = info.notif === 'granted';
    const theme = state.settings.theme;
    const pending = state.tasks.filter(t => { const ms = reminderMs(t); return ms && ms > Date.now(); }).length;
    let notif;
    if (native) {
      notif = `<div class="set-row"><span class="status-dot ${granted ? 'ok' : ''}"></span><div class="grow">Benachrichtigungen ${granted ? 'erlaubt' : 'nicht erlaubt'}<small>${pending} geplante Erinnerung(en)</small></div>
        ${granted ? `<button class="btn sm" data-act="test">Testen</button>` : `<button class="btn primary sm" data-act="perm">Erlauben</button>`}</div>`;
      if (info.exact === false) notif += `<div class="set-row"><span class="status-dot"></span><div class="grow">Pünktliche Erinnerungen aus<small>„Wecker &amp; Erinnerungen“ erlauben, sonst kann es Minuten später werden</small></div><button class="btn sm" data-act="exact">Öffnen</button></div>`;
      notif += `<div class="set-row"><div class="grow">Systemeinstellungen<small>Ton, Vibration, Sperrbildschirm</small></div><button class="btn sm" data-act="perm-settings">Öffnen</button></div>`;
    } else {
      notif = `<div class="set-row"><span class="status-dot ${granted ? 'ok' : ''}"></span><div class="grow">Browser-Vorschau<small>Erinnerungen kommen hier nur, solange die Seite offen ist. In der Android-App auch bei geschlossener App.</small></div>
        ${!granted && 'Notification' in window ? `<button class="btn sm" data-act="perm">Erlauben</button>` : ''}</div>`;
    }
    notif += `<div class="set-row"><div class="grow">Uhrzeit für Erinnerungen<small>wenn die Deadline keine Uhrzeit hat</small></div><input class="inp" type="time" id="s-remtime" value="${state.settings.reminderTime}"></div>`;

    const cats = areaCats(catArea);
    const catRows = cats.map(c => {
      const n = state.tasks.filter(t => t.categoryId === c.id && !t.done).length;
      return `<div class="cat-row" data-cid="${c.id}">
          <button class="swatch" data-act="cat-color" style="background:${c.color}" aria-label="Farbe ändern"></button>
          <input value="${esc(c.name)}" data-act="cat-name" maxlength="40" aria-label="Name">
          <span class="cnt">${n || ''}</span>
          <button class="icon-btn" data-act="cat-del" aria-label="Löschen">${icon('trash')}</button></div>` +
        (openCat === c.id ? `<div class="palette" data-for="${c.id}">${PALETTE.map(p => `<button class="swatch ${p === c.color ? 'sel' : ''}" data-act="cat-pick" data-v="${p}" style="background:${p}" aria-label="Farbe ${p}"></button>`).join('')}</div>` : '');
    }).join('');

    const doneCount = state.tasks.filter(t => t.done).length;
    body.innerHTML = `
      <div class="field"><label>${icon('bell')}Erinnerungen</label>${notif}</div>
      <div class="field"><label>${icon('tag')}Kategorien</label>
        <div class="seg" style="margin-bottom:6px">${Object.entries(AREAS).map(([k, a]) => `<button data-act="cat-area" data-v="${k}" class="${catArea === k ? 'sel' : ''}">${icon(a.icon)}${a.name}</button>`).join('')}</div>
        ${catRows || '<p class="hint">Noch keine Kategorien.</p>'}
        <button class="btn ghost wide" style="margin-top:8px" data-act="cat-add">${icon('plus')}Kategorie hinzufügen</button>
        <p class="hint">Tippe auf den Farbkreis, um die Farbe zu ändern.</p>
      </div>
      <div class="field"><label>Darstellung</label>
        <div class="seg">${[['auto', 'System'], ['light', 'Hell'], ['dark', 'Dunkel']].map(([v, l]) => `<button data-act="theme" data-v="${v}" class="${theme === v ? 'sel' : ''}">${l}</button>`).join('')}</div>
      </div>
      <div class="field"><label>Daten</label>
        <div class="btn-col">
          <button class="btn" data-act="export">${icon('down')}Backup speichern</button>
          <button class="btn" data-act="import">${icon('up')}Backup wiederherstellen</button>
          ${doneCount ? `<button class="btn ghost danger" data-act="clear-done">${icon('trash')}Alle ${doneCount} erledigten Aufgaben löschen</button>` : ''}
        </div>
        <p class="hint">Die Aufgaben liegen nur auf diesem Gerät. Ein Backup schützt vor Datenverlust, z. B. vor einer Neuinstallation.</p>
      </div>
      <p class="about">Aufgaben ${info.version ? 'Version ' + esc(info.version) : '(Browser-Vorschau)'}</p>`;
  }

  async function clearDone(areaOnly) {
    const list = state.tasks.filter(t => t.done && (!areaOnly || t.area === state.area));
    if (!list.length) return;
    if (!await askConfirm(`${list.length} erledigte Aufgabe(n) endgültig löschen?`, 'Löschen', true)) return;
    state.tasks = state.tasks.filter(t => !list.includes(t));
    save(); render(); refreshSettings();
  }

  // ---------- Backup ----------
  function exportData() {
    const data = JSON.stringify({ app: 'aufgaben', version: 1, exportedAt: new Date().toISOString(), tasks: state.tasks, categories: state.categories, settings: state.settings }, null, 1);
    const name = `aufgaben-backup-${today()}.json`;
    if (native) { native.saveFile(name, data); return; }
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([data], { type: 'application/json' }));
    a.download = name;
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 2000);
  }
  function importData() {
    if (native) { native.openFile(); return; }
    const inp = document.createElement('input');
    inp.type = 'file'; inp.accept = 'application/json,.json';
    inp.onchange = async () => { const f = inp.files[0]; if (f) handleImport(await f.text()); };
    inp.click();
  }
  async function handleImport(text) {
    let data = null;
    try { data = JSON.parse(text); } catch (e) { /* unten behandelt */ }
    if (!data || !Array.isArray(data.tasks)) { snack('Die Datei ist kein gültiges Backup'); return; }
    if (!await askConfirm(`Backup mit ${data.tasks.length} Aufgabe(n) laden? Die aktuellen Aufgaben werden dabei ersetzt.`, 'Wiederherstellen', true)) return;
    state = normalize({ tasks: data.tasks, categories: data.categories, settings: data.settings, area: state.area, filter: {} });
    save(); render(); refreshSettings();
    snack('Backup wiederhergestellt');
  }

  // ---------- Native Ereignisse ----------
  window.__nativeEvent = ev => {
    if (!ev) return;
    switch (ev.type) {
      case 'actions': applyNativeActions(); break;
      case 'resume': applyNativeActions(); render(); break;
      case 'permission':
        refreshSettings();
        if (ev.granted) { syncReminders(); snack('Benachrichtigungen erlaubt ✓'); }
        else snack('Ohne Erlaubnis kann die App nicht erinnern', () => native.openNotificationSettings(), 'Einstellungen');
        break;
      case 'file': handleImport(ev.content || ''); break;
      case 'saved': snack(ev.ok ? 'Backup gespeichert ✓' : 'Backup wurde nicht gespeichert'); break;
      case 'theme': nativeDark = !!ev.dark; render(); break;
    }
  };
  // Zurück-Taste von Android: true = in der App behandelt
  window.__onBack = () => {
    if (closeTop()) return true;
    if (!$('#searchbar').hidden) { closeSearch(); return true; }
    if (currentFilter() !== 'all') { state.filter[state.area] = 'all'; persist(); render(); return true; }
    return false;
  };

  // ---------- Suche ----------
  function openSearch() {
    $('#searchbar').hidden = false;
    $('#search').focus();
  }
  function closeSearch() {
    $('#searchbar').hidden = true;
    $('#search').value = ''; searchQuery = '';
    renderList();
  }

  // ---------- Ereignisse ----------
  $('.switch').addEventListener('click', e => { const b = e.target.closest('[data-area]'); if (b) setArea(b.dataset.area); });
  $('#btn-search').addEventListener('click', () => ($('#searchbar').hidden ? openSearch() : closeSearch()));
  $('#search-close').addEventListener('click', closeSearch);
  $('#search').addEventListener('input', e => { searchQuery = e.target.value; renderList(); });
  $('#btn-settings').addEventListener('click', openSettings);
  $('#fab').addEventListener('click', () => openEditor(null));
  $('#sort').addEventListener('change', e => { state.settings.sort = e.target.value; persist(); renderList(); });
  const onFilter = e => {
    const b = e.target.closest('[data-filter]'); if (!b) return;
    const f = b.dataset.filter;
    state.filter[state.area] = currentFilter() === f && f !== 'all' ? 'all' : f;
    persist(); render();
  };
  $('#filters').addEventListener('click', onFilter);
  $('#stats').addEventListener('click', onFilter);
  $('#list').addEventListener('click', e => {
    const b = e.target.closest('[data-act]'); if (!b) return;
    const cardEl = b.closest('.card');
    switch (b.dataset.act) {
      case 'toggle': toggleDone(cardEl.dataset.id, cardEl); break;
      case 'edit': openEditor(cardEl.dataset.id); break;
      case 'done-toggle': state.settings.doneOpen = !state.settings.doneOpen; persist(); renderList(); break;
      case 'clear-done': clearDone(true); break;
    }
  });
  document.addEventListener('keydown', e => { if (e.key === 'Escape') window.__onBack(); });
  document.addEventListener('visibilitychange', () => { if (!document.hidden) { applyNativeActions(); render(); } });
  if (window.matchMedia) matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => render());
  // Fälligkeiten laufen mit der Zeit ab: regelmäßig neu zeichnen (ohne offene Dialoge zu stören)
  setInterval(() => { if (!document.hidden) render(); }, 60000);

  // ---------- Start ----------
  applyNativeActions();
  render();
  syncReminders();
})();
