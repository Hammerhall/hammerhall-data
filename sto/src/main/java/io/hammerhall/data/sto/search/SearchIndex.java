package io.hammerhall.data.sto.search;

import io.hammerhall.data.sto.catalog.Catalog;
import io.hammerhall.data.sto.catalog.CategoryTree;
import io.hammerhall.data.sto.catalog.Kinds;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Поисковый индекс по каталогу и сам движок поиска магазина: фраза запроса → «намерение» (набор товаров), исправление
 * раскладки, транслита и опечатки, разбор цены («до 20000», «недорого»), артикулы и EAN.
 *
 * <p>Фразы индекса — то, чем ищут товар: вид («смартфон»), категория (кроме корня и отделов), модель без бренда
 * («aster pro 7»), бренд, бренд и вид, бренд и модель, вид и характеристика варианта («телевизор 55 дюймов»,
 * «смартфон 256 гб», «холодильник белый»). Товары намерения — по убыванию популярности; в продаже в сутки {@code d} —
 * {@code launched_on ≤ d < discontinued_on} (сутки — по Москве).
 *
 * <p>Опечатка — одна правка (пропуск, лишняя, замена буквы, перестановка соседних, слитное написание): кандидаты —
 * через словарь «фраза без одной буквы» (как SymSpell), из найденных — с наибольшим весом. Неизменяем после
 * построения; работает только с моделью каталога (чтение).
 */
final class SearchIndex {
    static final byte NONE = 0, TYPO = 1, LAYOUT = 2, TRANSLIT = 3;
    static final String[] CORRECTIONS = {"none", "typo", "layout", "translit"};

    /** Намерение: фраза индекса и её товары. */
    static final class Intent {
        final int id;
        final String phrase;
        int[] products;
        /** Те же товары по возрастанию id — для проверки «товар из намерения». */
        int[] sorted;
        /** Сутки начала продаж и снятия (по возрастанию) — для числа найденного за O(log n). */
        int[] launch, disc;
        /** Первые сутки, когда у фразы есть товар в каталоге (раньше фразы в индексе нет). */
        int since;

        Intent(int id, String phrase) {
            this.id = id;
            this.phrase = phrase;
        }
    }

    /** Разбор запроса движком. */
    record Match(String norm, byte correction, Intent intent, int sku, long priceMaxRub, boolean cheap,
                 boolean typoNeeded, boolean failed) {
        boolean found() {
            return intent != null || sku > 0;
        }
    }

    final Catalog cat;
    final int maxProduct;
    final int[] launchDay, discDay;
    final double[] popularity;
    private final List<Intent> intents = new ArrayList<>();
    private final Map<String, Intent> byPhrase = new HashMap<>();
    private final Map<String, Object> byTranslit = new HashMap<>();
    private final Map<String, Integer> bySku = new HashMap<>(), byEan = new HashMap<>();
    private final Map<String, Object> deletes = new HashMap<>();
    private final java.util.Set<String> latinTokens = new java.util.HashSet<>();
    /** Фразы «вид + характеристика» товара — для запросов и уточнений «добавить размер». */
    final Map<Integer, List<String>> specPhrases = new HashMap<>();

    SearchIndex(Catalog cat) {
        this.cat = cat;
        int m = 0;
        for (Catalog.Product p : cat.products()) m = Math.max(m, p.id);
        maxProduct = m;
        launchDay = new int[m + 1];
        discDay = new int[m + 1];
        popularity = new double[m + 1];
        Map<String, List<Integer>> raw = new TreeMap<>();
        for (Catalog.Product p : cat.products()) {
            launchDay[p.id] = (int) p.launchedOn.toEpochDay();
            discDay[p.id] = p.discontinuedOn == null ? Integer.MAX_VALUE : (int) p.discontinuedOn.toEpochDay();
            popularity[p.id] = p.popularity;
            bySku.put(norm(p.sku), p.id);
            byEan.put(p.ean13, p.id);
            String kind = norm(p.kind.nameRu);
            add(raw, kind, p.id);
            for (CategoryTree.Node n = p.category; n != null && n.level >= 3; n = n.parent) add(raw, norm(n.nameRu), p.id);
            String brand = norm(p.brand.name());
            add(raw, brand, p.id);
            add(raw, brand + " " + kind, p.id);
            if (p.display != null && !p.display.isBlank()) {
                String disp = norm(p.display);
                add(raw, disp, p.id);
                add(raw, brand + " " + disp, p.id);
            }
            List<String> sp = new ArrayList<>();
            for (Catalog.SpecValue v : p.specs) {
                String w = specWord(p, v);
                if (w == null) continue;
                String phrase = kind + " " + w;
                if (phrase.length() > 40) continue;
                add(raw, phrase, p.id);
                sp.add(phrase);
            }
            if (!sp.isEmpty()) specPhrases.put(p.id, sp);
        }
        for (Map.Entry<String, List<Integer>> e : raw.entrySet()) {
            Intent in = new Intent(intents.size(), e.getKey());
            List<Integer> ids = e.getValue();
            Integer[] arr = ids.toArray(new Integer[0]);
            Arrays.sort(arr, (a, b) -> popularity[a] != popularity[b] ? Double.compare(popularity[b], popularity[a])
                    : Integer.compare(a, b));
            in.products = new int[arr.length];
            in.launch = new int[arr.length];
            in.disc = new int[arr.length];
            for (int i = 0; i < arr.length; i++) {
                in.products[i] = arr[i];
                in.launch[i] = launchDay[arr[i]];
                in.disc[i] = discDay[arr[i]];
            }
            Arrays.sort(in.launch);
            Arrays.sort(in.disc);
            in.since = in.launch[0];
            in.sorted = in.products.clone();
            Arrays.sort(in.sorted);
            intents.add(in);
            byPhrase.put(in.phrase, in);
            for (String tok : in.phrase.split(" ")) if (latin(tok)) latinTokens.add(tok);
        }
        for (Intent in : intents) {
            put(byTranslit, QueryText.translit(in.phrase), in.id);
            String s = in.phrase;
            if (s.length() < 4) continue;
            for (int i = 0; i < s.length(); i++) addDelete(s.substring(0, i) + s.substring(i + 1), in.id);
        }
    }

