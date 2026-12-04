/*
 * Ответ на вопросы пассажира и встречающего о своём поезде:
 *  1) когда поезд прибудет на мою станцию (отправится с неё) на самом деле;
 *  2) не отменён ли рейс, что изменилось;
 *  3) где поезд сейчас и сколько ему до моей станции;
 *  4) уведомления в Telegram.
 * Общее для всех макетов. Разметку страницы задают сами страницы.
 */
'use strict';

const U = (function () {
  const MIN = TT.MIN;

  // ---------- расчёт ----------
  // si - индекс остановки в trip.stops
  function answer(trip, si, t) {
    const s = trip.stops[si];
    const first = si === 0;
    const last = si === trip.stops.length - 1;
    const sched = first ? s.dep : s.arr;
    const fact = first ? s.depA : s.arrA;
    const st = TT.position(trip, t);
    const r = { trip, s, si, first, last, sched, st, phase: st.phase, name: s.name };
    if (trip.cancel) { r.state = 'cancel'; r.delay = 0; return r; }
    if (!first && !last && s.arrA <= t && t < s.depA) {
      r.state = 'here'; r.eta = s.arrA; r.dep = s.depA; r.delay = Math.round((s.arrA - s.arr) / MIN);
    } else if (fact <= t) {
      r.state = 'passed'; r.eta = fact; r.delay = Math.round((fact - sched) / MIN);
    } else {
      // прогноз: расписание плюс отставание сейчас; до отправления - расписание
      const cur = st.phase === 'run' || st.phase === 'stand' ? Math.max(0, st.delay) : 0;
      r.eta = sched + cur * MIN;
      r.delay = cur;
      r.state = st.phase === 'wait' ? 'wait' : st.phase === 'board' ? 'board' : 'run';
    }
    r.left = (r.eta - t) / MIN;
    r.dist = Math.max(0, Math.round(s.km - st.km));
    r.late = r.delay >= 5;
    return r;
  }

  // события рейса: отправления с пройденных станций и рост опоздания
  function events(trip, t) {
    const ev = [];
    if (trip.cancel) {
      ev.push({ t: trip.planned - 3 * 3600e3, kind: 'cancel', text: 'Рейс отменён', sub: 'Отправление было назначено на ' + TT.fmtT(trip.planned) + ', ' + TT.fmtDay(trip.planned) });
      return ev;
    }
    let prev = 0;
    trip.stops.forEach((s, i) => {
      if (!s.stop) return;
      const last = i === trip.stops.length - 1;
      const tm = last ? s.arrA : s.depA, sch = last ? s.arr : s.dep;
      if (tm > t) return;
      const d = Math.round((tm - sch) / MIN);
      const verb = i === 0 ? 'Отправился из ' : last ? 'Прибыл в ' : 'Проехал ';
      let sub = d >= 5 ? 'опоздание ' + TT.fmtDur(d) : 'по расписанию';
      let kind = d >= 5 ? 'late' : 'ok';
      if (d - prev >= 5 && i > 0) { sub = prev >= 5 ? 'опоздание выросло: ' + TT.fmtDur(prev) + ' → ' + TT.fmtDur(d) : 'появилось опоздание ' + TT.fmtDur(d); kind = 'worse'; }
      if (prev - d >= 5) { sub = 'опоздание сократилось: ' + TT.fmtDur(prev) + ' → ' + TT.fmtDur(Math.max(d, 0)); kind = 'better'; }
      ev.push({ t: tm, kind, text: verb + s.name, sub });
      prev = d;
    });
    return ev.reverse();
  }

  // ---------- поиск ----------
  function search(text, t) {
    text = (text || '').trim();
    if (!text) return { kind: 'empty' };
    const fresh = (tr) => tr.stops[tr.stops.length - 1].arrA > t - 6 * 3600e3 && tr.planned < t + 36 * 3600e3;
    if (/^\d+$/.test(text)) {
      const nums = (tr) => tr.route.loop ? tr.route.nums : [tr.route.nums[0]];
      const exact = TT.trips.filter((tr) => nums(tr).includes(text) && fresh(tr));
      const more = TT.trips.filter((tr) => !nums(tr).includes(text) && nums(tr).some((n) => n.startsWith(text)) && fresh(tr));
      const sort = (a, b) => a.planned - b.planned;
      return { kind: 'num', list: exact.sort(sort).concat(more.sort(sort)).slice(0, 12) };
    }
    const low = text.toLowerCase();
    const sts = TT.boardStations.filter((s) => s.name.toLowerCase().includes(low)).slice(0, 3);
    const groups = sts.map((s) => {
      const rows = [];
      TT.trips.forEach((tr) => tr.stops.forEach((x, i) => {
        if (x.sid !== s.sid || !x.stop) return;
        const tm = i === 0 ? x.dep : x.arr;
        if (tm < t - 2 * 3600e3 || tm > t + 24 * 3600e3) return;
        rows.push({ trip: tr, si: i, tm });
      }));
      rows.sort((a, b) => a.tm - b.tm);
      return { st: s, rows };
    });
    return { kind: 'station', groups };
  }
  function defaultStop(trip) { return trip.stops.length - 1; }

  // ---------- разметка ----------
  function chip(a) {
    if (a.state === 'cancel') return '<span class="chip cancel">Отменён</span>';
    if (a.state === 'passed') return '<span class="chip past">' + (a.first ? 'Отправился' : 'Прибыл') + (a.late ? ' ' + TT.fmtDelay(a.delay) : '') + '</span>';
    if (a.state === 'here') return '<span class="chip board">На станции</span>';
    if (a.late) return '<span class="chip late">' + TT.fmtDelay(a.delay) + '</span>';
    return '<span class="chip">По расписанию</span>';
  }
  const route = (tr) => tr.route.loop ? tr.name : tr.from + ' → ' + tr.to;

  function searchHtml(res, t) {
    if (res.kind === 'empty') return '';
    if (res.kind === 'num') {
      if (!res.list.length) return '<div class="sr-empty">Поезд с таким номером в ближайшие сутки не найден</div>';
      return res.list.map((tr) => {
        const si = defaultStop(tr), a = answer(tr, si, t);
        return '<button class="sr" data-id="' + tr.id + '" data-si="' + si + '"><span class="nb num">' + tr.num + '</span><span class="sr-m"><b>' + route(tr) + '</b><small>отправление ' + TT.fmtDay(tr.planned) + ' в ' + TT.fmtT(tr.planned) + ' • прибытие ' + TT.fmtT(tr.stops[si].arr) + '</small></span>' + chip(a) + '</button>';
      }).join('');
    }
    if (!res.groups.length) return '<div class="sr-empty">Станция не найдена</div>';
    return res.groups.map((g) => '<div class="sr-h">Поезда через ' + g.st.name + ', ближайшие сутки</div>' + (g.rows.length ? g.rows.map((r) => {
      const a = answer(r.trip, r.si, t);
      return '<button class="sr" data-id="' + r.trip.id + '" data-si="' + r.si + '"><span class="sr-t num">' + TT.fmtT(r.tm) + '</span><span class="sr-m"><b><span class="nb num">' + r.trip.num + '</span> ' + route(r.trip) + '</b><small>' + (r.si === 0 ? 'отправление' : 'прибытие') + (TT.dayStart(r.tm) !== TT.dayStart(t) ? ', ' + TT.fmtDay(r.tm) : '') + '</small></span>' + chip(a) + '</button>';
    }).join('') : '<div class="sr-empty">Поездов нет</div>')).join('');
  }
  function bindSearch(box, onPick) {
    box.querySelectorAll('.sr').forEach((b) => b.onclick = () => onPick(TT.trips.find((x) => x.id === +b.dataset.id), +b.dataset.si));
  }
  const EXAMPLES = ['1', '77', '655', 'Караганда', 'Шу', 'Семей'];
  function examplesHtml() {
    return '<div class="ex">Например: ' + EXAMPLES.map((e) => '<button data-ex="' + e + '">' + e + '</button>').join('') + '</div>';
  }

  // выбор своей станции
  function stopSelect(trip, si) {
    return '<select class="mystop">' + trip.stops.map((s, i) => s.stop ? '<option value="' + i + '"' + (i === si ? ' selected' : '') + '>' + s.name + (i === 0 ? ' (отправление)' : '') + '</option>' : '').join('') + '</select>';
  }

  // 1. когда
  // mode: wait - жду поезд на станции (встречаю, сажусь); ride - я в поезде, станция - куда еду
  function heroHtml(a, t, mode, ev) {
    const tr = a.trip;
    const chg = changeHtml(a, ev || events(tr, t));
    if (a.state === 'cancel') {
      return '<div class="hero cancel"><div class="h-main"><div class="h-l">Рейс отменён</div><div class="h-row"><span class="h-t num">' + TT.fmtT(a.sched) + '</span></div><div class="h-s">Поезд № ' + tr.num + ' не пойдёт. По расписанию ' + (a.first ? 'отправление из ' : 'прибытие в ') + a.name + ' — ' + TT.fmtT(a.sched) + ', ' + TT.fmtDay(a.sched) + '.</div></div>' + chg + '</div>';
    }
    let label, time, sub = '', cd = '';
    if (mode === 'ride' && a.state !== 'passed') {
      label = 'Приедем в ' + a.name;
      time = TT.fmtT(a.eta);
      cd = a.left > 0 ? 'через ' + TT.fmtDur(a.left) : '';
      const nx = a.st.next;
      if (nx && nx !== a.s && (a.st.phase === 'run' || a.st.phase === 'stand')) sub = 'Следующая остановка — ' + nx.name + ', ' + TT.fmtT(nx.arr + Math.max(0, a.delay) * TT.MIN) + '.';
      if (a.st.phase === 'stand' && a.st.at !== a.s) sub = 'Стоим в ' + a.st.at.name + ' до ' + TT.fmtT(a.st.at.depA) + '.';
      if (a.state === 'here') { label = 'Приехали: ' + a.name; cd = 'стоянка до ' + TT.fmtT(a.dep); }
    } else if (mode === 'ride') {
      label = 'Приехали в ' + a.name;
      time = TT.fmtT(a.eta);
      cd = TT.fmtDur((t - a.eta) / TT.MIN) + ' назад';
    } else if (a.state === 'here') {
      label = 'Поезд стоит в ' + a.name + ', отправится в';
      time = TT.fmtT(a.dep);
      cd = 'через ' + TT.fmtDur((a.dep - t) / TT.MIN);
    } else if (a.state === 'passed') {
      label = (a.first ? 'Отправился из ' : 'Прибыл в ') + a.name;
      time = TT.fmtT(a.eta);
      cd = TT.fmtDur((t - a.eta) / TT.MIN) + ' назад';
    } else {
      label = (a.first ? 'Отправится из ' : 'Прибудет в ') + a.name;
      time = TT.fmtT(a.eta);
      cd = 'через ' + TT.fmtDur(a.left);
    }
    const day = TT.dayStart(a.eta) !== TT.dayStart(t) ? '<span class="h-day">' + TT.fmtDay(a.eta) + '</span>' : '';
    const delay = a.late ? '<span class="h-d late">' + TT.fmtDelay(a.delay) + '</span><span class="h-was">по расписанию ' + TT.fmtT(a.sched) + '</span>' : '<span class="h-d ok">по расписанию</span>';
    if (mode !== 'ride') {
      if (a.state === 'wait' || a.state === 'board') sub = 'Поезд ещё не отправился из ' + tr.from + ' (' + TT.fmtT(tr.stops[0].dep) + ').';
      if (!a.first && !a.last && a.state !== 'passed' && a.state !== 'here') sub += (sub ? ' ' : '') + 'Стоянка ' + Math.round((a.s.dep - a.s.arr) / TT.MIN) + ' мин.';
    }
    return '<div class="hero' + (a.late ? ' late' : '') + (a.state === 'passed' ? ' passed' : '') + '"><div class="h-main"><div class="h-l">' + label + '</div>' +
      '<div class="h-row"><span class="h-t num">' + time + '</span>' + day + '<span class="h-cd">' + cd + '</span></div>' +
      '<div class="h-dl">' + delay + '</div>' + (sub ? '<div class="h-s">' + sub + '</div>' : '') + '</div>' + chg + '</div>';
  }

  // 2. что изменилось: одна строка
  function changeHtml(a, ev) {
    if (a.state === 'cancel') return '<div class="chg cancel"><b>Отменён</b><span>Рейс не состоится</span></div>';
    const worse = ev.find((e) => e.kind === 'worse');
    if (a.late) return '<div class="chg late"><b>Опаздывает на ' + TT.fmtDur(a.delay) + '</b><span>' + (worse ? worse.text + ': ' + worse.sub : 'Опоздание держится с отправления') + '</span></div>';
    if (a.state === 'wait' || a.state === 'board') return '<div class="chg"><b>Без изменений</b><span>Рейс не отменён, отправление по расписанию</span></div>';
    return '<div class="chg"><b>Без изменений</b><span>Рейс не отменён, идёт по расписанию</span></div>';
  }

  // 3. где поезд: полоса от последней пройденной станции до моей
  function stripHtml(a, t) {
    const tr = a.trip, st = a.st, my = a.s;
    if (a.state === 'cancel') return '';
    const stops = tr.stops.filter((s) => s.stop);
    let from;
    if (st.phase === 'wait' || st.phase === 'board') from = stops[0];
    else from = stops.filter((s) => s.km <= st.km).pop() || stops[0];
    if (my.km < from.km || a.state === 'passed') {
      return '<div class="where"><div class="w-t">Поезд уже проехал ' + my.name + '</div><div class="w-s">' + (st.phase === 'done' ? 'Рейс завершён: ' + tr.to + ', ' + TT.fmtT(tr.stops[tr.stops.length - 1].arrA) : 'Сейчас: ' + Math.round(st.km) + ' км маршрута, ' + st.speed + ' км/ч') + '</div></div>';
    }
    const seg = stops.filter((s) => s.km >= from.km && s.km <= my.km);
    const span = (my.km - from.km) || 1;
    const pos = Math.min(1, Math.max(0, (st.km - from.km) / span));
    let head;
    if (a.state === 'here') head = 'Поезд на станции ' + my.name;
    else if (st.phase === 'wait') head = 'Поезд ещё в ' + from.name + ', отправление в ' + TT.fmtT(from.dep);
    else if (st.phase === 'board') head = 'Идёт посадка в ' + from.name;
    else if (st.phase === 'stand') head = 'Стоит в ' + st.at.name + ' до ' + TT.fmtT(st.at.depA);
    else head = 'Едет: ' + st.speed + ' км/ч';
    const left = a.state === 'here' ? '' : 'до ' + my.name + ' <b class="num">' + a.dist + ' км</b>' + (a.left > 0 ? ' • ≈ ' + TT.fmtDur(a.left) : '');
    const ticks = seg.map((s) => {
      const f = (s.km - from.km) / span;
      const cls = s === my ? ' my' : s.km <= st.km ? ' done' : '';
      return '<span class="w-st' + cls + '" style="left:' + (f * 100) + '%"><i></i><em>' + s.name + '</em></span>';
    }).join('');
    const gps = tr.gps && (st.phase === 'run' || st.phase === 'stand') ? '<div class="w-gps">' + TT.I.gps + 'по GPS поезда, ' + (5 + (Math.floor(t / 1000) % 25)) + ' с назад</div>' : '';
    return '<div class="where"><div class="w-t">' + head + '</div><div class="w-s">' + left + '</div>' +
      '<div class="w-line"><div class="w-rail"><i style="width:' + (pos * 100) + '%"></i></div>' + ticks +
      (st.phase !== 'wait' ? '<span class="w-train' + (a.late ? ' late' : '') + '" style="left:' + (pos * 100) + '%">' + TT.I.train + '</span>' : '') + '</div>' + gps + '</div>';
  }

  // остановки рейса, своя станция выделена
  function stopsHtml(a, t) {
    const tr = a.trip, d = TT.describe(tr, t);
    let html = '<div class="tl">';
    d.stops.forEach((s, i) => {
      const first = i === 0, last = i === d.stops.length - 1;
      const idx = tr.stops.indexOf(s.x);
      const mine = idx === a.si;
      let tm, sch;
      if (first) { sch = s.dep; tm = s.passed ? s.depA : s.dep + Math.max(0, a.st.phase === 'run' || a.st.phase === 'stand' ? a.st.delay : 0) * MIN; }
      else { sch = s.arr; tm = (s.arrA <= t) ? s.arrA : s.arr + Math.max(0, a.st.phase === 'run' || a.st.phase === 'stand' ? a.st.delay : 0) * MIN; }
      if (tr.cancel) tm = sch;
      const late = tm - sch >= 5 * MIN;
      const isCur = d.phase === 'run' && d.stops[i + 1] && d.stops[i + 1].x === d.next;
      const info = first ? 'отправление' : last ? 'прибытие' : 'стоянка ' + Math.round((s.dep - s.arr) / MIN) + ' мин';
      html += '<div class="tl-s' + (s.passed ? ' passed' : '') + (isCur ? ' cur' : '') + (mine ? ' mine' : '') + '" data-si="' + idx + '"><div class="t num' + (late ? ' late' : '') + '">' + TT.fmtT(tm) + (late ? '<s>' + TT.fmtT(sch) + '</s>' : '') + '</div><div class="r"><i></i></div><div class="n"><b>' + s.name + (mine ? ' <span class="me">моя станция</span>' : '') + '</b><small>' + info + '</small></div><div class="k num">' + s.km + ' км</div></div>';
      if (isCur) html += '<div class="tl-s now' + (d.late ? ' late' : '') + '"><div class="t"></div><div class="r"><i>' + TT.I.train + '</i></div><div class="n">Поезд здесь • ' + d.st.speed + ' км/ч</div><div class="k num">' + Math.round(d.st.km) + ' км</div></div>';
    });
    return html + '</div>';
  }

  function eventsHtml(ev, t) {
    if (!ev.length) return '<div class="ev-empty">Поезд ещё не отправился — событий пока нет</div>';
    return '<div class="ev">' + ev.map((e) => '<div class="ev-i ' + e.kind + '"><span class="num">' + TT.fmtT(e.t) + (TT.dayStart(e.t) !== TT.dayStart(t) ? '<small>' + TT.fmtDay(e.t) + '</small>' : '') + '</span><div><b>' + e.text + '</b><small>' + e.sub + '</small></div></div>').join('') + '</div>';
  }

  // состояние в адресе: ?train=&st=
  function fromUrl(t) {
    const q = new URLSearchParams(location.search);
    if (!q.get('train')) return null;
    const tr = TT.byNum(q.get('train'), t);
    if (!tr) return null;
    let si = defaultStop(tr);
    if (q.get('st')) {
      const i = tr.stops.findIndex((s) => s.stop && s.name === q.get('st'));
      if (i >= 0) si = i;
    }
    return { trip: tr, si };
  }

  return { answer, events, search, searchHtml, bindSearch, examplesHtml, stopSelect, heroHtml, changeHtml, stripHtml, stopsHtml, eventsHtml, route, chip, fromUrl, defaultStop };
})();
