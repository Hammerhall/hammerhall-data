package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.money.Money;
import io.hammerhall.data.core.money.Tax;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.model.Fx;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.people.Staff;

import java.time.LocalDate;

/** Общее у обработчиков соседей: книга, справочники, курсы, даты. */
abstract class Base {
    static final int I01 = Items.id("I01"), I02 = Items.id("I02"), I03 = Items.id("I03"), I04 = Items.id("I04"),
            I05 = Items.id("I05"), I06 = Items.id("I06"), I07 = Items.id("I07"), I09 = Items.id("I09"), I10 = Items.id("I10"),
            I11 = Items.id("I11"), I16 = Items.id("I16"), E06 = Items.id("E06"), E07 = Items.id("E07"), E08 = Items.id("E08"),
            E09 = Items.id("E09"), E10 = Items.id("E10"), E11 = Items.id("E11"), E14 = Items.id("E14"), E15 = Items.id("E15"),
            E16 = Items.id("E16"), E18 = Items.id("E18"), E21 = Items.id("E21"), E26 = Items.id("E26"), E27 = Items.id("E27"),
            E30 = Items.id("E30"), C01 = Items.id("C01"), C02 = Items.id("C02"), C12 = Items.id("C12"), C15 = Items.id("C15");

    final GenContext ctx;
    final Journal j;
    final Flows flows;
    final Refs refs;
    final Staff staff;
    final Fx fx;

    Base(GenContext ctx) {
        this.ctx = ctx;
        this.j = ctx.get(Journal.KEY);
        this.flows = ctx.get(Flows.KEY);
        this.refs = ctx.get(Refs.KEY);
        this.staff = ctx.get(Staff.KEY);
        this.fx = ctx.get(Fx.KEY);
    }

    abstract void run() throws java.io.IOException;

    /** Учётная дата события (по Москве); раньше книги — 30.09.2025 (вступительные остатки). */
    static LocalDate day(long epochSecond) {
        LocalDate d = Journal.date(epochSecond);
        return d.isBefore(Journal.DAY0) ? Journal.DAY0 : d;
    }

    /** Момент события не раньше начала книги. */
    static long at(long epochSecond) {
        long min = Journal.at(Journal.DAY0, 12, 0);
        return Math.max(min, epochSecond);
    }

    static int vat(LocalDate d) {
        return Tax.vatRate(d);
    }

    static long vatIn(long gross, int rate) {
        return Money.vatIncluded(gross, rate);
    }

    static long pct(long kop, long basisPoints) {
        return Money.mulDiv(kop, basisPoints, 10_000);
    }

    /** Событие в окне книги (не позже конца августа 2027 по Москве). */
    static boolean inBook(long epochSecond) {
        return epochSecond < ctxNow();
    }

    /**
     * Граница событий соседей в книге — полночь 01.09.2027 по Москве (31.08.2027 21:00 UTC): последние сутки книги —
     * 31.08; события первых трёх часов 01.09 до «сейчас» (03:00 по Москве) попадут в ночные пакеты следующих суток.
     */
    static long ctxNow() {
        return BOOK_END;
    }

    private static final long BOOK_END = Journal.at(LocalDate.of(2027, 9, 1), 0, 0);
}
