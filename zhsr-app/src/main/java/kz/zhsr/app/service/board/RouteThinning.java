package kz.zhsr.app.service.board;

import kz.zhsr.app.dto.analytics.GeoStop;
import kz.zhsr.app.service.analytics.RouteLine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Прореживание линии маршрута для карты. Линия режется по перегонам (участкам между соседними станциями маршрута), и
 * каждый перегон прореживается отдельно по Дугласу-Пекеру с одним и тем же допуском. Рисунок перегона у разных
 * маршрутов один, поэтому и оставленные точки одни: маршруты, проходящие по одним и тем же перегонам, на карте
 * совпадают точка в точку, а не расходятся хордами. Станции маршрута остаются всегда.
 */
final class RouteThinning {

    /** Допуск прореживания, км: линия отклоняется от настоящей не больше чем на столько. */
    static final double TOLERANCE_KM = 0.15;

    private static final double KM_PER_DEGREE = 111.2;

    /** Километры станций округлены до сотых: так сравнивается километр точки. */
    private static final double KM_EPS = 0.006;

    private RouteThinning() {
    }

    /** Оставленные точки линии по порядку: долгота, широта, километр. */
    static List<double[]> thin(RouteLine line) {
        List<double[]> points = line.points();
        List<GeoStop> stops = line.stops();
        List<double[]> res = new ArrayList<>();
        if (points.isEmpty()) {
            return res;
        }
        int from = 0;
        for (int s = 1; s < stops.size(); s++) {
            double end = stops.get(s).km();
            int to = from;
            while (to + 1 < points.size() && points.get(to + 1)[2] <= end + KM_EPS) {
                to++;
            }
            if (to > from) {
                simplify(points, from, to, res);
                from = to;
            }
        }
        if (from < points.size() - 1) {
            simplify(points, from, points.size() - 1, res);
        }
        if (res.isEmpty()) {
            res.add(points.getFirst());
        }
        return res;
    }

    /** Прореживает участок points[from..to]: концы остаются; общая точка соседних участков - один раз. */
    private static void simplify(List<double[]> points, int from, int to, List<double[]> res) {
        boolean[] keep = new boolean[to - from + 1];
        keep[0] = true;
        keep[keep.length - 1] = true;
        List<int[]> stack = new ArrayList<>();
        stack.add(new int[]{from, to});
        while (!stack.isEmpty()) {
            int[] range = stack.removeLast();
            int far = -1;
            double max = TOLERANCE_KM;
            for (int i = range[0] + 1; i < range[1]; i++) {
                double d = distance(points.get(i), points.get(range[0]), points.get(range[1]));
                if (d > max) {
                    max = d;
                    far = i;
                }
            }
            if (far >= 0) {
                keep[far - from] = true;
                stack.add(new int[]{range[0], far});
                stack.add(new int[]{far, range[1]});
            }
        }
        for (int i = 0; i < keep.length; i++) {
            double[] p = points.get(from + i);
            if (keep[i] && (res.isEmpty() || res.getLast() != p)) {
                res.add(p);
            }
        }
    }

    /** Расстояние от точки до отрезка ab, км: в плоскости, долгота сжата по широте. */
    private static double distance(double[] p, double[] a, double[] b) {
        double k = Math.cos(Math.toRadians(a[1]));
        double ax = a[0] * k * KM_PER_DEGREE;
        double ay = a[1] * KM_PER_DEGREE;
        double bx = b[0] * k * KM_PER_DEGREE - ax;
        double by = b[1] * KM_PER_DEGREE - ay;
        double px = p[0] * k * KM_PER_DEGREE - ax;
        double py = p[1] * KM_PER_DEGREE - ay;
        double length = bx * bx + by * by;
        double part = length == 0 ? 0 : Math.clamp((px * bx + py * by) / length, 0, 1);
        return Math.hypot(px - part * bx, py - part * by);
    }
}
