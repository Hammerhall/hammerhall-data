package io.hammerhall.data.hld.group;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.hld.model.Names;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Справочники группы для следующих модулей: города, словарь имён, контрагенты, договоры, счета юрлиц. */
public final class Refs {
    public static final Key<Refs> KEY = Key.of("hld.refs");

    /** Город «Мира»: id, название по-русски (или по-английски), страна, население. */
    public record City(int id, String name, String country, int population) {
    }

    public final Map<Integer, City> cities = new HashMap<>();
    /** Российские города от 100 тыс. жителей — по id (для порождённых людей и контрагентов). */
    public final List<City> ruCities = new ArrayList<>();
    /** Город «Кременъ» → город «Мира» (через аэропорт). */
    public final Map<Integer, Integer> storeCity = new HashMap<>();
    public final Names names = new Names();

    // контрагенты
    public final int[] groupCp = new int[13];
    public int retailCp, unidentifiedCp, taxCp, socialCp, minorityCp, airlineCp, acquirerCp;
    public final Map<Long, Integer> supplierCp = new HashMap<>(), sellerCp = new HashMap<>(), carrierCp = new HashMap<>(),
            pickupCp = new HashMap<>(), clubCp = new HashMap<>(), b2bCp = new HashMap<>();
    public final Map<String, List<Integer>> invented = new HashMap<>();
    /** Название контрагента и его счёт (для выписок). */
    public final Map<Integer, String> cpName = new HashMap<>();
    public final Map<Integer, String> cpKind = new HashMap<>();

    // договоры: юрлицо|контрагент|вид → id
    final Map<String, Integer> contracts = new HashMap<>();
    public final Map<Integer, Integer> contractDays = new HashMap<>();

    /** Счета юрлиц: юрлицо → (валюта → id bank_accounts); у биржи спецсчёт — «SPECIAL». */
    public final Map<Integer, Map<String, Integer>> bankAccount = new HashMap<>();

    /** Продавец «Кременъ» на УСН (ИП) — для поиска «поставщик-сотрудник». */
    public final Map<Integer, String> cpAddress = new HashMap<>();

    /** Строки таблиц контрагентов и договоров — пишет модуль parties (перед книгой). */
    public final List<Object[]> cpRows = new ArrayList<>(), ctRows = new ArrayList<>();
    private int nextCt = 1;

    public int contractCount() {
        return nextCt - 1;
    }

    /** Новый договор (в том числе — у модулей после группы: аренда, займы). */
    public int newContract(int entity, int cp, String kind, java.time.LocalDate signed, java.time.LocalDate validTo, String currency,
                           int days, Double rate, Long limit) {
        int id = nextCt++;
        String status = validTo != null && validTo.isBefore(java.time.LocalDate.of(2027, 9, 1)) ? "expired" : "active";
        String num = io.hammerhall.data.hld.model.Group.get(entity).prefix() + "-" + GroupModule.kindCode(kind) + "-"
                + String.format("%05d", id) + "/" + (signed.getYear() % 100);
        ctRows.add(new Object[]{id, (short) entity, cp, kind, num, signed, validTo, currency, (short) days,
                rate == null ? null : java.math.BigDecimal.valueOf(rate).setScale(3, java.math.RoundingMode.HALF_UP), limit, status});
        contracts.put(entity + "|" + cp + "|" + kind, id);
        contractDays.put(id, days);
        return id;
    }

    public int contract(int entity, int cp, String kind) {
        Integer id = contracts.get(entity + "|" + cp + "|" + kind);
        if (id == null) throw new IllegalStateException("нет договора " + entity + "|" + cp + "|" + kind);
        return id;
    }

    public int contractOr0(int entity, int cp, String kind) {
        Integer id = contracts.get(entity + "|" + cp + "|" + kind);
        return id == null ? 0 : id;
    }

    public List<Integer> invented(String kind) {
        List<Integer> l = invented.get(kind);
        if (l == null) throw new IllegalStateException("нет выдуманных контрагентов вида " + kind);
        return l;
    }

    public int bank(int entity, String currency) {
        Map<String, Integer> m = bankAccount.get(entity);
        Integer id = m == null ? null : m.get(currency);
        if (id == null) throw new IllegalStateException("нет счёта " + entity + " " + currency);
        return id;
    }

    public String cityName(int id) {
        City c = cities.get(id);
        return c == null ? "Москва" : c.name();
    }
}