    private static void add(Map<String, List<Integer>> raw, String phrase, int id) {
        if (phrase.isEmpty()) return;
        List<Integer> l = raw.computeIfAbsent(phrase, k -> new ArrayList<>());
        if (l.isEmpty() || l.getLast() != id) l.add(id);
    }

    private void addDelete(String d, int id) {
        put(deletes, d, id);
    }

    /** Значение словаря — id намерения или массив id (несколько фраз на ключ). */
    private static void put(Map<String, Object> m, String key, int id) {
        Object o = m.get(key);
        if (o == null) {
            m.put(key, id);
        } else if (o instanceof Integer x) {
            if (x != id) m.put(key, new int[]{x, id});
        } else {
            int[] a = (int[]) o;
            for (int v : a) if (v == id) return;
            int[] b = Arrays.copyOf(a, a.length + 1);
            b[a.length] = id;
            m.put(key, b);
        }
    }

    int intentCount() {
        return intents.size();
    }

    int deleteCount() {
        return deletes.size();
    }

    Intent intent(String normPhrase) {
        return byPhrase.get(normPhrase);
    }

    /** Фраза в индексе на сутки: у неё уже есть товар в каталоге (будущие товары движку не известны). */
    private Intent known(String phrase, int day) {
        Intent in = byPhrase.get(phrase);
        return in != null && in.since <= day ? in : null;
    }

    /** Нормализация: нижний регистр, «ё» → «е», без лишних пробелов. */
    static String norm(String s) {
        String x = s.toLowerCase(Locale.ROOT).replace('ё', 'е').strip();
        return x.indexOf("  ") >= 0 ? x.replaceAll(" +", " ") : x;
    }

    private static boolean latin(String tok) {
        for (int i = 0; i < tok.length(); i++) {
            char c = tok.charAt(i);
            if (c >= 'a' && c <= 'z') return true;
        }
        return false;
    }

    /**
     * Характеристика словами запроса: размер варианта (диагональ, память, объём, мощность…) — число и единица,
     * цвет и прочий текст варианта — как в карточке; {@code null} — такой характеристикой не ищут.
     */
    static String specWord(Catalog.Product p, Catalog.SpecValue v) {
        Kinds.Spec s = p.kind.spec(v.key());
        if (s == null || s.info == null) return null;
        boolean variant = s.level == Kinds.Level.VARIANT || s.size || v.key().equals("color");
        if (!variant || v.key().equals("compatible_model")) return null;
        if (v.num() != null) {
            String u = unitWord(s.info.unitRu());
            if (u == null) return null;
            return number(v.num()) + " " + u;
        }
        if (v.textRu() == null || v.textRu().isBlank() || v.textRu().length() > 20) return null;
        return norm(v.textRu());
    }

    static String unitWord(String unitRu) {
        if (unitRu == null || unitRu.isBlank()) return null;
        if (unitRu.equals("\"")) return "дюймов";
        return unitRu.toLowerCase(Locale.ROOT);
    }

    static String number(double v) {
        if (v == StrictMath.rint(v) && StrictMath.abs(v) < 1e9) return Long.toString((long) v);
        return String.format(Locale.ROOT, "%.1f", v).replace('.', ',');
    }

    // ---------------------------------------------------------------- движок

