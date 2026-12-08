package io.hammerhall.data.sto.search;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.catalog.Catalog;
import io.hammerhall.data.sto.catalog.CategoryTree;
import io.hammerhall.data.sto.ext.Typos;

import java.util.List;

/**
 * Тексты запросов поиска по сайту — без LLM, из слов каталога: вид, категория, модель, бренд, бренд и вид, вид и
 * характеристика («55 дюймов», «256 гб», цвет), цена («до 20000», «недорого»), а также то, чего магазин не продаёт.
 * Ошибки — как у людей: опечатка одной правкой (соседняя клавиша ЙЦУКЕН, пропуск, удвоение, перестановка, слитно,
 * «е» вместо «ё»), латинская раскладка, транслит. Схема транслита и раскладки — та же, что у запросов журнала
 * аналитики (иначе движок не узнал бы их), но код — свой.
 */
final class QueryText {
    private QueryText() {
    }

    private static final String RU = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
    private static final String[] LAT = {"a", "b", "v", "g", "d", "e", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o",
            "p", "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya"};
    /** Те же клавиши в латинской раскладке. */
    private static final String KEYS = "f,dult`;pbqrkvyjghcnea[wxio]sm'.z";

    /** Чего магазин не продаёт: такие запросы дают пустую выдачу. */
    static final String[] NOT_SOLD = {"шины", "диван", "корм для кошек", "матрас", "кроссовки", "обои", "ламинат",
            "детская коляска", "палатка", "удочка", "лекарства", "книги", "игрушки", "велосипед", "шкаф-купе",
            "краска для стен", "семена", "зимняя резина", "аквариум", "постельное белье", "духи", "часы наручные",
            "автокресло", "сапоги", "кофе в зернах"};

    static String translit(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int k = RU.indexOf(c);
            sb.append(k >= 0 ? LAT[k] : String.valueOf(c));
        }
        return sb.toString();
    }

    static String layout(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int k = RU.indexOf(c);
            sb.append(k >= 0 ? KEYS.charAt(k) : c);
        }
        return sb.toString();
    }

    static boolean hasLayoutChars(String tok) {
        for (int i = 0; i < tok.length(); i++) if (KEYS.indexOf(tok.charAt(i)) >= 0) return true;
        return false;
    }

    /** Обратно из латинской раскладки: клавиша → буква («ё» — как «е» после нормализации). */
    static String unlayout(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int k = KEYS.indexOf(c);
            sb.append(k >= 0 ? RU.charAt(k) : c);
        }
        return sb.toString();
    }

    private static String lower(String s) {
        return s.toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Запрос о товаре — чистый, без ошибок; длиннее 40 знаков — название вида. {@code priceRub} — цена товара на
     * момент (для «до N»), 0 — не знаем.
     */
    static String forProduct(Rng r, Catalog.Product p, SearchIndex idx, long priceRub) {
        String kind = lower(p.kind.nameRu);
        String q;
        double u = r.nextDouble();
        if (u < 0.34) {
            q = kind;
        } else if (u < 0.46) {
            CategoryTree.Node n = p.category;
            if (n.parent != null && n.parent.level >= 3 && r.chance(0.3)) n = n.parent;
            q = lower(n.nameRu);
        } else if (u < 0.60 && p.display != null && !p.display.isBlank()) {
            q = lower(p.display);
        } else if (u < 0.70) {
            q = lower(p.brand.name()) + " " + kind;
        } else if (u < 0.74) {
            q = lower(p.brand.name());
        } else if (u < 0.80 && p.display != null && !p.display.isBlank()) {
            q = lower(p.brand.name()) + " " + lower(p.display);
        } else if (u < 0.90) {
            List<String> sp = idx.specPhrases.get(p.id);
            q = sp == null ? kind : sp.get(r.nextInt(sp.size()));
        } else if (u < 0.95 && priceRub > 0) {
            q = kind + " до " + nicePrice(priceRub, r);
        } else {
            q = kind + " недорого";
        }
        if (q.length() > 40) q = kind;
        return q;
    }

    /** Круглая граница цены выше цены товара: 20000, 25000, 50000… */
    static long nicePrice(long rub, Rng r) {
        long step = rub < 2_000 ? 500 : rub < 10_000 ? 1_000 : rub < 50_000 ? 5_000 : rub < 200_000 ? 10_000 : 50_000;
        long v = (rub / step + 1 + r.nextInt(2)) * step;
        return Math.max(step, v);
    }

    /** Ошибка набора; что сделано — в {@code kind[0]}: 1 — опечатка, 2 — раскладка, 3 — транслит, 0 — без ошибки. */
    static String misspell(Rng r, String q, int[] kind, double typo, double layout, double translit) {
        double v = r.nextDouble();
        boolean price = q.contains(" до ") || q.endsWith(" недорого");
        if (v < typo) {
            String t = typo(r, q);
            kind[0] = t.equals(q) ? 0 : 1;
            return t;
        }
        if (!price && v < typo + layout && cyrillic(q)) {
            kind[0] = 2;
            return layout(q);
        }
        if (!price && v < typo + layout + translit && cyrillic(q)) {
            kind[0] = 3;
            return translit(q);
        }
        kind[0] = 0;
        return q;
    }

    private static boolean cyrillic(String s) {
        for (int i = 0; i < s.length(); i++) if (RU.indexOf(s.charAt(i)) >= 0) return true;
        return false;
    }

    /** Одна правка: соседняя клавиша, пропуск, удвоение, перестановка соседних букв, слитно, «е» вместо «ё». */
    static String typo(Rng r, String s) {
        return Typos.typo(r, s);
    }
}
