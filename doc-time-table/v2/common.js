/*
 * Общий модуль макетов электронного табло: данные рейсов и карта.
 * Источник геометрии и расписаний - geo.js (копия doc-dashboard1/geo.js: станции, перегоны, остановки маршрутов из db-data).
 * Рейсы, опоздания, GPS и составы имитируются детерминированно: одинаковый результат при каждом открытии.
 * Структура повторяет таблицы БД: route + route_station -> маршрут и остановки, trip -> рейс,
 * train + train_wagon -> поезд и состав, train_geo_location -> положение поезда.
 * Время - Казахстан, UTC+5. Параметр ?t=14:30 фиксирует время суток для показа.
 */
'use strict';

const TT = (function () {
  const TZ = 5 * 3600e3;
  const MIN = 60e3;

  // ---------- время ----------
  const q = new URLSearchParams(location.search);
  let offset = 0;
  if (q.get('t')) {
    const [h, m] = q.get('t').split(':').map(Number);
    const n = Date.now();
    const loc = new Date(n + TZ);
    loc.setUTCHours(h, m || 0, 0, 0);
    offset = loc.getTime() - TZ - n;
  }
  const now = () => Date.now() + offset;
  const L = (ms) => new Date(ms + TZ);
  const pad = (n) => String(n).padStart(2, '0');
  const fmtT = (ms) => { const d = L(ms); return pad(d.getUTCHours()) + ':' + pad(d.getUTCMinutes()); };
  const fmtTS = (ms) => { const d = L(ms); return fmtT(ms) + ':' + pad(d.getUTCSeconds()); };
  const MONTHS = ['января', 'февраля', 'марта', 'апреля', 'мая', 'июня', 'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря'];
  const MONTHS_S = ['янв', 'фев', 'мар', 'апр', 'мая', 'июн', 'июл', 'авг', 'сен', 'окт', 'ноя', 'дек'];
  const WD = ['воскресенье', 'понедельник', 'вторник', 'среда', 'четверг', 'пятница', 'суббота'];
  const dayStart = (ms) => { const d = L(ms); d.setUTCHours(0, 0, 0, 0); return d.getTime() - TZ; };
  const fmtDate = (ms) => { const d = L(ms); return d.getUTCDate() + ' ' + MONTHS[d.getUTCMonth()] + ', ' + WD[d.getUTCDay()]; };
  const fmtDay = (ms) => { const d = L(ms); return d.getUTCDate() + ' ' + MONTHS_S[d.getUTCMonth()]; };
  const hourOf = (ms) => L(ms).getUTCHours();
  const fmtDelay = (min) => {
    min = Math.round(min);
    if (min < 60) return 'позже на ' + min + ' мин';
    return 'позже на ' + Math.floor(min / 60) + ' ч ' + pad(min % 60) + ' мин';
  };
  const fmtDur = (min) => {
    min = Math.max(0, Math.round(min));
    if (min < 60) return min + ' мин';
    return Math.floor(min / 60) + ' ч ' + pad(min % 60) + ' мин';
  };

  // ---------- случайность ----------
  function hash(s) {
    let h = 2166136261;
    for (const c of String(s)) { h ^= c.charCodeAt(0); h = Math.imul(h, 16777619); }
    return h >>> 0;
  }
  function rnd(seed) {
    return function () {
      seed |= 0; seed = seed + 0x6D2B79F5 | 0;
      let t = Math.imul(seed ^ seed >>> 15, 1 | seed);
      t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t;
      return ((t ^ t >>> 14) >>> 0) / 4294967296;
    };
  }

  // ---------- станции ----------
  const ST = GEO.stations;
  const stName = (id) => ST[id][0];
  const stXY = (id) => [ST[id][1], ST[id][2]];

  // ---------- маршруты (route + route_station) ----------
  const REV_DEP = { 1: 1230, 103: 510, 201: 1260, 202: 1380, 203: 1080, 204: 960, 205: 1150 };
  const routes = [];
  for (const r of GEO.routes) {
    const nums = r.num.split('/');
    const st = r.st.map(([sid, km, stop, arr, dep]) => ({ sid, km, stop: !!stop, arr, dep }));
    const loop = st[0].sid === st[st.length - 1].sid;
    const total = st[st.length - 1].km;
    let turn = -1;
    if (loop) {
      let best = 1e9;
      st.forEach((s, i) => { if (s.stop && Math.abs(s.km - total / 2) < best) { best = Math.abs(s.km - total / 2); turn = i; } });
    }
    routes.push({ id: r.id, base: r.id, nums, name: r.name, st, loop, turn, total, rev: false });
    if (!loop) {
      const d0 = st[0].dep, T = st[st.length - 1].arr - d0, n0 = REV_DEP[r.id];
      const rs = st.slice().reverse().map((s) => ({
        sid: s.sid, km: total - s.km, stop: s.stop,
        arr: s.dep == null ? null : n0 + T - (s.dep - d0),
        dep: s.arr == null ? null : n0 + T - (s.arr - d0),
      }));
      routes.push({ id: r.id * 10 + 1, base: r.id, nums: [nums[1] || nums[0], nums[0]], name: r.name.split(' — ').reverse().join(' — '), st: rs, loop: false, turn: -1, total, rev: true });
    }
  }
  // номер поезда на остановке: у кольцевого маршрута после разворота - второй номер
  function numAt(route, i, kind) {
    if (!route.loop) return route.nums[0];
    if (i < route.turn || (i === route.turn && kind === 'arr')) return route.nums[0];
    return route.nums[1] || route.nums[0];
  }

  // геометрия маршрута: точки с километражем
  function buildLine(route) {
    const pts = [];
    for (let i = 1; i < route.st.length; i++) {
      const a = route.st[i - 1], b = route.st[i];
      const key = Math.min(a.sid, b.sid) + '-' + Math.max(a.sid, b.sid);
      const raw = GEO.seg[key];
      let c = [];
      for (let j = 0; j < raw.length; j += 2) c.push([raw[j], raw[j + 1]]);
      if (a.sid > b.sid) c.reverse();
      let len = 0;
      const ls = [0];
      for (let j = 1; j < c.length; j++) { len += Math.hypot(c[j][0] - c[j - 1][0], c[j][1] - c[j - 1][1]); ls.push(len); }
      c.forEach((p, j) => {
        if (pts.length && j === 0) return;
        pts.push([p[0], p[1], a.km + (len ? ls[j] / len : 0) * (b.km - a.km)]);
      });
    }
    return pts;
  }
  routes.forEach((r) => { r.line = buildLine(r); });
  // В демо-данных у маршрута один рейс в сутки - табло получается пустым. Для макета каждый маршрут
  // повторён ещё двумя назначениями со сдвигом времени и номерами +100 и +200.
  routes.slice().forEach((r, ri) => {
    [1, 2].forEach((k) => {
      let shift = k * 440 + (ri % 5) * 37;
      const d0 = r.st[0].dep + shift;
      if (d0 >= 1440) shift -= 1440;
      const mv = (m) => (m == null ? null : m + shift);
      routes.push(Object.assign({}, r, {
        id: r.id * 100 + k,
        nums: r.nums.map((n) => String(+n + k * 100)),
        st: r.st.map((s) => Object.assign({}, s, { arr: mv(s.arr), dep: mv(s.dep) })),
      }));
    });
  });
  function atKm(route, km) {
    const p = route.line;
    if (km <= p[0][2]) return [p[0][0], p[0][1], 0];
    for (let i = 1; i < p.length; i++) {
      if (p[i][2] >= km) {
        const a = p[i - 1], b = p[i], f = (km - a[2]) / ((b[2] - a[2]) || 1);
        return [a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, Math.atan2(-(b[1] - a[1]), b[0] - a[0])];
      }
    }
    const z = p[p.length - 1];
    return [z[0], z[1], 0];
  }

  // ---------- поезда и составы (train, train_wagon) ----------
  const WTYPE = { STAFF: 'Штабной', SV: 'СВ', LUX: 'Люкс', K: 'Купейный', P: 'Плацкартный', S: 'Сидячий', R: 'Ресторан' };
  const WSHORT = { STAFF: 'Шт', SV: 'СВ', LUX: 'Л', K: 'К', P: 'П', S: 'С', R: 'Р' };
  const TRAIN_NAMES = ['Тулпар-1', 'Тулпар-2', 'Тальго-659', 'Сборный-1', 'Сарыарка', 'Жетысу', 'Есиль', 'Ертис', 'Шалкар', 'Арка', 'Отрар', 'Кокше', 'Алатау', 'Сырдария', 'Тобол', 'Баянаул', 'Каспий'];
  function makeWagons(seed, routeId) {
    const R = rnd(seed);
    const short = routeId === 102 || routeId === 204;
    const w = [];
    if (short) {
      const n = 6 + Math.floor(R() * 3);
      for (let i = 0; i < n; i++) w.push(i === 0 ? 'STAFF' : i === 3 ? 'R' : 'S');
    } else {
      const n = 10 + Math.floor(R() * 7);
      w.push('STAFF');
      if (R() < 0.4) w.push('LUX');
      const sv = 1 + Math.floor(R() * 2);
      for (let i = 0; i < sv; i++) w.push('SV');
      const k = 3 + Math.floor(R() * 3);
      for (let i = 0; i < k; i++) w.push('K');
      w.push('R');
      while (w.length < n) w.push('P');
    }
    return w.map((t, i) => ({ num: i + 1, type: t, text: WTYPE[t], short: WSHORT[t], number: String(5000000 + Math.floor(R() * 999999)).slice(0, 8) }));
  }

  // ---------- рейсы (trip) ----------
  const trips = [];
  (function () {
    const today = dayStart(now());
    for (let d = -3; d <= 1; d++) {
      const day = today + d * 86400e3;
      routes.forEach((route, ri) => {
        const id = hash(route.id + ':' + day);
        const R = rnd(id);
        const x = R();
        let D = 0;
        if (x > 0.55) D = 4 + Math.floor(R() * 9);
        if (x > 0.78) D = 15 + Math.floor(R() * 30);
        if (x > 0.95) D = 55 + Math.floor(R() * 50);
        const cancel = d === 0 && route.id === 2051;
        // сегодняшний № 109 отправится с опозданием: задержка объявлена до отправления
        const D0 = d === 0 && route.nums[0] === '109' ? 25 : 0;
        const ramp = 0.25 + R() * 0.4;
        const dk = (km) => D * Math.min(1, km / (ramp * route.total));
        const stops = route.st.map((s, i) => {
          const sArr = s.arr == null ? null : day + s.arr * MIN;
          const sDep = s.dep == null ? null : day + s.dep * MIN;
          const dl = (D0 + Math.round(dk(s.km))) * MIN;
          return {
            i, sid: s.sid, name: stName(s.sid), km: s.km, stop: s.stop,
            arr: sArr, dep: sDep,
            arrA: sArr == null ? null : sArr + dl,
            depA: sDep == null ? null : sDep + dl,
          };
        });
        const tn = TRAIN_NAMES[(ri + (d + 3) * 3) % TRAIN_NAMES.length];
        trips.push({
          id, route, day, cancel,
          planned: stops[0].dep,
          num: route.nums[0],
          name: route.name,
          from: stops[0].name, to: stops[stops.length - 1].name,
          stops,
          train: { name: tn, wagons: makeWagons(id, route.base) },
          gps: R() > 0.12,
        });
      });
    }
    // для макета, от текущего времени: два поезда из Астаны-1 на посадке (отправление через 10-15 и 25-30 минут);
    // третий - состав подан (placed), посадка начнётся через 8-13 минут; четвёртый отправится позже на 20 минут
    const t0 = Math.ceil(now() / (5 * MIN)) * 5 * MIN;
    // порядок: на посадке - до Алматы и до Петропавловска, состав подан - до Алматы, опаздывает - до Павлодара
    const fromAst = routes.filter((r) => r.id === r.base && stName(r.st[0].sid) === 'Астана-1');
    [0, 2, 1, 3].map((i) => fromAst[i]).forEach((r, k) => {
      const late = k === 3 ? 20 * MIN : 0;
      const dep = t0 + [10, 25, 38, 50][k] * MIN, day = dep - r.st[0].dep * MIN;
      const route = Object.assign({}, r, { id: r.id * 100 + 7 + k, nums: r.nums.map((n) => String(+n + 300 + k * 100)) });
      const stops = route.st.map((x, i) => {
        const arr = x.arr == null ? null : day + x.arr * MIN, d = x.dep == null ? null : day + x.dep * MIN;
        return { i, sid: x.sid, name: stName(x.sid), km: x.km, stop: x.stop, arr, dep: d, arrA: arr == null ? null : arr + late, depA: d == null ? null : d + late };
      });
      const id = hash(route.id + ':board');
      trips.push({
        id, route, day, cancel: false, placed: k === 2, planned: stops[0].dep, num: route.nums[0], name: route.name,
        from: stops[0].name, to: stops[stops.length - 1].name, stops,
        train: { name: TRAIN_NAMES[(k * 5 + 2) % TRAIN_NAMES.length], wagons: makeWagons(id, route.base) }, gps: true,
      });
    });
    // табло прибытия: проходящий поезд (Нурлы Жол — Аркалык через Астану-1) прибыл 20 минут назад,
    // простоял 15 минут и покинул станцию 5 минут назад. В данных маршрута Астана-1 - без остановки, для макета остановка добавлена
    const via = routes.find((r) => r.id === r.base && stName(r.st[0].sid) !== 'Астана-1' && r.st.some((x, i) => i > 0 && i < r.st.length - 1 && stName(x.sid) === 'Астана-1'));
    if (via) {
      const at = via.st.findIndex((x, i) => i > 0 && stName(x.sid) === 'Астана-1');
      const dwell = 15;
      const st = via.st.map((x, i) => i < at ? x : i === at ? Object.assign({}, x, { stop: true, dep: x.arr + dwell })
        : Object.assign({}, x, { arr: x.arr == null ? null : x.arr + dwell, dep: x.dep == null ? null : x.dep + dwell }));
      const day = t0 - 5 * MIN - st[at].dep * MIN;
      const route = Object.assign({}, via, { st, id: via.id * 100 + 9, nums: via.nums.map((n) => String(+n + 800)) });
      const stops = st.map((x, i) => {
        const a = x.arr == null ? null : day + x.arr * MIN, d = x.dep == null ? null : day + x.dep * MIN;
        return { i, sid: x.sid, name: stName(x.sid), km: x.km, stop: x.stop, arr: a, dep: d, arrA: a, depA: d };
      });
      const id = hash(route.id + ':via');
      trips.push({
        id, route, day, cancel: false, planned: stops[0].dep, num: route.nums[0], name: route.name,
        from: stops[0].name, to: stops[stops.length - 1].name, stops,
        train: { name: TRAIN_NAMES[4 % TRAIN_NAMES.length], wagons: makeWagons(id, route.base) }, gps: true,
      });
    }
    // табло прибытия так же: один уже прибыл, два подходят (через 5-10 и 20-25 минут), один прибудет позже на 20 минут
    const toAst = routes.filter((r) => r.id !== r.base && stName(r.st[r.st.length - 1].sid) === 'Астана-1');
    toAst.slice(0, 4).forEach((r, k) => {
      const late = k === 3 ? 20 * MIN : 0;
      const last = r.st[r.st.length - 1];
      const arr = t0 + [-5, 10, 25, 45][k] * MIN, day = arr - last.arr * MIN;
      const route = Object.assign({}, r, { id: r.id * 100 + 3 + k, nums: r.nums.map((n) => String(+n + 300 + k * 100)) });
      const stops = route.st.map((x, i) => {
        const a = x.arr == null ? null : day + x.arr * MIN, d = x.dep == null ? null : day + x.dep * MIN;
        // опоздание набрано в пути: с середины маршрута
        const lt = x.km > route.total / 2 ? late : 0;
        return { i, sid: x.sid, name: stName(x.sid), km: x.km, stop: x.stop, arr: a, dep: d, arrA: a == null ? null : a + lt, depA: d == null ? null : d + lt };
      });
      const id = hash(route.id + ':arr');
      trips.push({
        id, route, day, cancel: false, planned: stops[0].dep, num: route.nums[0], name: route.name,
        from: stops[0].name, to: stops[stops.length - 1].name, stops,
        train: { name: TRAIN_NAMES[(k * 3 + 1) % TRAIN_NAMES.length], wagons: makeWagons(id, route.base) }, gps: true,
      });
    });
  })();

  // ---------- состояние рейса на момент времени ----------
  function state(trip, t) {
    const s = trip.stops, first = s[0], last = s[s.length - 1];
    const tEnd = last.arrA;
    if (trip.cancel) return { phase: 'cancel', km: 0, delay: 0 };
    if (t < first.depA) {
      return { phase: t >= first.depA - 30 * MIN ? 'board' : 'wait', km: 0, delay: Math.round((first.depA - first.dep) / MIN), at: first, next: first, prev: null, speed: 0 };
    }
    if (t >= tEnd) return { phase: 'done', km: trip.route.total, delay: Math.round((last.arrA - last.arr) / MIN), at: last, prev: last, next: null, speed: 0 };
    // события по времени
    for (let i = 0; i < s.length; i++) {
      const a = s[i];
      const ta = a.arrA == null ? a.depA : a.arrA;
      const td = a.depA == null ? a.arrA : a.depA;
      if (t >= ta && t < td) {
        return { phase: 'stand', km: a.km, at: a, prev: a, next: nextStop(s, i), delay: Math.round(((a.arrA || a.depA) - (a.arr || a.dep)) / MIN), speed: 0 };
      }
      const b = s[i + 1];
      if (!b) break;
      const tb = b.arrA == null ? b.depA : b.arrA;
      if (t >= td && t < tb) {
        const f = (t - td) / (tb - td);
        const km = a.km + (b.km - a.km) * f;
        const sch = (a.dep || a.arr) + ((b.arr || b.dep) - (a.dep || a.arr)) * f;
        const speed = (b.km - a.km) / ((tb - td) / 3600e3);
        return { phase: 'run', km, prev: prevStop(s, i), next: nextStop(s, i), delay: Math.round((t - sch) / MIN), speed: Math.round(speed) };
      }
    }
    return { phase: 'done', km: trip.route.total, delay: 0 };
  }
  function nextStop(s, i) { for (let j = i + 1; j < s.length; j++) if (s[j].stop) return s[j]; return null; }
  function prevStop(s, i) { for (let j = i; j >= 0; j--) if (s[j].stop) return s[j]; return null; }

  function position(trip, t) {
    const st = state(trip, t);
    const p = atKm(trip.route, st.km);
    return Object.assign(st, { lon: p[0], lat: p[1], ang: p[2] });
  }

  // поезда на карте: в пути, на промежуточной остановке, на посадке
  function active(t) {
    return trips.map((tr) => ({ trip: tr, st: position(tr, t) }))
      .filter((x) => x.st.phase === 'run' || x.st.phase === 'stand' || x.st.phase === 'board');
  }
  function counters(t) {
    const today = dayStart(t);
    const c = { run: 0, wait: 0, done: 0, late: 0 };
    trips.forEach((tr) => {
      const st = state(tr, t);
      if (st.phase === 'run' || st.phase === 'stand') { c.run++; if (st.delay >= 5) c.late++; }
      else if ((st.phase === 'wait' || st.phase === 'board') && tr.planned < today + 86400e3) c.wait++;
      else if (st.phase === 'done' && tr.stops[tr.stops.length - 1].arrA >= today) c.done++;
    });
    return c;
  }

  // ---------- описание рейса для карточки ----------
  function describe(trip, t) {
    const st = position(trip, t);
    const s = trip.stops, first = s[0], last = s[s.length - 1];
    const late = st.delay >= 5;
    const r = { st, phase: st.phase, late, delay: st.delay, progress: Math.min(1, st.km / trip.route.total), next: null };
    switch (st.phase) {
      case 'cancel':
        r.head = 'Рейс отменён';
        r.sub = 'Отправление было назначено на ' + fmtT(first.dep) + ', ' + fmtDay(first.dep);
        break;
      case 'wait':
        r.head = 'Отправится в ' + fmtT(first.depA);
        r.sub = first.name + ', через ' + fmtDur((first.depA - t) / MIN);
        break;
      case 'board':
        r.head = 'Посадка';
        r.sub = first.name + ', отправление в ' + fmtT(first.depA);
        break;
      case 'run':
        r.head = late ? 'Опаздывает на ' + fmtDur(st.delay) : 'Идёт по расписанию';
        r.sub = Math.round(st.km) + ' из ' + trip.route.total + ' км • ' + st.speed + ' км/ч';
        r.next = st.next;
        break;
      case 'stand':
        r.head = 'Стоит на станции ' + st.at.name;
        r.sub = 'Отправление в ' + fmtT(st.at.depA) + (late ? ' • опоздание ' + fmtDur(st.delay) : '');
        r.next = st.next;
        break;
      default:
        r.head = 'Прибыл в ' + last.name;
        r.sub = 'в ' + fmtT(last.arrA) + (st.delay >= 5 ? ' • опоздание ' + fmtDur(st.delay) : ' • по расписанию');
    }
    r.stops = s.filter((x) => x.stop).map((x) => ({
      x, name: x.name, km: x.km,
      arr: x.arr, dep: x.dep, arrA: x.arrA, depA: x.depA,
      passed: !trip.cancel && (x.depA == null ? x.arrA : x.depA) <= t,
      here: st.phase === 'stand' && st.at === x || st.phase === 'board' && x === first,
      delay: Math.round(((x.arrA == null ? x.depA : x.arrA) - (x.arr == null ? x.dep : x.arr)) / MIN),
    }));
    return r;
  }

  // ---------- табло станции ----------
  const STATUS = {
    ontime: 'По расписанию', late_dep: 'Задерживается', late_arr: 'Опаздывает', board: 'Посадка',
    departed: 'Отправился', arriving: 'Прибывает', arrived: 'Прибыл', cancel: 'Отменён', stand: 'На станции',
  };
  function board(sid, kind, t, opt) {
    opt = opt || {};
    const back = (opt.back || 40) * MIN, ahead = (opt.ahead || 20 * 60) * MIN;
    const rows = [];
    trips.forEach((tr) => {
      tr.stops.forEach((s, i) => {
        if (s.sid !== sid || !s.stop) return;
        const sched = kind === 'dep' ? s.dep : s.arr;
        if (sched == null) return;
        const fact = kind === 'dep' ? s.depA : s.arrA;
        // прибытие видно, пока поезд на станции, и ещё back после его ухода
        const end = kind === 'arr' && s.depA != null ? s.depA : fact;
        if (end < t - back && sched < t - back) return;
        if (sched > t + ahead) return;
        const delay = Math.round((fact - sched) / MIN);
        let code;
        if (tr.cancel) code = 'cancel';
        else if (kind === 'dep') {
          if (t >= fact) code = 'departed';
          else if ((s.arrA != null && t >= s.arrA) || (i === 0 && t >= fact - 30 * MIN)) code = 'board';
          else if (delay >= 5) code = 'late_dep';
          else code = 'ontime';
        } else {
          if (t >= fact) code = 'arrived';
          else if (fact - t <= 15 * MIN) code = 'arriving';
          else if (delay >= 5) code = 'late_arr';
          else code = 'ontime';
        }
        // участок поездки: у кольцевого маршрута - до разворота или после него
        const r = tr.route;
        let a = 0, b = tr.stops.length - 1;
        if (r.loop) { if (i < r.turn || (i === r.turn && kind === 'arr')) b = r.turn; else a = r.turn; }
        const seg = tr.stops.slice(a, b + 1).filter((x) => x.stop);
        const k = seg.indexOf(s);
        const via = kind === 'dep' ? seg.slice(k + 1, -1) : seg.slice(1, k);
        rows.push({
          trip: tr, stop: s, kind, sched, fact, delay: tr.cancel ? 0 : delay, code, text: STATUS[code],
          num: numAt(tr.route, i, kind),
          city: kind === 'dep' ? seg[seg.length - 1].name : seg[0].name,
          via: via.map((x) => x.name),
          past: code === 'departed' || code === 'arrived',
        });
      });
    });
    rows.sort((a, b) => a.sched - b.sched || a.num.localeCompare(b.num));
    return rows;
  }

  // станции с остановками для выбора на табло
  const boardStations = (function () {
    const cnt = {};
    routes.forEach((r) => r.st.forEach((s) => { if (s.stop) cnt[s.sid] = (cnt[s.sid] || 0) + 1; }));
    return Object.keys(cnt).map(Number).map((sid) => ({ sid, name: stName(sid), n: cnt[sid] }))
      .sort((a, b) => b.n - a.n || a.name.localeCompare(b.name));
  })();
  const stationByName = (n) => boardStations.find((s) => s.name === n);

  function findTrips(text, t) {
    text = (text || '').trim().toLowerCase();
    const list = trips.filter((tr) => {
      const st = state(tr, t);
      return st.phase !== 'done' || tr.stops[tr.stops.length - 1].arrA > t - 3 * 3600e3;
    }).filter((tr) => tr.planned < t + 86400e3);
    if (!text) return list;
    return list.filter((tr) => tr.route.nums.some((n) => n.startsWith(text)) || tr.name.toLowerCase().includes(text)
      || tr.stops.some((s) => s.stop && s.name.toLowerCase().includes(text)));
  }

  // рейс по номеру поезда: идущий сейчас, иначе ближайший
  function byNum(num, t) {
    const list = trips.filter((tr) => (tr.route.loop ? tr.route.nums : [tr.route.nums[0]]).includes(String(num)));
    const run = list.find((tr) => ['run', 'stand', 'board'].includes(state(tr, t).phase));
    if (run) return run;
    return list.filter((tr) => tr.planned > t).sort((a, b) => a.planned - b.planned)[0] || null;
  }

  // ---------- иконки статусов ----------
  const I = {
    ontime: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
    late_dep: '<svg viewBox="0 0 24 24"><path d="M12 3.5 2.5 20h19L12 3.5Z"/><path d="M12 10v4.5M12 17.5h.01"/></svg>',
    late_arr: '<svg viewBox="0 0 24 24"><path d="M12 3.5 2.5 20h19L12 3.5Z"/><path d="M12 10v4.5M12 17.5h.01"/></svg>',
    board: '<svg viewBox="0 0 24 24"><path d="M4 21V4h9v17M13 8h4l3 3v10M8 12h2"/></svg>',
    departed: '<svg viewBox="0 0 24 24"><path d="M4 12h14M13 6l6 6-6 6"/></svg>',
    arriving: '<svg viewBox="0 0 24 24"><path d="M20 12H6M11 6l-6 6 6 6"/></svg>',
    arrived: '<svg viewBox="0 0 24 24"><path d="M5 12l5 5 9-10"/></svg>',
    stand: '<svg viewBox="0 0 24 24"><rect x="6" y="5" width="4" height="14"/><rect x="14" y="5" width="4" height="14"/></svg>',
    cancel: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    tg: '<svg viewBox="0 0 24 24"><path d="M21.5 3.6 2.9 10.8c-1 .4-1 1.6 0 1.9l4.6 1.5 1.8 5.6c.3.8 1.3 1 1.9.4l2.6-2.5 4.9 3.6c.7.5 1.7.1 1.9-.8l3-15.4c.2-1-.8-1.8-2.1-1.5ZM9 14l9-7.5-7 8.6-.4 3.2L9 14Z"/></svg>',
    train: '<svg viewBox="0 0 24 24"><rect x="5" y="3" width="14" height="14" rx="3"/><path d="M5 11h14M9 21l-2-4M15 21l2-4M9 14h.01M15 14h.01"/></svg>',
    search: '<svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="6"/><path d="M20 20l-4.5-4.5"/></svg>',
    plus: '<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>',
    minus: '<svg viewBox="0 0 24 24"><path d="M5 12h14"/></svg>',
    fit: '<svg viewBox="0 0 24 24"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/></svg>',
    back: '<svg viewBox="0 0 24 24"><path d="M15 5l-7 7 7 7"/></svg>',
    close: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    gps: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3"/><circle cx="12" cy="12" r="7"/></svg>',
  };

  // ---------- карта (SVG, без внешних подложек) ----------
  const K = Math.cos(48 * Math.PI / 180) * 10;
  const P = (lon, lat) => [(lon - 66) * K, -(lat - 48) * 10];
  const NS = 'http://www.w3.org/2000/svg';
  const el = (n, a, p) => { const e = document.createElementNS(NS, n); for (const k in a) e.setAttribute(k, a[k]); if (p) p.appendChild(e); return e; };
  const pathOf = (pts) => pts.map((p, i) => (i ? 'L' : 'M') + p[0].toFixed(2) + ' ' + p[1].toFixed(2)).join('');

  function MapView(svg, opt) {
    opt = opt || {};
    const self = this;
    this.svg = svg;
    this.onSelect = opt.onSelect || (() => {});
    svg.setAttribute('preserveAspectRatio', 'xMidYMid meet');
    const gNet = el('g', { class: 'm-net' }, svg);
    const gRoute = el('g', { class: 'm-routes' }, svg);
    const gMajor = el('g', { class: 'm-major' }, svg);
    const gStops = el('g', { class: 'm-stops' }, svg);
    const gTrains = el('g', { class: 'm-trains' }, svg);
    // сеть
    let d = '';
    for (const l of GEO.net) {
      for (let i = 0; i < l.length; i += 2) { const p = P(l[i], l[i + 1]); d += (i ? 'L' : 'M') + p[0].toFixed(2) + ' ' + p[1].toFixed(2); }
    }
    el('path', { d, 'vector-effect': 'non-scaling-stroke' }, gNet);
    // маршруты рейсов слабой линией
    let rd = '';
    routes.forEach((r) => { if (!r.rev) rd += pathOf(r.line.map((p) => P(p[0], p[1]))); });
    el('path', { d: rd, class: 'm-all-routes', 'vector-effect': 'non-scaling-stroke' }, gRoute);
    const gSel = el('g', { class: 'm-sel' }, gRoute);

    this.vb = { x: -140, y: -85, w: 280, h: 170 };
    this.home = Object.assign({}, this.vb);
    this.items = [];
    this.selected = null;

    function apply() {
      const v = self.vb;
      svg.setAttribute('viewBox', v.x + ' ' + v.y + ' ' + v.w + ' ' + v.h);
      self.draw();
    }
    this.scale = function () {
      const r = svg.getBoundingClientRect();
      if (!r.width) return 0.3;
      return Math.max(self.vb.w / r.width, self.vb.h / r.height) * parseFloat(getComputedStyle(document.documentElement).fontSize);
    };
    this.draw = function () {
      const k = self.scale();
      // крупные станции
      gMajor.innerHTML = '';
      const z = self.vb.w;
      GEO.major.forEach(([sid, name, x, y]) => {
        const p = P(x, y);
        const g = el('g', { transform: 'translate(' + p[0] + ' ' + p[1] + ') scale(' + k + ')', class: 'm-city' + (z < 260 && !self.selected ? '' : ' far') }, gMajor);
        el('circle', { r: 0.22 }, g);
        const t = el('text', { x: 0.4, y: 0.25 }, g);
        t.textContent = name;
      });
      // остановки выбранного и выбранная станция
      gStops.innerHTML = '';
      if (self.station && !self.selected) {
        const p = P(...stXY(self.station));
        const g = el('g', { transform: 'translate(' + p[0] + ' ' + p[1] + ') scale(' + k + ')', class: 'm-stop m-station' }, gStops);
        el('circle', { r: 0.55 }, g);
        const t = el('text', { x: 0.8, y: -0.5 }, g);
        t.textContent = stName(self.station);
      }
      if (self.selected) {
        self.selected.stops.filter((s) => s.stop && s.sid !== self.mine).forEach((s) => {
          const p = P(...stXY(s.sid));
          const g = el('g', { transform: 'translate(' + p[0] + ' ' + p[1] + ') scale(' + k + ')', class: 'm-stop' }, gStops);
          el('circle', { r: 0.3 }, g);
          const t = el('text', { x: 0.5, y: -0.35 }, g);
          t.textContent = s.name;
        });
      }
      // станция пользователя
      if (self.mine) {
        const p = P(...stXY(self.mine));
        const g = el('g', { transform: 'translate(' + p[0] + ' ' + p[1] + ') scale(' + k + ')', class: 'm-mine' }, gStops);
        el('circle', { r: 0.75, class: 'halo' }, g);
        el('circle', { r: 0.42 }, g);
        // у правого края подпись слева от точки
        const right = p[0] > self.vb.x + self.vb.w * 0.72;
        const t = el('text', right ? { x: -1, y: 0.3, 'text-anchor': 'end' } : { x: 1, y: 0.3 }, g);
        t.textContent = stName(self.mine);
      }
      // поезда; в режиме only - только выбранный
      gTrains.innerHTML = '';
      let list = self.items.slice().sort((a, b) => (a.trip === self.selected) - (b.trip === self.selected));
      if (opt.only && self.selected) {
        const st = position(self.selected, self.selT);
        list = st.phase === 'cancel' ? [] : [{ trip: self.selected, st }];
      }
      list.forEach(({ trip, st }) => {
        const p = P(st.lon, st.lat);
        const sel = trip === self.selected;
        const late = st.delay >= 5;
        const cls = 'm-train' + (sel ? ' sel' : '') + ((z > 120 || self.selected) && !sel ? ' far' : '') + (late ? ' late' : '') + (st.phase === 'stand' || st.phase === 'board' ? ' stand' : '') + (self.selected && !sel ? ' dim' : '');
        const g = el('g', { transform: 'translate(' + p[0] + ' ' + p[1] + ') scale(' + k + ')', class: cls }, gTrains);
        if (sel) el('circle', { r: 1.1, class: 'pulse' }, g);
        const label = numAt(trip.route, trip.stops.indexOf(st.next || st.at || trip.stops[0]), 'dep');
        const w = 0.55 + label.length * 0.48;
        const arr = el('g', { transform: 'rotate(' + (-st.ang * 180 / Math.PI) + ')' }, g);
        if (st.phase === 'run') el('path', { d: 'M0.58 -0.3 L1 0 L0.58 0.3Z', class: 'dir' }, arr);
        el('circle', { r: 0.46, class: 'dot' }, g);
        el('title', {}, g).textContent = label + ' ' + trip.name + (late ? ', опоздание ' + fmtDur(st.delay) : '');
        const lg = el('g', { class: 'lab', transform: 'translate(0.7 -0.55)' }, g);
        el('rect', { x: 0, y: 0, width: w, height: 1.1, rx: 0.3 }, lg);
        const tx = el('text', { x: w / 2, y: 0.8 }, lg);
        tx.textContent = label;
        g.addEventListener('click', (e) => { e.stopPropagation(); self.onSelect(trip); });
      });
    };
    this.setTrains = function (items) { self.items = items; self.draw(); };
    this.setStation = function (sid) { self.station = sid; self.draw(); };
    this.setMine = function (sid) { self.mine = sid; self.draw(); };
    this.select = function (trip, t) {
      self.selected = trip;
      self.selT = t;
      gSel.innerHTML = '';
      if (trip) {
        const st = position(trip, t);
        const all = trip.route.line.map((p) => P(p[0], p[1]));
        el('path', { d: pathOf(all), class: 'm-sel-all', 'vector-effect': 'non-scaling-stroke' }, gSel);
        const done = trip.route.line.filter((p) => p[2] <= st.km).map((p) => P(p[0], p[1]));
        if (st.km > 0) { done.push(P(st.lon, st.lat)); el('path', { d: pathOf(done), class: 'm-sel-done', 'vector-effect': 'non-scaling-stroke' }, gSel); }
      }
      self.draw();
    };
    // вписать участок маршрута между километрами
    this.fitKm = function (trip, km0, km1, padF) {
      self.fitFn = () => self.fitKm(trip, km0, km1, padF);
      const a = Math.min(km0, km1), b = Math.max(km0, km1);
      const pts = trip.route.line.filter((p) => p[2] >= a && p[2] <= b).map((p) => P(p[0], p[1]));
      [a, b].forEach((km) => { const q = atKm(trip.route, km); pts.push(P(q[0], q[1])); });
      self.fit(pts, padF == null ? 0.25 : padF);
    };
    this.fitTrip = function (trip) {
      self.fitFn = () => self.fitTrip(trip);
      const pts = trip.route.line.map((p) => P(p[0], p[1]));
      self.fit(pts, 0.18);
    };
    this.fit = function (pts, padF) {
      let x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9;
      pts.forEach(([x, y]) => { x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); });
      // часть карты слева может быть закрыта панелью: вписываем в оставшуюся часть
      const r = svg.getBoundingClientRect();
      if (!r.width || !r.height) { self.fitted = false; return; }
      const pd = Object.assign({ l: 0, t: 0, b: 0 }, opt.pad ? opt.pad() : {});
      const uw = Math.max(r.width - pd.l, r.width * 0.3), uh = Math.max(r.height - pd.t - pd.b, r.height * 0.25);
      const ar = uw / uh;
      let w = (x1 - x0) * (1 + 2 * padF) || 20, h = (y1 - y0) * (1 + 2 * padF) || 20;
      if (w / h < ar) w = h * ar; else h = w / ar;
      w = Math.max(w, 25); h = Math.max(h, 25 / ar);
      const s = w / uw;
      self.vb = { x: (x0 + x1) / 2 - w / 2 - pd.l * s, y: (y0 + y1) / 2 - h / 2 - pd.t * s, w: r.width * s, h: r.height * s };
      apply();
    };
    // вся сеть рейсов; отдалить можно до всей страны
    const allPts = [];
    routes.forEach((r) => { if (!r.rev) r.line.forEach((p) => allPts.push(P(p[0], p[1]))); });
    this.fitAll = function () {
      self.fitFn = self.fitAll;
      self.home = { x: -140, y: -85, w: 280, h: 170 };
      self.fit(allPts, 0.06);
    };
    this.zoomBy = function (f, cx, cy) {
      const v = self.vb;
      if (cx == null) { cx = v.x + v.w / 2; cy = v.y + v.h / 2; }
      const nw = Math.min(Math.max(v.w * f, 8), self.home.w * 1.3);
      const ff = nw / v.w;
      self.vb = { x: cx - (cx - v.x) * ff, y: cy - (cy - v.y) * ff, w: v.w * ff, h: v.h * ff };
      apply();
    };
    // перемещение и масштаб мышью и пальцами
    const ptrs = new Map();
    let last = null, moved = 0;
    const toVB = (cx, cy) => {
      const r = svg.getBoundingClientRect(), v = self.vb;
      const s = Math.max(v.w / r.width, v.h / r.height);
      const ox = (r.width - v.w / s) / 2, oy = (r.height - v.h / s) / 2;
      return [v.x + (cx - r.left - ox) * s, v.y + (cy - r.top - oy) * s, s];
    };
    svg.addEventListener('pointerdown', (e) => {
      ptrs.set(e.pointerId, [e.clientX, e.clientY]);
      last = null; moved = 0;
    });
    svg.addEventListener('pointermove', (e) => {
      if (!ptrs.has(e.pointerId)) return;
      const prev = ptrs.get(e.pointerId);
      ptrs.set(e.pointerId, [e.clientX, e.clientY]);
      if (ptrs.size === 1) {
        const dx = e.clientX - prev[0], dy = e.clientY - prev[1];
        moved += Math.abs(dx) + Math.abs(dy);
        if (moved > 4) svg.setPointerCapture(e.pointerId);
        const s = toVB(0, 0)[2];
        self.vb.x -= dx * s; self.vb.y -= dy * s;
        svg.setAttribute('viewBox', self.vb.x + ' ' + self.vb.y + ' ' + self.vb.w + ' ' + self.vb.h);
      } else if (ptrs.size === 2) {
        const [a, b] = [...ptrs.values()];
        const dist = Math.hypot(a[0] - b[0], a[1] - b[1]);
        const c = toVB((a[0] + b[0]) / 2, (a[1] + b[1]) / 2);
        if (last) self.zoomBy(last / dist, c[0], c[1]);
        last = dist; moved = 99;
      }
    });
    const up = (e) => { ptrs.delete(e.pointerId); last = null; if (ptrs.size === 0) self.draw(); };
    svg.addEventListener('pointerup', up);
    svg.addEventListener('pointercancel', up);
    svg.addEventListener('wheel', (e) => {
      e.preventDefault();
      const c = toVB(e.clientX, e.clientY);
      self.zoomBy(e.deltaY > 0 ? 1.18 : 1 / 1.18, c[0], c[1]);
    }, { passive: false });
    svg.addEventListener('click', () => { if (moved < 5 && opt.onEmpty) opt.onEmpty(); });
    // первое вписывание - когда у карты появился размер
    new ResizeObserver(() => {
      const r = svg.getBoundingClientRect();
      if (!r.width || !r.height) return;
      if (!self.fitted) { self.fitted = true; (self.fitFn || self.fitAll)(); } else apply();
    }).observe(svg);
  }

  // ---------- полоса состава ----------
  function wagonsHtml(trip, opt) {
    opt = opt || {};
    const w = trip.train.wagons;
    const groups = [];
    w.forEach((x) => {
      const g = groups[groups.length - 1];
      if (g && g.type === x.type) g.to = x.num; else groups.push({ type: x.type, text: x.text, from: x.num, to: x.num });
    });
    const strip = '<div class="wg-strip">' + '<span class="wg-loco"></span>' + w.map((x) => '<span class="wg wg-' + x.type + '" title="Вагон ' + x.num + ' • ' + x.text + ' • № ' + x.number + '"><b>' + x.num + '</b><i>' + x.short + '</i></span>').join('') + '</div>';
    const legend = '<div class="wg-legend">' + groups.map((g) => '<span><i class="wg-dot wg-' + g.type + '"></i>' + (g.from === g.to ? g.from : g.from + '–' + g.to) + ' ' + g.text + '</span>').join('') + '</div>';
    return strip + (opt.legend === false ? '' : legend);
  }

  // ---------- окно Telegram (макет) ----------
  function telegramSheet(trip, stopName, theme) {
    const old = document.getElementById('tg-sheet');
    if (old) old.remove();
    const stops = trip.stops.filter((s) => s.stop);
    const box = document.createElement('div');
    box.id = 'tg-sheet';
    box.className = 'tg-wrap ' + (theme || '');
    box.innerHTML =
      '<div class="tg-back"></div><div class="tg-sheet">' +
      '<div class="tg-grip"></div>' +
      '<div class="tg-head"><span class="tg-ic">' + I.tg + '</span><div><b>Уведомления о поезде ' + trip.num + '</b><small>' + trip.name + ', ' + fmtDay(trip.planned) + '</small></div></div>' +
      '<div class="tg-field"><span>Моя станция</span><select>' + stops.map((s) => '<option' + (s.name === stopName ? ' selected' : '') + '>' + s.name + '</option>').join('') + '</select></div>' +
      '<label class="tg-opt"><input type="checkbox" checked disabled><span>Отмена рейса — всегда</span></label>' +
      '<label class="tg-opt"><input type="checkbox" checked><span>Задержка больше 10 минут и её изменение</span></label>' +
      '<label class="tg-opt"><input type="checkbox" checked><span>Поезд подходит к моей станции: за 30 минут</span></label>' +
      '<label class="tg-opt"><input type="checkbox"><span>Поезд отправился с начальной станции</span></label>' +
      '<button class="tg-go">' + I.tg + 'Открыть Telegram</button>' +
      '<p class="tg-note">Откроется чат-бот табло с готовой подпиской. Отписка - командой /stop или кнопкой в сообщении. В макете переход не выполняется.</p>' +
      '</div>';
    (document.querySelector('.device') || document.body).appendChild(box);
    requestAnimationFrame(() => box.classList.add('open'));
    const close = () => { box.classList.remove('open'); setTimeout(() => box.remove(), 250); };
    box.querySelector('.tg-back').onclick = close;
    box.querySelector('.tg-go').onclick = () => {
      box.querySelector('.tg-go').innerHTML = I.arrived + 'Подписка оформлена';
      box.querySelector('.tg-go').classList.add('ok');
      setTimeout(close, 1200);
    };
  }

  return {
    MIN, now, fmtT, fmtTS, fmtDate, fmtDay, fmtDelay, fmtDur, hourOf, dayStart,
    routes, trips, state, position, describe, active, counters, board, boardStations, stationByName, findTrips, numAt, byNum,
    STATUS, I, MapView, wagonsHtml, telegramSheet, stName,
  };
})();
