package io.hammerhall.data.core.slice;

import java.util.List;
import java.util.Locale;

/**
 * Связь между наборами из описи {@code world/links.csv}: поля строки «откуда» → поля цели «куда». Машинные поля:
 * {@code key_rule} ({@link KeyRule}), {@code when} ({@link When}) — признак цели полиморфной ссылки, {@code slice}
 * ({@link Use}) — что делает срез.
 */
public record Link(String id, String fromDataset, String fromTable, List<String> fromColumns, String toDataset,
                   String toTable, List<String> toColumns, String kind, KeyRule rule, When when, Use use) {
    /** Что срез делает со связью. */
    public enum Use {
        /** Строка среза тянет цель касанием; разрешимость проверяется («разрешима в full ⇒ в срезе»). */
        TOUCH,
        /** Только проверка разрешимости. */
        CHECK,
        /** Ключа нет (смысловая связь, истина, сводные проводки) — срез связь не трогает. */
        NONE;

        public static Use parse(String s) {
            return switch (s.strip().toLowerCase(Locale.ROOT)) {
                case "touch" -> TOUCH;
                case "check" -> CHECK;
                case "none", "" -> NONE;
                default -> throw new IllegalArgumentException("slice: touch | check | none, а не «" + s + "»");
            };
        }
    }

    /**
     * Признак цели — условия через {@code &} или пробел (все должны выполниться; в значениях пробелов нет): {@code поле=v1|v2} — значение своего поля;
     * {@code поле>таблица.поле=v1|v2} — значение в малом справочнике своего набора по ключу (вид точки банка, вид
     * маршрута сети). Тройка источника — {@code dataset=sto-data-v1&source_table=customers}. Пусто — всегда.
     */
    public record When(List<Cond> conds) {
        public static final When ALWAYS = new When(List.of());

        /** Одно условие: поле строки или поле справочника по ключу из поля строки, значение — из списка. */
        public record Cond(String column, String lookupTable, String lookupColumn, List<String> values) {
            public Cond {
                values = List.copyOf(values);
            }

            static Cond parse(String s) {
                int eq = s.indexOf('=');
                if (eq <= 0) throw new IllegalArgumentException("when: «поле=v1|v2» или «поле>таблица.поле=v1|v2», а не «" + s + "»");
                List<String> vals = List.of(s.substring(eq + 1).strip().split("\\|"));
                String left = s.substring(0, eq).strip();
                int gt = left.indexOf('>');
                if (gt < 0) return new Cond(left, null, null, vals);
                String[] tc = left.substring(gt + 1).split("\\.");
                if (tc.length != 2) throw new IllegalArgumentException("when: справочник «таблица.поле», а не «" + left + "»");
                return new Cond(left.substring(0, gt).strip(), tc[0], tc[1], vals);
            }

            @Override
            public String toString() {
                return column + (lookupTable == null ? "" : ">" + lookupTable + "." + lookupColumn) + "=" + String.join("|", values);
            }
        }

        public When {
            conds = List.copyOf(conds);
        }

        public static When parse(String s) {
            if (s == null || s.isBlank()) return ALWAYS;
            List<Cond> c = new java.util.ArrayList<>();
            for (String p : s.strip().split("\\s*&\\s*|\\s+")) if (!p.isEmpty()) c.add(Cond.parse(p));
            return new When(c);
        }

        public boolean always() {
            return conds.isEmpty();
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            for (Cond c : conds) sb.append(sb.isEmpty() ? "" : "&").append(c);
            return sb.toString();
        }
    }

    public Link {
        fromColumns = List.copyOf(fromColumns);
        toColumns = List.copyOf(toColumns);
    }

    @Override
    public String toString() {
        return id + " " + fromDataset + "." + fromTable + fromColumns + " → " + toDataset + "." + toTable + toColumns;
    }
}
