package io.hammerhall.data.hld.book;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Документ книги: шапка и строки проводок. Строится цепочкой и проводится {@link Journal#post} (или
 * {@link Journal#mass} — по одному или сводно за сутки, по профилю). Номер документа даёт книга при выпуске — по
 * порядку дат в серии юрлица и вида.
 */
public final class Doc {
    final int entity;
    final String kind;
    final LocalDate date;
    long eventAt;
    long postedAt;
    long createdAt;
    int cp, ct;
    long amount;
    long vat = Long.MIN_VALUE;
    int cur = 0;
    long curNano = Long.MIN_VALUE;
    String srcDataset, srcTable, srcKey;
    int authorKind; // 0 integration, 1 user, 2 routine
    int author;
    long corrects;
    int summary;
    String comment;
    int status; // 0 posted, 1 unposted, 2 deleted
    int flags; // события журнала: 1 — изменён после проведения, 2 — распроведён и проведён снова
    final List<Line> lines = new ArrayList<>(8);
    private int entry = 1;

    public static final int CHANGED = 1, REPOSTED = 2, PERIOD_REOPENED = 4;

    Doc(int entity, String kind, LocalDate date, long eventAt) {
        this.entity = entity;
        this.kind = kind;
        this.date = date;
        this.eventAt = eventAt;
        this.postedAt = eventAt;
        this.createdAt = eventAt;
    }

    // ---------------------------------------------------------------- шапка

    public Doc cp(int v) {
        cp = v;
        return this;
    }

    public Doc ct(int v) {
        ct = v;
        return this;
    }

    public Doc amount(long kop) {
        amount = kop;
        return this;
    }

    public Doc vat(long kop) {
        vat = kop;
        return this;
    }

    public Doc currency(String code, long nano) {
        cur = Currencies.index(code);
        curNano = nano;
        return this;
    }

    public Doc src(String dataset, String table, String key) {
        srcDataset = dataset;
        srcTable = table;
        srcKey = key;
        return this;
    }

    /** Источник — строка соседа (набор, таблица, id). */
    public Doc src(String dataset, String table, long id) {
        return src(dataset, table, Long.toString(id));
    }

    /**
     * Сводный документ по замыслу (сутки банка, биржи, склада, реестр эквайринга): источник — таблица соседа без ключа,
     * {@code count} — за сколько строк источника.
     */
    public Doc summaryOf(String dataset, String table, int count) {
        if (count <= 0) throw new IllegalArgumentException("сводный без строк источника: " + dataset + " " + table);
        summary = count;
        return src(dataset, table, null);
    }

    public Doc posted(long at) {
        postedAt = at;
        return this;
    }

    public Doc created(long at) {
        createdAt = at;
        return this;
    }

    public Doc user(int employeeId) {
        authorKind = 1;
        author = employeeId;
        return this;
    }

    public Doc routine() {
        authorKind = 2;
        return this;
    }

    public Doc corrects(long tempId) {
        corrects = tempId;
        return this;
    }

    public Doc comment(String c) {
        comment = c;
        return this;
    }

    public Doc flags(int f) {
        flags |= f;
        return this;
    }

    public Doc status(int s) {
        status = s;
        return this;
    }

    // ---------------------------------------------------------------- строки

    /** Начать следующую проводку (у проводки одна сторона — одна строка). */
    public Doc next() {
        entry++;
        return this;
    }

    public Line dr(String account, long kop) {
        Line l = new Line(entry, account, true, kop);
        lines.add(l);
        return l;
    }

    public Line cr(String account, long kop) {
        Line l = new Line(entry, account, false, kop);
        lines.add(l);
        return l;
    }

    /** Простая проводка Дт — Кт одной суммой; следующая — новая проводка. */
    public Doc pair(String debit, String credit, long kop, int item) {
        if (kop == 0) return this;
        dr(debit, kop).item(item);
        cr(credit, kop).item(item);
        return next();
    }

    /**
     * Разбить строки текущей (единственной) проводки на простые пары Дт — Кт (у ввода остатков сторон много): дебеты и
     * кредиты по порядку, каждая пара — меньшая из остатков сумм. Валютные и количественные строки не делятся.
     */
    public Doc pairUp() {
        List<Line> dr = new java.util.ArrayList<>(), cr = new java.util.ArrayList<>();
        for (Line l : lines) {
            if (l.amount < 0) throw new IllegalStateException("pairUp: отрицательная строка " + l.account());
            if (l.amount > 0) (l.debit ? dr : cr).add(l);
        }
        lines.clear();
        int i = 0, k = 0, e = 1;
        long rd = dr.isEmpty() ? 0 : dr.get(0).amount, rc = cr.isEmpty() ? 0 : cr.get(0).amount;
        while (i < dr.size() && k < cr.size()) {
            long x = Math.min(rd, rc);
            lines.add(piece(dr.get(i), e, x));
            lines.add(piece(cr.get(k), e, x));
            e++;
            rd -= x;
            rc -= x;
            if (rd == 0 && ++i < dr.size()) rd = dr.get(i).amount;
            if (rc == 0 && ++k < cr.size()) rc = cr.get(k).amount;
        }
        if (i < dr.size() || k < cr.size()) throw new IllegalStateException("pairUp: Дт ≠ Кт у " + kind + " " + date);
        entry = e;
        return this;
    }

    private static Line piece(Line l, int entry, long amount) {
        if (amount != l.amount && (l.curNano != 0 || l.hasQty)) throw new IllegalStateException("pairUp: делится валютная строка " + l.account());
        Line c = new Line();
        c.entry = entry;
        c.acc = l.acc;
        c.debit = l.debit;
        c.amount = amount;
        c.cur = l.cur;
        c.curNano = l.curNano;
        c.qtyMilli = l.qtyMilli;
        c.hasQty = l.hasQty;
        c.cp = l.cp;
        c.ct = l.ct;
        c.ou = l.ou;
        c.emp = l.emp;
        c.item = l.item;
        c.asset = l.asset;
        c.ic = l.ic;
        c.srcDataset = l.srcDataset;
        c.srcTable = l.srcTable;
        c.key = l.key;
        return c;
    }

    public int entity() {
        return entity;
    }

    public String kind() {
        return kind;
    }

    public LocalDate date() {
        return date;
    }

    public List<Line> lines() {
        return lines;
    }

    public long postedAt() {
        return postedAt;
    }

    public long eventAt() {
        return eventAt;
    }

    public long amount() {
        return amount;
    }
}
