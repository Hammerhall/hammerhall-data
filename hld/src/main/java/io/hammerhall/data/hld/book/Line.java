package io.hammerhall.data.hld.book;

import io.hammerhall.data.hld.model.Chart;

/**
 * Строка проводки: счёт, сторона, сумма в копейках, валюта и сумма в ней (в стомиллионных долях единицы — хватает и
 * криптовалюте), количество (в тысячных), субконто. Пустое субконто — 0.
 */
public final class Line {
    int entry;
    int acc;
    boolean debit;
    long amount;
    int cur = -1;
    long curNano;
    long qtyMilli;
    boolean hasQty;
    int cp, ct, ou, emp, item, asset, ic;
    // источник строки — строка соседа (набор, таблица, id): заказ у оплаты, товар у поступления, продавец у реализации
    String srcDataset, srcTable, key;

    Line(int entry, String account, boolean debit, long amount) {
        this.entry = entry;
        this.acc = Chart.index(account);
        this.debit = debit;
        this.amount = amount;
    }

    Line() {
    }

    public Line cp(int v) {
        cp = v;
        return this;
    }

    public Line ct(int v) {
        ct = v;
        return this;
    }

    public Line ou(int v) {
        ou = v;
        return this;
    }

    public Line emp(int v) {
        emp = v;
        return this;
    }

    public Line item(int v) {
        item = v;
        return this;
    }

    public Line asset(int v) {
        asset = v;
        return this;
    }

    /** Партнёр ВГО — юрлицо группы. */
    public Line ic(int v) {
        ic = v;
        return this;
    }

    /** Валюта и сумма в ней, в стомиллионных долях единицы. */
    public Line cur(String code, long nano) {
        cur = Currencies.index(code);
        curNano = nano;
        return this;
    }

    public Line qty(long milli) {
        qtyMilli = milli;
        hasQty = true;
        return this;
    }

    /** Источник строки: набор ({@code sto-data-v1}), таблица, id строки. */
    public Line src(String dataset, String table, long id) {
        srcDataset = dataset;
        srcTable = table;
        key = Long.toString(id);
        return this;
    }

    public String account() {
        return Chart.code(acc);
    }

    public boolean debit() {
        return debit;
    }

    public long amount() {
        return amount;
    }

    public int entry() {
        return entry;
    }

    public int cp() {
        return cp;
    }

    public int ic() {
        return ic;
    }

    public int ou() {
        return ou;
    }

    public int emp() {
        return emp;
    }

    public int item() {
        return item;
    }

    public int asset() {
        return asset;
    }

    public long curNano() {
        return curNano;
    }

    public int cur() {
        return cur;
    }

    public long qtyMilli() {
        return qtyMilli;
    }

    public boolean hasQty() {
        return hasQty;
    }

    public int ct() {
        return ct;
    }

    public String srcDataset() {
        return srcDataset;
    }

    public String srcTable() {
        return srcTable;
    }

    public String key() {
        return key;
    }
}
