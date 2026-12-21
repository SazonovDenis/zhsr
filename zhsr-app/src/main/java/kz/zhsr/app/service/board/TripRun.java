package kz.zhsr.app.service.board;

import kz.kis.kiscore.model.DbRec;
import kz.zhsr.app.dto.analytics.GeoStop;
import kz.zhsr.app.service.analytics.RouteLine;
import kz.zhsr.core.constants.TripStatus;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Ход рейса на момент: расписание остановок, опоздание, где поезд и когда он был на станциях. Фактическое время
 * станции известно у начальной (trip_route.departed_dt), конечной (trip_route.arrived_dt) и у станций, которые поезд проехал по
 * ходу GPS; без GPS поезд, у которого прогноз станции уже наступил, считается проехавшим её в прогнозное время.
 */
final class TripRun {

    /** Поезд не дальше стольких км от станции считается стоящим на ней. */
    static final double STATION_KM = 0.5;

    /** Быстрее поезд не идёт: по этому ограничивается поиск его места на линии между двумя положениями. */
    private static final double MAX_KM_PER_MINUTE = 3;
    private static final double MATCH_RESERVE_KM = 5;

    final DbRec trip;
    final List<DbRec> stops;
    final boolean cancelled;
    final OffsetDateTime planned;
    final OffsetDateTime now;
    /** Расписание: прибытие и отправление остановки; null - у начальной прибытия, у конечной отправления нет. */
    final OffsetDateTime[] arrival;
    final OffsetDateTime[] departure;
    /** Фактическое время; null - ещё не наступило или неизвестно. */
    final OffsetDateTime[] arrived;
    final OffsetDateTime[] departed;
    /** Километры линии по остановкам; null - линии нет. */
    final double[] stopKm;
    /** Километр линии, на котором поезд; null - положение неизвестно. */
    Double km;
    /** Последнее положение поезда: долгота, широта; null - нет. */
    double[] point;
    /** Опоздание сейчас, минут, не меньше нуля. */
    int delayMin;

    /**
     * @param trip   рейс
     * @param stops  станции маршрута по порядку (route_station)
     * @param line   линия маршрута; null - нет
     * @param points положения поезда за время рейса по времени (dt, x, y); пусто - нет
     * @param now    момент расчёта
     */
    TripRun(DbRec trip, List<DbRec> stops, RouteLine line, List<DbRec> points, OffsetDateTime now) {
        this.trip = trip;
        this.stops = stops;
        this.now = now;
        int count = stops.size();
        cancelled = trip.getLong("trip_status_type") == TripStatus.CANCELLED;
        planned = trip.getDateTimeTZ("planned_dt");
        arrival = new OffsetDateTime[count];
        departure = new OffsetDateTime[count];
        arrived = new OffsetDateTime[count];
        departed = new OffsetDateTime[count];
        long first = stops.getFirst().getLong("departure_min");
        for (int i = 0; i < count; i++) {
            Long in = stops.get(i).getLong("arrival_min");
            Long out = stops.get(i).getLong("departure_min");
            arrival[i] = i == 0 || in == null ? null : planned.plusMinutes(in - first);
            departure[i] = i == count - 1 || out == null ? null : planned.plusMinutes(out - first);
        }
        List<GeoStop> geo = line == null ? null : line.stops();
        stopKm = geo == null || geo.size() != count ? null : geo.stream().mapToDouble(GeoStop::km).toArray();

        OffsetDateTime departedAt = trip.getDateTimeTZ("departed_dt");
        OffsetDateTime arrivedAt = trip.getDateTimeTZ("arrived_dt");
        departed[0] = departedAt;
        arrived[count - 1] = arrivedAt;
        if (stopKm != null && !points.isEmpty() && departedAt != null) {
            track(line, points);
        }
        if (cancelled) {
            delayMin = 0;
        } else if (departedAt == null) {
            delayMin = (int) Math.max(0, minutes(planned, now));
        } else if (km != null && arrivedAt == null) {
            delayMin = (int) Math.max(0, Math.round(line.delay(km, minutes(planned,
                    points.getLast().getDateTimeTZ("dt")))));
        } else {
            delayMin = (int) Math.max(0, minutes(planned, departedAt));
        }
        if (km != null && arrivedAt == null && !cancelled) {
            catchUpNext();
        }
        if (km == null && departedAt != null && !cancelled) {
            assumePassed(now);
        }
    }

