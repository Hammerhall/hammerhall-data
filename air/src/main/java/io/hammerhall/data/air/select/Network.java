package io.hammerhall.data.air.select;

import java.util.List;
import java.util.Map;

/**
 * Сеть, нужная отбору: аэропорты справочника выпуска (страна по-английски, код страны и её подрегион ООН, пояс), версии маршрутов (период и аэропорт вылета) и
 * рейсы (маршрут и плановый вылет, секунды Unix) — уже в значениях выпуска.
 */
public record Network(Map<String, Airport> airports, List<Route> routes, List<Flight> flights) {
    /**
     * Аэропорт: код, страна по-английски (как в выгрузке), код страны ISO 3166-1 alpha-3 и подрегион ООН страны в
     * «Мире» ({@code null} — страны нет в «Мире»), часовой пояс.
     */
    public record Airport(String code, String country, String countryCode, String subregion, String timezone) {
    }

    public record Route(String routeNo, long validFrom, long validTo, String departure) {
    }

    public record Flight(int id, String routeNo, long scheduledDeparture) {
    }
}
