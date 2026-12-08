package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.RuCalendar;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static io.hammerhall.data.crp.world.Defs.RUB;

/**
 * Рубли напрямую — с 01.12.2026 (лицензия): пополнения и выводы по СБП (круглосуточно) и по реквизитам (рабочие дни,
 * банковские часы) из банков вне набора. Выводы — партиями каждые 30 минут с 09:00 до 21:00 по Москве; комиссия
 * вывода — 0,5 %, не меньше 30 ₽. Пополнение от 600 тыс. ₽ — ручная проверка (часы), изредка — отказ.
 */
final class Fiat {
    private final Exchange x;
    private final Pending<Ft> rows;
    private final RuCalendar cal = new RuCalendar();
    long nextId = 1;
    /** Расчётный счёт площадки (рубли); с лицензии — собственные 50 млн ₽ (покрывают доплаты маркетмейкерам). */
    long settlement;
    static final long OWN_RUB = 50_000_000_00L;
    long created;

    Fiat(Exchange x, TableSink sink) {
        this.x = x;
        this.rows = new Pending<>(sink);
    }

    final class Ft implements Pending.Row {
        long id;
        int user;
        boolean deposit;
        String rail;
        long amount, fee, detail, createdAt, completedAt = -1;
        String status = "pending", reason;
        boolean done;

        @Override
        public boolean done() {
            return done;
        }

        @Override
        public Object[] row() {
            boolean fin = done && completedAt < x.now;
            return new Object[]{id, x.users.get(user).id, deposit ? "deposit" : "withdrawal", rail, amount, fee, detail,
                    createdAt, fin ? completedAt : null, fin ? status : "pending", fin ? reason : null};
        }
    }

    static long fee(long amount) {
        return Math.max(Defs.FIAT_MIN_FEE_KOP, Math.ceilDiv(amount * Defs.FIAT_FEE_PPM, 1_000_000L));
    }

    /** Ближайшее рабочее время по реквизитам: рабочий день, 10:00–18:00 по Москве. */
    long bankHours(long t, Rng r) {
        LocalDateTime lt = Defs.mskDate(t).atStartOfDay();
        long mid = Defs.mskMidnight(lt.toLocalDate());
        LocalDate d = lt.toLocalDate();
        long within = t - mid;
        if (cal.isWorking(d) && within < 16 * 3_600) return Math.max(t + 1_800, mid + 10 * 3_600) + r.nextInt(3 * 3_600);
        do {
            d = d.plusDays(1);
        } while (!cal.isWorking(d));
        return Defs.mskMidnight(d) + 10 * 3_600 + r.nextInt(7 * 3_600);
    }

    /** Ближайшая партия вывода: :00 или :30 с 09:00 до 21:00 (по реквизитам — только в рабочие дни). */
    long batch(long t, boolean bankTransfer) {
        long s = Math.ceilDiv(t + 60, 1_800L) * 1_800L;
        for (int i = 0; i < 48 * 40; i++, s += 1_800) {
            LocalDate d = Defs.mskDate(s);
            long within = s - Defs.mskMidnight(d);
            if (within < 9 * 3_600 || within > 21 * 3_600) continue;
            if (bankTransfer && !cal.isWorking(d)) continue;
            return s;
        }
        return s;
    }

    /** Пополнение рублями (событие создания): итог — событием. */
    Ft deposit(int u, long amount, boolean sbp, User.Detail detail, long sec) {
        Ft f = new Ft();
        f.id = nextId++;
        f.user = u;
        f.deposit = true;
        f.rail = sbp ? "sbp" : "bank_transfer";
        f.amount = amount;
        f.fee = 0;
        f.detail = detail.id;
        f.createdAt = sec;
        Rng r = x.stream("fiat.deposit").at(f.id);
        long done = sbp ? sec + 3 + r.nextInt(120) : bankHours(sec, r);
        boolean reject = false;
        if (amount >= Defs.FIAT_REVIEW_KOP) {
            done += 3_600 + r.nextInt(20 * 3_600);
            reject = r.chance(0.05);
        }
        f.completedAt = done;
        f.status = reject ? "rejected" : "completed";
        f.reason = reject ? "review_rejected" : null;
        rows.add(f);
        created++;
        x.sim.at(Ev.of(done * 1000, Ev.MONEY, Ev.Rank.FIAT_DEPOSIT_DONE, () -> {
            if (f.status.equals("completed")) {
                x.wallet.credit(f.user, RUB, f.amount, f.completedAt, Wallet.FIAT_DEPOSIT, Wallet.REF_FIAT, f.id);
                settlement += f.amount;
            }
            f.done = true;
            x.aml.fiat(f);
            rows.flush();
        }).keyed(f.id));
        return f;
    }

    /** Вывод рублей (событие FIAT_WITHDRAW_REQUEST); null — не хватает доступного. */
    Ft withdraw(int u, long amount, boolean sbp, User.Detail detail, long sec) {
        long fee = fee(amount);
        if (x.wallet.available(u, RUB) < amount + fee) return null;
        Ft f = new Ft();
        f.id = nextId++;
        f.user = u;
        f.deposit = false;
        f.rail = sbp ? "sbp" : "bank_transfer";
        f.amount = amount;
        f.fee = fee;
        f.detail = detail.id;
        f.createdAt = sec;
        x.wallet.lock(u, RUB, amount + fee);
        f.completedAt = batch(sec, !sbp);
        f.status = "completed";
        rows.add(f);
        created++;
        x.sim.at(Ev.of(f.completedAt * 1000, Ev.MONEY, Ev.Rank.FIAT_WITHDRAW_FINAL, () -> {
            x.wallet.debitLocked(f.user, RUB, f.amount, f.completedAt, Wallet.FIAT_WITHDRAWAL, Wallet.REF_FIAT, f.id);
            x.wallet.debitLocked(f.user, RUB, f.fee, f.completedAt, Wallet.FIAT_FEE, Wallet.REF_FIAT, f.id);
            settlement -= f.amount;
            f.done = true;
            x.aml.fiat(f);
            rows.flush();
        }).keyed(f.id));
        return f;
    }

    void finish() throws IOException {
        rows.finish();
    }
}
