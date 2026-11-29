package io.hammerhall.data.mov.source;

import io.hammerhall.data.mov.site.Flights;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Рейсы авиа для перелётов съёмочных групп «Свартальвхейма»: {@code flights.tsv.gz} и {@code routes.tsv.gz} выпуска
 * {@code air-data-v1}. Берутся только неотменённые рейсы между аэропортами Москвы и аэропортами городов выездов (маршрут
 * рейса — версия маршрута, действующая в момент вылета по расписанию). Суммы содержимого — {@code sha256_tsv}.
 */
public final class AirFlights {
    private AirFlights() {
    }

    /** Прочитанное: рейсы; суммы и строки — по имени входа ({@code flights}, {@code routes}). */
    public record Read(Flights flights, Map<String, String> sha256Tsv, Map<String, Long> rows) {
    }

    /**
     * @param moscow  аэропорты Москвы
     * @param targets аэропорты городов выездов
     */
    public static Read read(Path flights, Path routes, Set<String> moscow, Set<String> targets) throws IOException {
        Map<String, String> sums = new HashMap<>();
        Map<String, Long> rows = new HashMap<>();
        // версии маршрутов: номер → {с, по, откуда, куда}
        Map<String, List<Object[]>> route = new HashMap<>();
        long[] n = new long[1];
        sums.put("routes", StoreSource.read(routes, List.of("route_no", "valid_from", "valid_to", "departure_airport",
                "arrival_airport"), c -> {
            n[0]++;
            boolean out = moscow.contains(c[3]) && targets.contains(c[4]), back = targets.contains(c[3]) && moscow.contains(c[4]);
            if (out || back) route.computeIfAbsent(c[0], k -> new ArrayList<>()).add(new Object[]{Long.parseLong(c[1]),
                    Long.parseLong(c[2]), c[3], c[4]});
        }));
        rows.put("routes", n[0]);
        n[0] = 0;
        List<Flights.Flight> out = new ArrayList<>();
        sums.put("flights", StoreSource.read(flights, List.of("flight_id", "route_no", "status", "scheduled_departure",
                "scheduled_arrival"), c -> {
            n[0]++;
            List<Object[]> v = route.get(c[1]);
            if (v == null || c[2].equals("Cancelled")) return;
            long sd = Long.parseLong(c[3]);
            for (Object[] x : v) {
                if ((Long) x[0] <= sd && sd < (Long) x[1]) {
                    out.add(new Flights.Flight(Long.parseLong(c[0]), (String) x[2], (String) x[3], sd, Long.parseLong(c[4])));
                    break;
                }
            }
        }));
        rows.put("flights", n[0]);
        return new Read(new Flights(out), sums, rows);
    }
}
