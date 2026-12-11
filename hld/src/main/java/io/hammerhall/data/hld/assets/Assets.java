package io.hammerhall.data.hld.assets;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.hld.model.Src;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Внеоборотные активы и аренда — для закупок, закрытия (амортизация, ввод фильмов) и консолидации (МСФО 16). */
public final class Assets {
    public static final Key<Assets> KEY = Key.of("hld.assets");

    /** Объект ОС или НМА. */
    public static final class Asset {
        public int id, entity, ou;
        public String inventory, kind, name, account;
        /** Источник — узел сети, банкомат банка, фильм; пусто — порождён. */
        public Src source;
        public LocalDate placed, disposed;
        public long cost;
        public int life;
        /** Куплен в окне (поступление и ввод — проводками), иначе — во вступительных остатках. */
        public boolean bought;
        public int supplierCp;
    }

    /** Своё кино: оригинал → объект НМА, бюджет, съёмки, премьера. */
    public static final class Film {
        public int original, asset;
        public long budget;
        public LocalDate greenlit, shootFrom, shootTo, premiere;
        public String title;
    }

    /** Договор аренды. */
    public static final class Lease {
        public int id, entity, cp, contract, ou, city, area;
        public String object;
        public LocalDate start, end;
        public long monthly; // без НДС
        public double rate; // ставка дисконтирования, % годовых
        public long liability, rou;
        public final Map<LocalDate, long[]> schedule = new TreeMap<>(); // месяц → платёж, проценты, долг, обязательство, амортизация, ППА
        public String account; // счёт затрат по РСБУ
        public int item;
    }

    public final List<Asset> all = new ArrayList<>();
    public final Map<Integer, Film> films = new TreeMap<>();
    public final List<Lease> leases = new ArrayList<>();

    /** Фильм в производстве на дату (съёмки или монтаж); нет — последний запущенный. */
    public Film filmAt(LocalDate d) {
        Film best = null;
        for (Film f : films.values()) {
            LocalDate end = f.premiere != null ? f.premiere : f.shootTo != null ? f.shootTo.plusMonths(6) : null;
            if (f.greenlit != null && !d.isBefore(f.greenlit) && (end == null || d.isBefore(end))) {
                if (best == null || f.greenlit.isAfter(best.greenlit)) best = f;
            }
        }
        if (best == null) for (Film f : films.values()) if (best == null || f.greenlit.isAfter(best.greenlit)) best = f;
        return best;
    }
}
