/* Вариант Б «Карта»: содержимое панели — список поездов, табло станции, карточка поезда. Общее для десктопа и телефона. */
'use strict';

const B = (function () {
  const SHORT = { ontime: 'По расписанию', board: 'Посадка', departed: 'Отправился', arriving: 'Прибывает', arrived: 'Прибыл', cancel: 'Отменён' };

  function chip(st) {
    if (st.phase === 'cancel') return '<span class="chip cancel">' + TT.I.cancel + 'Отменён</span>';
    if (st.phase === 'board') return '<span class="chip board">' + TT.I.board + 'Посадка</span>';
    if (st.phase === 'done') return '<span class="chip past">' + TT.I.arrived + 'Прибыл</span>';
    if (st.phase === 'wait') return st.delay >= 5 ? '<span class="chip late">' + TT.fmtDelay(st.delay) + '</span>' : '<span class="chip past">' + TT.I.ontime + 'Ожидает</span>';
    if (st.delay >= 5) return '<span class="chip late">' + TT.I.late_dep + TT.fmtDelay(st.delay) + '</span>';
    return '<span class="chip">' + TT.I.arrived + 'По расписанию</span>';
  }

  // список поездов: в пути и скоро
  function list(box, text, t, onPick) {
    const all = TT.findTrips(text, t).map((tr) => ({ tr, d: TT.describe(tr, t) }));
    const run = all.filter((x) => ['run', 'stand'].includes(x.d.phase)).sort((a, b) => b.d.delay - a.d.delay || a.tr.num.localeCompare(b.tr.num, 'ru', { numeric: true }));
    const soon = all.filter((x) => ['board', 'wait', 'cancel'].includes(x.d.phase) && x.tr.planned < t + 8 * 3600e3).sort((a, b) => a.tr.planned - b.tr.planned);
    const card = ({ tr, d }) => {
      let where;
      if (d.phase === 'stand') where = 'Стоит: <b>' + d.st.at.name + '</b>';
      else if (d.phase === 'run') where = 'Следующая: <b>' + d.next.name + '</b> в ' + TT.fmtT(d.next.arrA);
      else where = 'Отправление <b>' + TT.fmtT(tr.stops[0].depA) + '</b> с ' + tr.from;
      const right = d.phase === 'run' ? d.st.speed + ' км/ч' : d.phase === 'stand' ? 'до ' + TT.fmtT(d.st.at.depA) : TT.fmtDay(tr.planned);
      const nm = tr.route.loop ? tr.name : tr.from + ' → ' + tr.to;
      return '<div class="tc' + (d.late ? ' late' : '') + '" data-id="' + tr.id + '"><div class="r1"><span class="nb num">' + tr.num + '</span><span class="rt">' + nm + '</span>' + chip(d.st) + '</div>' +
        (d.phase === 'run' || d.phase === 'stand' ? '<div class="pr"><i style="width:' + (d.progress * 100) + '%"></i></div>' : '<div style="height:0.5rem"></div>') +
        '<div class="r3"><span>' + where + '</span><span class="num">' + right + '</span></div></div>';
    };
    let html = '';
    if (run.length) html += '<div class="gh">В пути • ' + run.length + '</div>' + run.map(card).join('');
    if (soon.length) html += '<div class="gh">Отправятся в ближайшие 8 часов • ' + soon.length + '</div>' + soon.map(card).join('');
    if (!html) html = '<div class="gh">Ничего не найдено</div>';
    box.innerHTML = html;
    box.querySelectorAll('.tc').forEach((e) => e.onclick = () => onPick(TT.trips.find((x) => x.id === +e.dataset.id)));
  }

  // табло станции
  const sb = { sid: TT.stationByName('Астана-1').sid, kind: 'dep' };
  function stationBoard(box, t, onPick, opt) {
    const rows = TT.board(sb.sid, sb.kind, t);
    if (opt && opt.onStation) opt.onStation(sb.sid);
    let html = '<div class="sb-head"><select id="sbSt">' + TT.boardStations.map((s) => '<option value="' + s.sid + '"' + (s.sid === sb.sid ? ' selected' : '') + '>' + s.name + '</option>').join('') + '</select></div>' +
      '<div class="sb-head"><div class="ptabs" style="flex:1"><button data-k="dep"' + (sb.kind === 'dep' ? ' class="on"' : '') + '>Отправление</button><button data-k="arr"' + (sb.kind === 'arr' ? ' class="on"' : '') + '>Прибытие</button></div></div>';
    let d0 = TT.dayStart(t);
    rows.forEach((r) => {
      const d = TT.dayStart(r.sched);
      if (d !== d0) { html += '<div class="gh">' + TT.fmtDate(r.sched) + '</div>'; d0 = d; }
      const late = r.delay >= 5 && !r.past && r.code !== 'cancel';
      let c;
      if (r.code === 'cancel') c = '<span class="chip cancel">Отменён</span>';
      else if (r.past) c = '<span class="chip past">' + SHORT[r.code] + '</span>';
      else if (r.code === 'board' || r.code === 'arriving') c = '<span class="chip board">' + SHORT[r.code] + '</span>';
      else if (late) c = '<span class="chip late">' + TT.fmtDelay(r.delay) + '</span>';
      else c = '<span class="chip ok">По расписанию</span>';
      html += '<div class="sb-row' + (late ? ' late' : '') + (r.past ? ' past' : '') + '" data-id="' + r.trip.id + '"><div class="tm num">' + (late ? '<b>' + TT.fmtT(r.fact) + '</b><s>' + TT.fmtT(r.sched) + '</s>' : '<b>' + TT.fmtT(r.sched) + '</b>') + '</div>' +
        '<span class="nb num">' + r.num + '</span><div class="ct"><b>' + (sb.kind === 'dep' ? '→ ' : '← ') + r.city + '</b><small>' + (r.via.length ? 'через ' + r.via.join(', ') : 'без остановок') + '</small></div>' + c + '</div>';
    });
    if (!rows.length) html += '<div class="gh">Поездов в ближайшие сутки нет</div>';
    box.innerHTML = html;
    box.querySelector('#sbSt').onchange = (e) => { sb.sid = +e.target.value; stationBoard(box, TT.now(), onPick, opt); };
    box.querySelectorAll('.sb-head .ptabs button').forEach((b) => b.onclick = () => { sb.kind = b.dataset.k; stationBoard(box, TT.now(), onPick, opt); });
    box.querySelectorAll('.sb-row').forEach((e) => e.onclick = () => onPick(TT.trips.find((x) => x.id === +e.dataset.id)));
  }

  // карточка поезда
  function detail(box, tr, t, opt) {
    const d = TT.describe(tr, t);
    const nm = tr.route.loop ? tr.name : tr.from + ' → ' + tr.to;
    const stCls = d.phase === 'cancel' ? 'cancel' : d.late ? 'late' : (d.phase === 'wait' || d.phase === 'done') ? 'wait' : '';
    let next = '';
    if (d.next) next = '<small class="nx">Следующая остановка — <em>' + d.next.name + '</em> в ' + TT.fmtT(d.next.arrA) + ', через ' + TT.fmtDur((d.next.arrA - t) / TT.MIN) + '</small>';
    const last = tr.stops[tr.stops.length - 1];
    const kpi = d.phase === 'run' || d.phase === 'stand'
      ? '<div class="kpi"><div><b class="num">' + Math.round(d.st.km) + '</b><span>из ' + tr.route.total + ' км</span></div><div><b class="num">' + d.st.speed + '</b><span>км/ч</span></div><div><b class="num">' + TT.fmtT(last.arrA) + '</b><span>прибытие в ' + last.name + '</span></div></div>'
      : '';
    let tl = '<div class="tl">';
    d.stops.forEach((s, i) => {
      const first = i === 0, lastS = i === d.stops.length - 1;
      const tm = first ? s.depA : s.arrA, sch = first ? s.dep : s.arr;
      const late = tm - sch >= 5 * TT.MIN && !tr.cancel;
      const isCur = d.phase === 'run' && d.stops[i + 1] && d.stops[i + 1].x === d.next;
      const info = first ? 'отправление' : lastS ? 'прибытие' : 'стоянка ' + Math.round((s.dep - s.arr) / TT.MIN) + ' мин • отпр. ' + TT.fmtT(s.depA);
      tl += '<div class="tl-s' + (s.passed ? ' passed' : '') + (isCur ? ' cur' : '') + (first || lastS ? ' big' : '') + '"><div class="t num' + (late ? ' late' : '') + '">' + TT.fmtT(tm) + (late ? '<s>' + TT.fmtT(sch) + '</s>' : '') + '</div><div class="r"><i></i></div><div class="n"><b>' + s.name + '</b><small>' + info + '</small></div><div class="k num">' + s.km + ' км</div></div>';
      if (isCur) tl += '<div class="tl-s now' + (d.late ? ' late' : '') + '"><div class="t"></div><div class="r"><i>' + TT.I.train + '</i></div><div class="n">Поезд здесь • ' + d.st.speed + ' км/ч' + (d.late ? ' • ' + TT.fmtDelay(d.st.delay) : '') + '</div><div class="k num">' + Math.round(d.st.km) + ' км</div></div>';
    });
    tl += '</div>';
    box.innerHTML =
      '<div class="dt-top"><button class="dt-back" title="Назад">' + TT.I.back + '</button><span>' + tr.train.name + ' • отправление ' + TT.fmtDay(tr.planned) + ' в ' + TT.fmtT(tr.planned) + '</span></div>' +
      '<div class="dt-h"><span class="nb num">' + tr.num + '</span><b>' + nm + '</b></div>' +
      (opt && opt.tgTop ? '<div style="margin-top:0.9rem">' + opt.tgTop + '</div>' : '') +
      '<div class="dt-st ' + stCls + '"><b>' + d.head + '</b><small>' + d.sub + '</small>' + next + '</div>' + kpi +
      '<div class="sec">Остановки</div>' + tl +
      '<div class="sec">Состав • ' + tr.train.wagons.length + ' вагонов</div>' + TT.wagonsHtml(tr) +
      '<p class="note">Время местное (UTC+5). Положение — по GPS поезда, обновляется раз в 30 секунд. Время прибытия на следующие станции — прогноз по текущему отставанию.</p>';
    box.querySelector('.dt-back').onclick = opt.onBack;
    return d;
  }

  return { list, stationBoard, detail, chip };
})();