    /**
     * Разобрать запрос в сутки {@code day} (по Москве): индекс — только товары, уже появившиеся в каталоге, вес
     * кандидата исправления — сколько его товаров в продаже. {@code failUnit} — доля в [0, 1) под запрос,
     * {@code failShare} — с какой долей исправитель опечаток не справляется (пустая выдача).
     */
    Match match(String raw, int day, double failUnit, double failShare) {
        String q = norm(raw);
        Intent in = known(q, day);
        if (in != null) return new Match(q, NONE, in, 0, 0, false, false, false);
        if (q.length() == 10 && q.startsWith("kr") && digits(q, 2)) {
            Integer id = bySku.get(q);
            return new Match(q, NONE, null, id == null ? 0 : id, 0, false, false, false);
        }
        if (q.length() == 13 && digits(q, 0)) {
            Integer id = byEan.get(q);
            return new Match(q, NONE, null, id == null ? 0 : id, 0, false, false, false);
        }
        String base = q, suffix = "";
        long priceMax = 0;
        boolean cheap = false;
        int sp = q.lastIndexOf(" до ");
        if (sp > 0 && digits(q, sp + 4) && q.length() - (sp + 4) >= 3 && q.length() - (sp + 4) <= 7) {
            priceMax = Long.parseLong(q.substring(sp + 4));
            base = q.substring(0, sp);
            suffix = q.substring(sp);
        } else if (q.endsWith(" недорого") && q.length() > 9) {
            cheap = true;
            base = q.substring(0, q.length() - 9);
            suffix = " недорого";
        }
        in = known(base, day);
        if (in != null) return new Match(q, NONE, in, 0, priceMax, cheap, false, false);
        String lay = unlayout(base);
        if (lay != null && (in = known(lay, day)) != null) {
            return new Match(lay + suffix, LAYOUT, in, 0, priceMax, cheap, false, false);
        }
        in = best(null, byTranslit.get(base), null, day);
        if (in != null) return new Match(in.phrase + suffix, TRANSLIT, in, 0, priceMax, cheap, false, false);
        in = typo(base, day);
        if (in == null) return new Match(q, NONE, null, 0, 0, false, false, false);
        if (failUnit < failShare) return new Match(q, NONE, null, 0, 0, false, true, true);
        return new Match(in.phrase + suffix, TYPO, in, 0, priceMax, cheap, true, false);
    }

    private static boolean digits(String s, int from) {
        if (from >= s.length()) return false;
        for (int i = from; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    /** Набрано в латинской раскладке: слова не из словаря латиницей — обратно в кириллицу; {@code null} — нечего менять. */
    private String unlayout(String q) {
        boolean changed = false;
        StringBuilder sb = new StringBuilder(q.length());
        for (String tok : q.split(" ")) {
            if (!sb.isEmpty()) sb.append(' ');
            if (latinTokens.contains(tok) || !QueryText.hasLayoutChars(tok)) {
                sb.append(tok);
            } else {
                sb.append(QueryText.unlayout(tok));
                changed = true;
            }
        }
        return changed ? norm(sb.toString()) : null;
    }

    /** Ближайшая фраза индекса на расстоянии одной правки; {@code null} — нет. */
    Intent typo(String q, int day) {
        if (q.length() < 3) return null;
        Intent best = best(null, deletes.get(q), q, day);
        for (int i = 0; i < q.length(); i++) {
            String d = q.substring(0, i) + q.substring(i + 1);
            Intent in = byPhrase.get(d);
            if (in != null) best = pick(best, in, q, day);
            best = best(best, deletes.get(d), q, day);
        }
        return best;
    }

    /** Лучший из кандидатов словаря ({@code q == null} — без проверки расстояния). */
    private Intent best(Intent best, Object o, String q, int day) {
        if (o == null) return best;
        if (o instanceof Integer x) return pick(best, intents.get(x), q, day);
        for (int x : (int[]) o) best = pick(best, intents.get(x), q, day);
        return best;
    }

    /** Кандидат: известен в эти сутки; лучше — у кого больше товаров в продаже, при равенстве — по алфавиту. */
    private static Intent pick(Intent best, Intent in, String q, int day) {
        if (in.since > day || q != null && !oneEdit(q, in.phrase)) return best;
        if (best == null) return in;
        int a = found(in, day), b = found(best, day);
        return a > b || a == b && in.phrase.compareTo(best.phrase) < 0 ? in : best;
    }

    /** Расстояние Дамерау — Левенштейна (соседняя перестановка — одна правка) не больше 1. */
    static boolean oneEdit(String a, String b) {
        int la = a.length(), lb = b.length();
        if (Math.abs(la - lb) > 1) return false;
        int i = 0;
        while (i < la && i < lb && a.charAt(i) == b.charAt(i)) i++;
        if (i == la && i == lb) return true;
        if (la == lb) {
            if (a.substring(i + 1).equals(b.substring(i + 1))) return true;
            return i + 1 < la && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i)
                    && a.substring(i + 2).equals(b.substring(i + 2));
        }
        return la > lb ? a.substring(i + 1).equals(b.substring(i)) : a.substring(i).equals(b.substring(i + 1));
    }

    // ---------------------------------------------------------------- выдача

    boolean contains(Intent in, int productId) {
        return Arrays.binarySearch(in.sorted, productId) >= 0;
    }

    boolean alive(int productId, int day) {
        return launchDay[productId] <= day && day < discDay[productId];
    }

    /** Сколько товаров намерения в продаже в сутки {@code day} (по Москве). */
    static int found(Intent in, int day) {
        return upper(in.launch, day) - upper(in.disc, day);
    }

    /** Число элементов ≤ v в отсортированном массиве. */
    private static int upper(int[] a, int v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] <= v) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