    /**
     * Положение поезда могло устареть: ближайшая остановка, до которой он не дошёл, не наступает раньше «сейчас».
     * Опоздание растёт на недостающее время и переносится на остальные остановки: интервалы расписания сохраняются.
     */
    private void catchUpNext() {
        for (int i = 1; i < stops.size(); i++) {
            if (arrived[i] == null) {
                delayMin = (int) Math.max(delayMin, Math.ceil(minutes(arrival[i], now)));
                return;
            }
        }
    }

    /** Ход поезда по GPS: когда поезд приехал на остановки и уехал с них. */
    private void track(RouteLine line, List<DbRec> points) {
        int last = stops.size() - 1;
        double at = 0;
        OffsetDateTime previous = departed[0];
        for (DbRec p : points) {
            OffsetDateTime dt = p.getDateTimeTZ("dt");
            double reach = minutes(previous, dt) * MAX_KM_PER_MINUTE + MATCH_RESERVE_KM;
            at = line.match(number(p, "x"), number(p, "y"), at, Math.min(line.length(), at + reach));
            previous = dt;
            for (int i = 1; i < last; i++) {
                if (arrived[i] == null && at >= stopKm[i] - STATION_KM) {
                    arrived[i] = dt;
                }
                if (arrived[i] != null && departed[i] == null && at > stopKm[i] + STATION_KM) {
                    departed[i] = dt;
                }
            }
            point = new double[]{number(p, "x"), number(p, "y")};
        }
        km = at;
    }

    /**
     * Нет GPS: промежуточная станция, прогноз которой наступил, проехана в прогнозное время. Конечная - только по
     * trip_route.arrived_dt: маршрут рейса в пути остаётся активным, пока его не закрыли.
     */
    private void assumePassed(OffsetDateTime now) {
        int last = stops.size() - 1;
        for (int i = 1; i < last; i++) {
            OffsetDateTime in = arrival[i].plusMinutes(delayMin);
            if (arrived[i] == null && !in.isAfter(now)) {
                arrived[i] = in;
            }
            if (departed[i] == null && !departure[i].plusMinutes(delayMin).isAfter(now)) {
                departed[i] = departure[i].plusMinutes(delayMin);
            }
        }
    }

    /** Остановка проехана: с неё отправились, у конечной - прибыли. */
    boolean passed(int i) {
        return i == stops.size() - 1 ? arrived[i] != null : departed[i] != null;
    }

    /**
     * Прибытие на остановку: фактическое либо расписание плюс опоздание, но не раньше текущего момента: поезд, который
     * ещё не пришёл, раньше «сейчас» не придёт (положение поезда могло устареть).
     */
    OffsetDateTime arrivalForecast(int i) {
        if (arrival[i] == null) {
            return null;
        }
        return arrived[i] != null ? arrived[i] : later(arrival[i].plusMinutes(delayMin));
    }

    /** Отправление с остановки: фактическое либо расписание плюс опоздание, но не раньше текущего момента. */
    OffsetDateTime departureForecast(int i) {
        if (departure[i] == null) {
            return null;
        }
        return departed[i] != null ? departed[i] : later(departure[i].plusMinutes(delayMin));
    }

    private OffsetDateTime later(OffsetDateTime time) {
        return time.isBefore(now) ? now : time;
    }

    static double minutes(OffsetDateTime from, OffsetDateTime to) {
        return Duration.between(from, to).toSeconds() / 60.0;
    }

    static double number(DbRec rec, String field) {
        return ((Number) rec.get(field)).doubleValue();
    }
}
