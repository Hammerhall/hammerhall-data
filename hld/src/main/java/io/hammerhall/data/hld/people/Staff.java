package io.hammerhall.data.hld.people;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.hld.model.Src;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Люди группы и оргструктура — для модулей учёта, зарплаты и закрытия. */
public final class Staff {
    public static final Key<Staff> KEY = Key.of("hld.staff");

    /** Подразделение. */
    public record Unit(int id, int entity, int parent, String kind, String code, String name, String cfo, int city,
                       Src source, LocalDate from, LocalDate to) {
    }

    /** Должность. */
    public record Position(int id, int entity, String code, String name, String category, int grade, String pay,
                           long min2025, long max2025) {
        public long min(int year) {
            return year <= 2025 ? min2025 : year == 2026 ? Math.round(min2025 * 1.075) : Math.round(min2025 * 1.075 * 1.07);
        }

        public long max(int year) {
            return year <= 2025 ? max2025 : year == 2026 ? Math.round(max2025 * 1.075) : Math.round(max2025 * 1.075 * 1.07);
        }
    }

    /** Запись кадровой истории. */
    public static final class Hist {
        public LocalDate from, to;
        public int unit, position;
        public double fte = 1.0;
        public long salary, hourly, piece;
        public String schedule, reason;
        public String order;
    }

    /** Отсутствие. */
    public static final class Absence {
        public int id;
        public String kind;
        public LocalDate from, to;
        public boolean scheduled;
        public Integer flight;
        public long avgDaily, paid;
    }

    /** Сотрудник (карточка). */
    public static final class Emp {
        public int id;
        public int entity;
        public String tabNo, name, sex;
        public int birthYear, city;
        public String address;
        public boolean gph;
        /** Источник карточки — строка соседа (сотрудник аукциона, инженер, оператор, член группы, судья); пусто — порождён. */
        public Src source;
        public LocalDate hired, left;
        public Emp previous;
        public String bank;
        public final List<Hist> hist = new ArrayList<>();
        public final List<Absence> absences = new ArrayList<>();
        /** Роль для учёта: ceo, cfo, chief_accountant, accountant, treasury, hr, head, courier, picker, agent, engineer, … */
        public String role;
        /** Смена 2/2: сдвиг в цикле из четырёх дней. */
        public int shiftPhase;
        /** Ключ источника как число (id у соседа). */
        public long srcId;
        long order;

        public boolean activeOn(LocalDate d) {
            return !d.isBefore(hired) && (left == null || !d.isAfter(left));
        }

        public Hist histOn(LocalDate d) {
            for (Hist h : hist) if (!d.isBefore(h.from) && (h.to == null || !d.isAfter(h.to))) return h;
            return null;
        }

        public Absence absenceOn(LocalDate d) {
            for (Absence a : absences) if (!d.isBefore(a.from) && !d.isAfter(a.to)) return a;
            return null;
        }
    }

    public final List<Unit> units = new ArrayList<>();
    public final List<Position> positions = new ArrayList<>();
    public final List<Emp> all = new ArrayList<>();
    public final Map<Integer, List<Emp>> byEntity = new HashMap<>();
    /** Корень и типовые отделы юрлица: entity → код отдела → unit id. */
    public final Map<Integer, Map<String, Integer>> dept = new HashMap<>();
    /** Склады «Кременъ»: sto warehouses.id → unit. */
    public final Map<Long, Integer> warehouseUnit = new HashMap<>();
    public final Map<Long, Integer> warehouseCity = new HashMap<>();
    /** Курьеры по городу «Мира». */
    public final Map<Integer, List<Emp>> couriersByCity = new HashMap<>();
    /** Операторы «Фенсалира» по id у «Фенсалира»; инженеры по id у сети; группа кино по id; судьи по id. */
    public final Map<Long, Emp> agent = new HashMap<>(), engineer = new HashMap<>(), crew = new HashMap<>(), referee = new HashMap<>(),
            aucStaff = new HashMap<>();
    /** Ключевые роли юрлица. */
    public final Map<Integer, Map<String, List<Emp>>> roles = new HashMap<>();
    public final Map<Integer, Integer> headOf = new HashMap<>();
    public int nextAbsence = 1;

    public Unit unit(int id) {
        return units.get(id - 1);
    }

    public Position position(int id) {
        return positions.get(id - 1);
    }

    public int dept(int entity, String code) {
        Integer u = dept.get(entity).get(code);
        if (u == null) throw new IllegalStateException("нет отдела " + code + " у " + entity);
        return u;
    }

    public List<Emp> role(int entity, String role) {
        return roles.getOrDefault(entity, Map.of()).getOrDefault(role, List.of());
    }

    /** Сотрудник роли, работающий на дату (первый по списку; нет — любой из роли). */
    public Emp who(int entity, String role, LocalDate d, long salt) {
        List<Emp> l = role(entity, role);
        if (l.isEmpty()) l = role(entity, "accountant");
        if (l.isEmpty()) l = role(Group12.FENSALIR, "accountant");
        int n = l.size();
        for (int k = 0; k < n; k++) {
            Emp e = l.get((int) Math.floorMod(salt + k, (long) n));
            if (e.activeOn(d)) return e;
        }
        return l.get((int) Math.floorMod(salt, (long) n));
    }

    /** Константа без зависимости от модели группы. */
    static final class Group12 {
        static final int FENSALIR = 12;
    }
}
