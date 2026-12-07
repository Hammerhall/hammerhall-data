package io.hammerhall.data.bnk.life.linked;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.model.Linked;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Платежи связанных наборов в банке: оплата заказа «Кременъ», подписки и проката
 * «Свартальвхейма», брони авиа, покупки в веб-магазине «Вигрида», заказа билетов или абонементов клуба лиги «Девять
 * миров» — ровно на сумму и в момент источника, ключ источника — в {@code reference}.
 * <ul>
 *   <li>картой — покупка в точке набора; неудачная оплата картой — отклонённая операция; по СБП — C2B в точку;
 *       неудачная по СБП — в банке следа нет;</li>
 *   <li>возврат (и оспаривание покупки «Вигрида») — на карту (возврат по покупке) или, если платили по СБП,
 *       поступлением от точки; у билетов — без сервисного сбора, как в источнике;</li>
 *   <li>авиа у иностранных банков — в валюте счёта по курсу дня, рубли источника — в {@code original_amount};</li>
 *   <li>платёж — динамическое событие в момент источника: не хватает своих денег — сначала пополнение «себе из
 *       другого банка», затем платёж (движок исполняет их подряд), поэтому движок связанный платёж не отклоняет;</li>
 *   <li>заложено малой долей: операция в «Кременъ» с опечаткой в номере заказа (такого заказа нет), поздний возврат.</li>
 * </ul>
 * Карта для оплаты — действующая карта основного счёта; если в момент платежа такой нет, в фазе {@code open}
 * выпускается виртуальная (для онлайн-покупок) — в день первого такого платежа.
 */
public final class LinkedPayments implements Behavior {
    /** Заложено: операция в «Кременъ» с номером заказа, которого в источнике нет (цифра удвоена). */
    public static final String PLANT_TYPO = "bnk.linked.store_ref_typo";
    /** Заложено: возврат «Кременъ» в банке позже решения магазина на 30–75 дней. */
    public static final String PLANT_LATE = "bnk.linked.late_refund";
    static final double TYPO_SHARE = 0.002;
    static final double LATE_SHARE = 0.01;
    static final String[] DECLINES = {"invalid_cvv", "limit_exceeded", "suspected_fraud", "merchant_declined"};
    static final double[] DECLINE_W = {40, 25, 15, 20};

    @Override
    public String name() {
        return "linked";
    }

    /** Нужна ли карта: оплата картой (у авиа — всегда картой). */
    static boolean byCard(Linked l) {
        return l.kind().equals("pay") && (l.source().equals("air") || l.method().equals("card"));
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Client cl = c.client;
        if (cl.linked.isEmpty()) return;
        Plan.Acc main = p.main();
        if (main == null) return;
        long start = c.period().startEpoch();
        long end = c.period().nowEpoch();
        for (int guard = 0; guard < 4; guard++) {
            LocalDate first = null;
            for (Linked l : cl.linked) {
                if (!byCard(l) || l.at() < start || l.at() >= end) continue;
                LocalDate day = c.day(l.at());
                if (!main.openOn(day) || !inLife(c, day)) continue;
                if (p.cardAt(main, l.at(), day, true) == null) {
                    first = day;
                    break;
                }
            }
            if (first == null) return;
            Rng r = c.rng("linked.card", first);
            String scheme = c.bank.schemes().getFirst();
            LocalDate expires = YearMonth.from(first.plusYears(3)).atEndOfMonth();
            p.card(main, scheme, pan(scheme, r), true, first, expires, null, null, null);
        }
    }

    static String pan(String scheme, Rng r) {
        String head = switch (scheme) {
            case "mir" -> "2200";
            case "visa" -> "4" + (100 + r.nextInt(900));
            case "unionpay" -> "62" + (10 + r.nextInt(90));
            default -> "5" + (100 + r.nextInt(900));
        };
        return head + " **** **** " + String.format("%04d", r.nextInt(10_000));
    }

    static boolean inLife(ClientLife c, LocalDate day) {
        return !day.isBefore(c.from()) && day.isBefore(c.toExclusive());
    }

    /** Оплата источника в банке: жетон операции (или перевода C2B) — известен после исполнения. */
    static final class Paid {
        final Linked src;
        int token = -1;
        boolean sbp;
        /** Уже отменена или возвращена целиком (по плану) — второй раз не берётся. */
        long planned;

