package io.hammerhall.data.mov.site;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Рейсы авиа ({@code air-data-v1}) между Москвой и городами выездов — для перелётов съёмочных групп. Читает вход
 * {@code io.hammerhall.data.mov.source.AirFlights}; в тестах — выдуманные или без рейсов.
 */
public final class Flights {
    /** Рейс: id, откуда, куда (коды аэропортов), вылет и прилёт по расписанию (секунды Unix). */
    public record Flight(long id, String from, String to, long departure, long arrival) {
    }

    public static final Flights NONE = new Flights(List.of());

    private final List<Flight> all;

    /** @param flights рейсы в любом порядке */
    public Flights(List<Flight> flights) {
        List<Flight> l = new ArrayList<>(flights);
        l.sort(Comparator.comparingLong(Flight::departure).thenComparingLong(Flight::id));
        all = List.copyOf(l);
    }

    public List<Flight> all() {
        return all;
    }

    /** Рейсы из любого аэропорта {@code from} в {@code to} с вылетом в {@code [a, b)} — по вылету. */
    List<Flight> between(List<String> from, String to, long a, long b) {
        List<Flight> out = new ArrayList<>();
        int lo = 0, hi = all.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (all.get(mid).departure() < a) lo = mid + 1;
            else hi = mid;
        }
        for (int i = lo; i < all.size() && all.get(i).departure() < b; i++) {
            Flight f = all.get(i);
            if (from.contains(f.from()) && f.to().equals(to)) out.add(f);
        }
        return out;
    }
}
