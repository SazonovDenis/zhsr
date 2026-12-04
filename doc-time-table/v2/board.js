/*
 * Версия 2: табло станции — точка входа. Строка табло отвечает на вопросы 1 и 2:
 * когда поезд будет на станции на самом деле и что изменилось. Время и направление - крупно, статус справа, где поезд - мелко.
 * Нажатие на строку открывает карточку поезда для этой станции (режимы «Жду поезд» и «Я в поезде»).
 */
'use strict';

const BD = (function () {
  const MIN = TT.MIN;

  // строки табло с ответом для каждой
  function rows(sid, kind, t) {
    // ушедшие и прибывшие - только последние 10 минут: табло о том, что ещё будет
    return TT.board(sid, kind, t, { back: 10 }).map((r) => {
      const si = r.trip.stops.indexOf(r.stop);
      const a = U.answer(r.trip, si, t, kind);
      return Object.assign(r, { si, a });
    });
  }

  // время: у опаздывающего - расписание зачёркнуто, под ним новое время того же размера
  function timeHtml(r) {
    const a = r.a;
    if (a.state === 'cancel') return '<b class="num">' + TT.fmtT(r.sched) + '</b>';
    if (a.late) return '<b class="num was">' + TT.fmtT(r.sched) + '</b><b class="num">' + TT.fmtT(a.eta) + '</b>';
    return '<b class="num">' + TT.fmtT(a.eta) + '</b>';
  }

  // части статуса строки:
  //  word - состояние рейса: Вовремя, позже на N мин, Отменён, Отправился;
  //  badge - плашка события на станции: Посадка - яркая; Прибыл (прибывший поезд, поданный состав) - спокойная;
  //  when - какое событие и через сколько
  function statusParts(r, t) {
    const a = r.a;
    let word;
    if (a.state === 'cancel') word = '<span class="cg cancel">Отменён</span>';
    else if (a.state === 'passed' && a.useDep) word = '<span class="cg past">Отправился</span>';
    else if (a.late) word = '<span class="cg late">' + TT.fmtDelay(a.delay) + '</span>';
    else word = '<span class="cg ok">Вовремя</span>';
    let badge = '';
    if ((a.state === 'here' && a.useDep) || (a.first && a.st.phase === 'board')) badge = '<span class="cg brd">Посадка</span>';
    else if (!a.useDep && a.state === 'passed' && a.left0) badge = '<span class="cg gone">Покинул станцию</span>';
    else if (!a.useDep && (a.state === 'here' || a.state === 'passed')) badge = '<span class="cg arr">Прибыл</span>';
    else if (r.trip.placed && a.first && a.state !== 'cancel') badge = '<span class="cg arr">Прибыл</span>';
    // «когда» из двух частей: что (посадка, отправление, прибытие) и когда (через 12 мин) - на телефоне это две строки
    const after = (ms) => 'через ' + TT.fmtDur(Math.max(1, Math.round(ms / MIN)));
    let w1 = '', w2 = '';
    if (a.state === 'cancel') w2 = '';
    else if (a.state === 'passed') w2 = TT.fmtDur(Math.max(1, Math.round((t - (a.left0 ? a.s.depA : a.eta)) / MIN))) + ' назад';
    else if (a.state === 'here') { if (a.useDep) { w1 = 'отправление'; w2 = after(a.dep - t); } else { w1 = 'стоянка'; w2 = 'до ' + TT.fmtT(a.dep); } }
    else if (a.useDep && a.first) {
      const boardAt = a.eta - 30 * MIN;
      if (t >= boardAt) { w1 = 'отправление'; w2 = after(a.eta - t); }
      else if (boardAt - t <= 15 * MIN) { w1 = 'посадка'; w2 = 'ожидается'; }
      else { w1 = 'посадка'; w2 = after(boardAt - t); }
    } else if (a.useDep) { w1 = 'посадка'; w2 = after(a.s.arr + a.delay * MIN - t); }
    else { w1 = 'прибытие'; w2 = after(a.eta - t); }
    // одной строкой (десктоп): вторая часть не разрывается
    const when = (w1 ? w1 + ' ' : '') + (w2 ? '<span class="nw">' + w2 + '</span>' : '');
    return { word, badge, when, w1, w2 };
  }

  // статус справа (десктоп): плашка события или состояние, под ним - когда
  function statusHtml(r, t) {
    const p = statusParts(r, t);
    return (p.badge || p.word) + (p.when ? '<small class="cd">' + p.when + '</small>' : '');
  }

  // где поезд: одна короткая строка
  function whereHtml(r, t) {
    const a = r.a, st = a.st;
    if (a.state === 'cancel') return 'рейс не состоится';
    if (a.state === 'passed') return a.useDep ? 'ушёл в ' + TT.fmtT(a.eta) : 'прибыл в ' + TT.fmtT(a.eta);
    if (a.state === 'here') return 'на станции';
    // на начальной станции о посадке говорит статус
    if (a.first && (st.phase === 'wait' || st.phase === 'board')) return '';
    if (st.phase === 'wait') return 'ещё не вышел из ' + r.trip.from;
    if (st.phase === 'board') return 'посадка в ' + r.trip.from;
    if (st.phase === 'stand') return 'стоит в ' + st.at.name + ', ' + a.dist + ' км';
    return 'в пути, ' + a.dist + ' км';
  }

  // где поезд для строки номера на телефоне: коротко, чтобы строка не переносилась
  function whereShort(r) {
    const a = r.a, st = a.st;
    if (a.state === 'cancel' || a.state === 'passed' || a.state === 'here') return '';
    if (a.first && (st.phase === 'wait' || st.phase === 'board')) return '';
    if (st.phase === 'wait' || st.phase === 'board') return 'не отправлен';
    if (st.phase === 'stand') return 'стоит, ' + a.dist + ' км';
    return a.dist + ' км';
  }

  // направление крупно, под ним номер - мельче и бледнее; имя поезда не показываем
  function dirHtml(r, kind, where) {
    return '<b class="city">' + r.city + '</b><small class="tnum">№ ' + r.num + (where ? ' • ' + where : '') + '</small>';
  }

  function rowCls(r) {
    const a = r.a;
    // прибывший поезд не гасится: прибыл - плашкой; гасится только ушедший
    const gone = a.state === 'passed' && (a.useDep || a.left0);
    return (a.late && !gone ? ' late' : '') + (gone ? ' past' : '') + (a.state === 'cancel' ? ' cancel' : '') + (a.state === 'here' ? ' here' : '');
  }

  // ответ на экране поезда - в стиле строки табло, крупнее: время, под ним состояние; справа плашка и «когда».
  // только то, что есть в данных: расписание, прогноз, отмена; в режиме «Я в поезде» - следующая остановка
  function heroHtml(a, t, mode) {
    const r = { a, trip: a.trip, sched: a.sched };
    const p = statusParts(r, t);
    let label;
    if (mode === 'ride') label = (a.state === 'passed' ? 'Приехали в ' : 'Приедем в ') + a.name;
    else label = (a.useDep ? 'Отправление из ' : 'Прибытие в ') + a.name;
    if (TT.dayStart(a.sched) !== TT.dayStart(t)) label += ', ' + TT.fmtDay(a.sched);
    let next = '';
    const nx = a.st.next;
    if (mode === 'ride' && (a.st.phase === 'run' || a.st.phase === 'stand') && nx && nx !== a.s) {
      next = '<div class="hx">Следующая остановка — ' + nx.name + ', ' + TT.fmtT(nx.arr + Math.max(0, a.delay) * MIN) + '</div>';
    }
    const wc = 'when' + (a.late && a.state !== 'passed' ? ' late' : '');
    return '<div class="hero2' + rowCls(r) + '"><div class="hl">' + label + '</div>' +
      '<div class="hg"><div class="tm">' + timeHtml(r) + '<div class="wd">' + p.word + '</div></div>' +
      '<div class="rt">' + p.badge + (p.w1 || p.w2 ? '<span class="' + wc + '">' + [p.w1, p.w2].filter(Boolean).join('<br>') + '</span>' : '') + '</div></div>' +
      next + '</div>';
  }

  // карточка поезда: заполняет те блоки, которые есть на странице
  // s: { trip, si, mode, kind }; els: { trn, stSel, stLabel, hero, where, ev, stops, tg }
  function card(els, s, t, onStop) {
    const tr = s.trip, kind = s.mode === 'ride' ? 'arr' : s.kind;
    const a = U.answer(tr, s.si, t, kind), ev = U.events(tr, t);
    if (els.trn) els.trn.innerHTML = '<div><b>' + U.route(tr) + '</b><small>№ ' + TT.numAt(tr.route, s.si, a.useDep ? 'dep' : 'arr') + ' • отправление ' + TT.fmtDay(tr.planned) + ' в ' + TT.fmtT(tr.planned) + '</small></div>';
    if (els.stLabel) els.stLabel.textContent = s.mode === 'ride' ? 'Еду до' : 'Моя станция';
    if (els.stSel) {
      els.stSel.innerHTML = U.stopSelect(tr, s.si);
      els.stSel.querySelector('select').onchange = (e) => onStop(+e.target.value);
    }
    if (els.hero) els.hero.innerHTML = heroHtml(a, t, s.mode);
    if (els.where) els.where.innerHTML = U.stripHtml(a, t);
    if (els.ev) {
      // событий нет - блок не показываем
      els.ev.innerHTML = ev.length ? U.eventsHtml(ev, t) : '';
      const box = els.ev.parentElement.classList.contains('card') ? els.ev.parentElement : els.ev.previousElementSibling;
      if (box) box.hidden = !ev.length;
    }
    if (els.stops) {
      els.stops.innerHTML = U.stopsHtml(a, t);
      els.stops.querySelectorAll('.tl-s[data-si]').forEach((e) => e.onclick = () => onStop(+e.dataset.si));
    }
    if (els.tg) els.tg.innerHTML = TT.I.tg + 'Получать уведомления в Telegram';
    return a;
  }

  // карта: участок от поезда до своей станции, иначе весь маршрут
  function fitMap(map, a, s, padF) {
    const st = a.st;
    if (a.state === 'cancel' || a.state === 'passed' || st.phase === 'wait' || st.phase === 'board' || st.phase === 'done') map.fitTrip(s.trip);
    else map.fitKm(s.trip, st.km, s.trip.stops[s.si].km, padF);
  }

  // режим «Я в поезде»: станция назначения, по умолчанию конечная
  function rideStop(s) {
    if (s.si === 0 || (s.kind === 'dep' && s.si !== s.trip.stops.length - 1)) return s.trip.stops.length - 1;
    return s.si;
  }

  function stationOptions(sid) {
    return TT.boardStations.map((x) => '<option value="' + x.sid + '"' + (x.sid === sid ? ' selected' : '') + '>' + x.name + '</option>').join('');
  }

  // состояние в адресе: ?st=Станция&kind=arr&train=1&mode=ride; по умолчанию отправление
  function fromUrl(t) {
    const q = new URLSearchParams(location.search);
    const st = q.get('st') && TT.stationByName(q.get('st'));
    const res = { sid: st ? st.sid : TT.stationByName('Астана-1').sid, kind: q.get('kind') === 'arr' ? 'arr' : 'dep', pick: null, mode: q.get('mode') === 'ride' ? 'ride' : 'wait' };
    if (q.get('train')) {
      const r = rows(res.sid, res.kind, t).find((x) => x.num === q.get('train') || x.trip.route.nums.includes(q.get('train')));
      if (r) res.pick = r;
    }
    return res;
  }

  // список табло для телефона и узкой панели: состояние под временем, строка поезда - до края;
  // время и город - на одной линии, в строке города справа - плашка Посадка;
  function listHtml(rows, kind, t) {
    let html = '', d0 = TT.dayStart(t);
    rows.forEach((r) => {
      const d = TT.dayStart(r.sched);
      if (d !== d0) { html += '<div class="day">' + TT.fmtDate(r.sched) + '</div>'; d0 = d; }
      const p = statusParts(r, t);
      const wc = 'when' + (r.a.late && r.a.state !== 'passed' ? ' late' : '');
      const w1 = p.w1 ? '<span class="' + wc + '">' + p.w1 + '</span>' : '', w2 = p.w2 ? '<span class="' + wc + '">' + p.w2 + '</span>' : '';
      // строка 1: город, справа плашка; строка 2: номер, справа «когда».
      // нет плашки - «когда» в две строки на её месте: «посадка» в строке города, «через 42 мин» - в строке номера
      html += '<div class="r' + rowCls(r) + '" data-id="' + r.trip.id + '" data-si="' + r.si + '">' +
        '<div class="tm">' + timeHtml(r) + '<div class="wd">' + p.word + '</div></div>' +
        '<div class="dir"><div class="ln l1"><b class="city">' + r.city + '</b>' + (p.badge || w1) + '</div>' +
        // номер не обрезается, обрезается «где поезд»
        '<div class="ln"><small class="tnum"><span class="nn">№ ' + r.num + '</span>' + (whereShort(r) ? '<span class="whr">&nbsp;• ' + whereShort(r) + '</span>' : '') + '</small>' +
        (p.badge ? (p.w1 || p.w2 ? '<span class="' + wc + '">' + [p.w1, p.w2].filter(Boolean).join('<br>') + '</span>' : '') : w2) + '</div></div></div>';
    });
    return html || '<div class="day">Поездов в ближайшие сутки нет</div>';
  }

  return { rows, listHtml, timeHtml, statusParts, statusHtml, dirHtml, whereHtml, rowCls, card, fitMap, rideStop, stationOptions, fromUrl };
})();