        Paid(Linked src) {
            this.src = src;
        }
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Client cl = c.client;
        if (cl.linked.isEmpty()) return;
        LinkedStats stats = LinkedStats.of(c.ctx);
        long[] n = stats.fresh(cl.id);
        Plan.Acc main = p.main();
        if (main == null) {
            n[LinkedStats.NO_ACCOUNT] += cl.linked.size();
            return;
        }
        long start = c.period().startEpoch();
        long end = c.period().nowEpoch();
        // оплаты по ключу источника — для возвратов (у заказа «Кременъ» бывает несколько попыток оплаты)
        Map<String, List<Paid>> paid = new HashMap<>();
        for (Linked l : cl.linked) {
            LocalDate day = c.day(l.at());
            if (l.at() < start || l.at() >= end || !inLife(c, day) || !main.openOn(day)) {
                n[LinkedStats.OUTSIDE]++;
                continue;
            }
            Merchant m = merchant(c.world, l);
            String key = l.source() + "/" + l.reference();
            boolean audited = audited(l);
            if (l.kind().equals("pay")) {
                if (!l.ok()) {
                    if (!byCard(l)) {
                        n[LinkedStats.FAILED_SBP]++;
                        continue;
                    }
                    n[LinkedStats.EXPECTED_DECLINED]++;
                    if (audited) stats.expect(cl.id, LinkedStats.opRow(main.id(), m.id(), "purchase", "declined",
                            l.amountRub(), "RUB", null, l.at(), l.reference()));
                    declined(c, p, stats, n, main, m, l);
                    continue;
                }
                n[LinkedStats.EXPECTED_OK]++;
                if (audited) {
                    stats.expect(cl.id, byCard(l)
                            ? LinkedStats.opRow(main.id(), m.id(), "purchase", "approved", l.amountRub(), "RUB", null,
                            l.at(), l.reference())
                            : LinkedStats.transferRow(main.id(), m.id(), "c2b", "completed", l.amountRub(), "RUB", l.at(),
                            l.at(), l.reference()));
                }
                Paid pd = new Paid(l);
                paid.computeIfAbsent(key, k -> new ArrayList<>()).add(pd);
                pay(c, p, stats, n, main, m, l, pd);
            } else {
                // оплата, к которой относится возврат или отмена: у заказа их бывает несколько (серия мелких
                // авторизаций, затем отмена заказа) — сначала та же сумма и не погашенная, потом любая не погашенная
                Paid parent = null;
                List<Paid> cand = paid.get(key);
                if (cand != null) {
                    for (Paid x : cand) {
                        if (x.src.at() <= l.at() && x.planned + l.amountRub() <= x.src.amountRub()
                                && x.src.amountRub() == l.amountRub()) parent = x;
                    }
                    if (parent == null) {
                        for (Paid x : cand) {
                            if (x.src.at() <= l.at() && x.planned + l.amountRub() <= x.src.amountRub()) parent = x;
                        }
                    }
                    if (parent == null) for (Paid x : cand) if (x.src.at() <= l.at()) parent = x;
                }
                if (parent != null) parent.planned += l.amountRub();
                if (parent == null) {
                    n[LinkedStats.ORPHAN_REFUND]++;
                    continue;
                }
                long at = l.at();
                if (l.source().equals("store") && isNumber(l.reference())) {
                    Rng r = c.rng("linked.late", day);
                    if (r.chance(LATE_SHARE)) {
                        long late = at + 86_400L * (30 + r.nextInt(46));
                        if (late < end && c.day(late).isBefore(c.toExclusive()) && main.openOn(c.day(late))) {
                            at = late;
                            c.ctx.planted().add(PLANT_LATE, Long.parseLong(l.reference()));
                        }
                    }
                }
                n[LinkedStats.EXPECTED_OK]++;
                if (audited) {
                    stats.expect(cl.id, parent.sbp
                            ? LinkedStats.transferRow(main.id(), m.id(), "refund", "completed", l.amountRub(), "RUB", at,
                            at, l.reference())
                            : LinkedStats.opRow(main.id(), m.id(), "refund", "approved", l.amountRub(), "RUB", null, at,
                            l.reference()));
                }
                refund(c, p, stats, n, main, m, l, parent, at);
            }
        }
    }

    static Merchant merchant(World w, Linked l) {
        return switch (l.source()) {
            case "store" -> w.kremen();
            case "movie" -> w.cinema();
            case "air" -> w.airline();
            case "game" -> w.game();
            case "sport" -> w.club(l.club(), l.boxOffice());
            default -> throw new IllegalArgumentException("источник " + l.source());
        };
    }

    /** Платёж игры или лиги («Вигрид», «Девять миров»): строки в банке сверяет {@link LinkedStats#check} — каждая ровно раз. */
    static boolean audited(Linked l) {
        return l.source().equals("game") || l.source().equals("sport");
    }

    static boolean isNumber(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    /** Сумма источника в валюте счёта (рубли — как есть). */
    static long inAccountCurrency(ClientLife c, Plan.Acc acc, Linked l) {
        return acc.currency().equals("RUB") ? l.amountRub()
                : c.world.convert(l.amountRub(), "RUB", acc.currency(), c.day(l.at()));
    }

    /** Пополнение «себе из другого банка», если собственных денег (с лимитом) меньше {@code need}. */
    static boolean topUp(ClientLife c, Plan p, long at, Plan.Acc acc, long have, long need) {
        if (have >= need) return false;
        long step = World.wholeUnits(acc.currency()) ? 100_000 : acc.currency().equals("RUB") ? 100_000 : 10_000;
        long amount = ((need - have + step - 1) / step) * step;
        String rail = c.bank.home() ? "sbp" : c.bank.domesticRail();
        Client cl = c.client;
        p.income(at, acc, 0, null, cl.firstName + " " + cl.lastName.charAt(0) + ".", amount, "income", rail, null);
        return true;
    }

    private void pay(ClientLife c, Plan p, LinkedStats stats, long[] n, Plan.Acc main, Merchant m, Linked l, Paid pd) {
        long amount = inAccountCurrency(c, main, l);
        boolean foreign = !main.currency().equals("RUB");
        String ref = l.reference();
        if (l.source().equals("store") && byCard(l) && isNumber(ref) && ref.length() >= 7) {
            Rng r = c.rng("linked.typo", c.day(l.at()));
            if (r.chance(TYPO_SHARE)) {
                int i = r.nextInt(ref.length());
                ref = ref.substring(0, i + 1) + ref.charAt(i) + ref.substring(i + 1);
                c.ctx.planted().add(PLANT_TYPO, Long.parseLong(ref));
            }
        }
        final String reference = ref;
        long clientId = c.client.id;
        if (!byCard(l)) {
            pd.sbp = true;
            p.dynamic(l.at(), (v, plan) -> {
                if (topUp(c, plan, v.at(), main, v.balance(main) + main.limit(), amount)) n[LinkedStats.TOP_UPS]++;
                pd.token = plan.c2b(v.at(), main, m, amount, reference);
                verify(plan, v.at(), pd.token, n, stats, clientId, "C2B " + reference + " отклонён");
            });
            return;
        }
        LocalDate day = c.day(l.at());
        Plan.Card card = p.cardAt(main, l.at(), day, true);
        if (card == null) {
            stats.problem(clientId, "нет карты для оплаты " + reference);
            return;
        }
        p.dynamic(l.at(), (v, plan) -> {
            if (topUp(c, plan, v.at(), main, v.balance(main) + main.limit(), amount)) n[LinkedStats.TOP_UPS]++;
            pd.token = plan.purchase(v.at(), card, m, amount, foreign ? l.amountRub() : 0, foreign ? "RUB" : null, reference);
            verify(plan, v.at(), pd.token, n, stats, clientId, "покупка " + reference + " отклонена");
        });
    }

    private void declined(ClientLife c, Plan p, LinkedStats stats, long[] n, Plan.Acc main, Merchant m, Linked l) {
        LocalDate day = c.day(l.at());
        Plan.Card card = p.cardAt(main, l.at(), day, true);
        long clientId = c.client.id;
        if (card == null) {
            stats.problem(clientId, "нет карты для отказа " + l.reference());
            return;
        }
        long amount = inAccountCurrency(c, main, l);
        Rng r = c.rng("linked.decline", day);
        String other = DECLINES[r.weighted(DECLINE_W)];
        p.dynamic(l.at(), (v, plan) -> {
            String reason = v.balance(main) + main.limit() < amount ? "insufficient_funds" : other;
            int t = plan.declined(v.at(), card, m, amount, reason, l.reference());
            plan.dynamic(v.at(), (v2, plan2) -> {
                if (!v2.approved(t)) n[LinkedStats.PLACED_DECLINED]++;
            });
        });
    }

    private void refund(ClientLife c, Plan p, LinkedStats stats, long[] n, Plan.Acc main, Merchant m, Linked l,
                        Paid parent, long at) {
        long amount = inAccountCurrency(c, main, l);
        long clientId = c.client.id;
        p.dynamic(at, (v, plan) -> {
            if (parent.token < 0 || !v.approved(parent.token)) {
                stats.problem(clientId, "возврат " + l.reference() + ": оплаты в банке нет");
                return;
            }
            // отмена заказа после оплаты картой (people: kind = reversal) — отмена операции целиком
            int t = l.kind().equals("reversal") && !parent.sbp ? plan.reversal(v.at(), parent.token)
                    : parent.sbp ? plan.c2bRefund(v.at(), main, m, amount, l.reference())
                    : plan.refund(v.at(), parent.token, amount, l.reference());
            verify(plan, v.at(), t, n, stats, clientId, "возврат " + l.reference() + " не лёг");
        });
    }

    /**
     * Проверка после исполнения: дети динамического события исполняются по порядку создания после него, поэтому
     * проверка — ещё одно динамическое событие в тот же момент, созданное следом за платежом.
     */
    static void verify(Plan plan, long at, int token, long[] n, LinkedStats stats, long clientId, String problem) {
        plan.dynamic(at, (v, p) -> {
            if (v.approved(token)) n[LinkedStats.PLACED_OK]++;
            else stats.problem(clientId, problem);
        });
    }
}
