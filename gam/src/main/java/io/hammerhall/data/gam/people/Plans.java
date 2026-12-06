package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.world.Geo;
import io.hammerhall.data.gam.world.World;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Планы покупок и смен ника — до прогона по времени, от ключа игрока: платят ≈ 3 % учётных записей (10 % платящих —
 * «киты»: большие пакеты, ≈ 55 % выручки), покупки — в активные дни игрока вечером по местному времени. Отказы, возвраты,
 * оспаривания и заложенные двойные платежи — тоже здесь; решение о возврате (хватает ли рун) — в прогоне.
 */
public final class Plans {
    /**
     * Покупка: id (по созданию), игрок, предложение, канал, способ, валюта, сумма (сотые), ключ идемпотентности, чек
     * платформы, создана, завершена, статус по плану ({@code succeeded}, {@code failed}, {@code chargeback}), момент
     * оспаривания, момент просьбы о возврате (0 — нет), заложенное (двойное начисление, двойное списание — id первой).
     */
    public static final class Purchase {
        public int id;
        public int player, offer;
        public String channel, method, currency;
        public long amount;
        public String key, receipt;
        public long created, completed;
        public String status;
        public long chargebackAt, refundAskAt;
        public boolean doubleGrant;
        public int duplicateOf;
        /** Смена ника, оплаченная рунами этой покупки (id смены; 0 — нет). */
        public int renameId;
    }

    /** Смена ника: id (по моменту), игрок, было, стало, когда, платная (руны — от покупки {@code purchase}). */
    public record Rename(int id, int player, String oldNick, String newNick, long at, boolean paid, int purchase) {
    }

    private Plans() {
    }

    static final double PAYER_SHARE = 0.044;

    /** Ступени пакетов по типу плательщика: мелкий, средний, «кит». */
    static final double[][] TIER_W = {{55, 35, 10, 0, 0, 0}, {24, 30, 27, 15, 4, 0}, {6, 8, 14, 24, 22, 26}};
    /** Покупок за жизнь (в окне — сколько успеет): мелкий 1–6, средний 6–18, «кит» 7–19. */
    static final int[][] COUNT = {{1, 6}, {6, 18}, {7, 19}};
    static final double[] HOUR_W = {2, 1, 0.5, 0.2, 0.1, 0.1, 0.2, 0.4, 0.8, 1, 1.2, 1.4, 1.6, 1.7, 1.8, 2, 2.4, 3, 3.6, 4.2,
            4.8, 5, 4.5, 3.4};

    static long localToEpoch(long epochDay, int secOfDay, ZoneId z) {
        LocalDateTime t = LocalDate.ofEpochDay(epochDay).atStartOfDay().plusSeconds(secOfDay);
        return t.atZone(z).toEpochSecond();
    }

    static String hex(Rng r, int bytes) {
        byte[] b = new byte[bytes];
        for (int i = 0; i < bytes; i++) b[i] = (byte) r.nextInt(256);
        return HexFormat.of().formatHex(b);
    }

    /** Предложение пакета ступени: первая покупка — вдвое, на распродаже — пакет распродажи. */
    static int packOffer(World w, int tier, boolean first, long t) {
        if (first) return 6 + tier;
        World.Event sale = w.eventAt("sale", t);
        if (sale != null) {
            for (World.Offer o : w.offers) {
                if (o.kind().equals("runes") && o.tier() == tier && o.end() != null && o.onSale(t)) return o.id();
            }
        }
        return tier;
    }

    /** Набор в продаже на момент (месяца, героя, праздника); 0 — нет. */
    static int bundleOffer(World w, Rng r, long t) {
        List<Integer> on = new ArrayList<>();
        for (World.Offer o : w.offers) if (o.kind().equals("bundle") && o.onSale(t)) on.add(o.id());
        return on.isEmpty() ? 0 : on.get(r.nextInt(on.size()));
    }

    /** Цена предложения в валюте на дату (сотые). */
    static long price(World w, int offer, String cur, long t) {
        LocalDate d = LocalDate.ofEpochDay(Math.floorDiv(t, World.DAY));
        long best = -1;
        LocalDate bestFrom = null;
        for (World.Price p : w.prices) {
            if (p.offerId() != offer || !p.currency().equals(cur) || p.from().isAfter(d)) continue;
            if (bestFrom == null || p.from().isAfter(bestFrom)) {
                bestFrom = p.from();
                best = p.minor();
            }
        }
        if (best < 0) throw new IllegalStateException("нет цены предложения " + offer + " в " + cur + " на " + d);
        return best;
    }

    /**
     * Платёж: канал и способ по устройству и стране. Платформа — у игрока с консолью или телефоном на момент
     * (75 %); СБП — только рубли.
     */
    static void payment(Purchase p, People ppl, int i, Rng r, String cur) {
        int platform = 0;
        for (int d = ppl.devStart[i]; d < ppl.devStart[i + 1]; d++) if (ppl.devFrom[d] <= p.created) platform = ppl.devPlatform[d];
        if ((platform == 1 || platform == 2) && r.chance(0.75)) {
            p.channel = "platform";
            p.method = "platform";
            p.receipt = (platform == 1 ? "CN-" : "MB-") + hex(r, 10).toUpperCase(java.util.Locale.ROOT);
        } else {
            p.channel = "web";
            p.method = cur.equals("RUB") ? (r.chance(0.62) ? "card" : r.chance(0.79) ? "sbp" : "wallet") : (r.chance(0.8) ? "card" : "wallet");
        }
    }

    /** Отказ платежа по способу. */
    static boolean fails(Rng r, String method) {
        return r.chance(switch (method) {
            case "card" -> 0.07;
            case "sbp" -> 0.03;
            case "wallet" -> 0.04;
            default -> 0.02;
        });
    }

    /** Активные местные дни игрока до среза, удаления и конца жизни. */
    static List<Long> activeDays(People ppl, int i, Activity act, long now) {
        List<Long> out = new ArrayList<>();
        ZoneId z = ppl.zones.get(ppl.zone[i]);
        long end = Math.min(now, ppl.deleted[i]);
        long lastDay = io.hammerhall.data.core.time.Period.localDate(end - 1, z).toEpochDay();
        for (long d = ppl.day0[i]; d <= lastDay; d = act.nextActive(i + 1, ppl.day0[i], ppl.life[i], ppl.base[i], d, lastDay)) {
            out.add(d);
            if (d < 0) break;
        }
        out.removeIf(x -> x < 0);
        return out;
    }

    /** Покупки плательщиков и мошенников; список — по моменту создания, id выданы. */
    static void purchases(People ppl, World w, Activity act, RandomStreams rs, long now) {
        RandomStreams.Stream st = rs.stream("people.purchases");
        List<Purchase> out = new ArrayList<>();
        for (int i = 0; i < ppl.n; i++) {
            if (ppl.planted[i] == People.GIFT_FRAUD) {
                fraud(ppl, w, i, st.at(i + 1, 7), out, now);
                continue;
            }
            int type = ppl.payer[i];
            if (type == 0) continue;
            Rng r = st.at(i + 1);
            List<Long> days = activeDays(ppl, i, act, now);
            if (days.isEmpty()) continue;
            int k = Math.min(days.size(), COUNT[type - 1][0] + r.nextInt(COUNT[type - 1][1] - COUNT[type - 1][0] + 1));
            // дни покупок: первая — в первые активные дни чаще, остальные — равномерно
            java.util.TreeSet<Long> chosen = new java.util.TreeSet<>();
            chosen.add(days.get(Math.min(days.size() - 1, (int) (r.nextDouble() * r.nextDouble() * days.size()))));
            while (chosen.size() < k) chosen.add(days.get(r.nextInt(days.size())));
            ZoneId z = ppl.zones.get(ppl.zone[i]);
            String cur = Geo.currency(ppl.countries.get(ppl.country[i]));
            boolean first = true;
            for (long day : chosen) {
                int sec = r.weighted(HOUR_W) * 3600 + r.nextInt(3600);
                long t = localToEpoch(day, sec, z);
                if (t <= ppl.created[i] + 60) t = ppl.created[i] + 60 + r.nextInt(3600);
                if (t >= now - 600 || t >= ppl.deleted[i] || t < World.epoch(World.GRID0)) continue;
                int offer;
                int bundle = type > 1 && r.chance(0.2) ? bundleOffer(w, r, t) : 0;
                if (bundle != 0) offer = bundle;
                else offer = packOffer(w, 1 + r.weighted(TIER_W[type - 1]), first, t);
                Purchase p = base(ppl, w, i, r, offer, cur, t);
                out.add(p);
                if (p.status.equals("failed")) {
                    // повтор через 1–5 минут — новым платежом
                    if (r.chance(0.6)) {
                        Purchase q = base(ppl, w, i, r, offer, cur, t + 60 + r.nextInt(240));
                        if (q.created < now - 600) out.add(q);
                        if (q.status.equals("failed")) continue;
                    } else {
                        continue;
                    }
                }
                first = false;
            }
        }
        out.sort((a, b) -> a.created != b.created ? Long.compare(a.created, b.created) : Integer.compare(a.player, b.player));
        // заложенное: двойное списание — второй платёж с тем же ключом через секунды; двойное начисление по чеку
        RandomStreams.Stream pl = rs.stream("people.purchases.planted");
        List<Purchase> all = new ArrayList<>();
        for (Purchase p : out) {
            all.add(p);
            Rng r = pl.at(p.player, p.created);
            boolean ok = p.status.equals("succeeded");
            if (ok && p.method.equals("card") && r.chance(0.004)) {
                Purchase d = copy(p);
                d.created = p.created + 1 + r.nextInt(40);
                d.completed = d.created + 3 + r.nextInt(20);
                d.duplicateOf = -1;
                d.refundAskAt = r.chance(0.92) ? d.completed + (1 + r.nextInt(3)) * (long) World.DAY + r.nextInt(3600) : 0;
                if (d.completed < now - 600) all.add(d);
            }
            if (ok && p.method.equals("platform") && r.chance(0.003)) p.doubleGrant = true;
        }
        // хотя бы по одному: двойное начисление, двойное списание, оспаривание (в любом профиле)
        Purchase grant = null, charge = null, dispute = null;
        boolean anyGrant = false, anyCharge = false, anyDispute = false;
        for (Purchase x : all) {
            anyGrant |= x.doubleGrant;
            anyCharge |= x.duplicateOf == -1;
            anyDispute |= x.status.equals("chargeback");
            boolean ok = x.status.equals("succeeded") && x.refundAskAt == 0 && x.duplicateOf == 0 && x.completed < now - 90L * World.DAY;
            if (ok && x.method.equals("platform") && grant == null) grant = x;
            if (ok && x.method.equals("card") && charge == null) charge = x;
            if (ok && x.method.equals("card") && x != charge && dispute == null && w.offers.get(x.offer - 1).runes() >= 1500) dispute = x;
        }
        if (!anyGrant && grant != null) grant.doubleGrant = true;
        if (!anyCharge && charge != null) {
            Purchase d = copy(charge);
            d.created = charge.created + 7;
            d.completed = d.created + 5;
            d.duplicateOf = -1;
            d.refundAskAt = d.completed + 2L * World.DAY;
            all.add(d);
        }
        if (!anyDispute && dispute != null) {
            dispute.status = "chargeback";
            dispute.chargebackAt = dispute.completed + 40L * World.DAY;
        }
        all.sort((a, b) -> a.created != b.created ? Long.compare(a.created, b.created) : Integer.compare(a.player, b.player));
        for (int k = 0; k < all.size(); k++) all.get(k).id = k + 1;
        // двойное списание: id первого
        for (int k = 0; k < all.size(); k++) {
            Purchase d = all.get(k);
            if (d.duplicateOf != -1) continue;
            for (int j = k - 1; j >= 0; j--) {
                if (all.get(j).key.equals(d.key)) {
                    d.duplicateOf = all.get(j).id;
                    break;
                }
            }
        }
        // оспаривание и просьба о возврате — после «сейчас» не бывают
        for (Purchase p : all) {
            if (p.chargebackAt >= now) {
                p.chargebackAt = 0;
                p.status = "succeeded";
            }
            if (p.refundAskAt >= now) p.refundAskAt = 0;
        }
        ppl.purchases.addAll(all);
    }

    private static Purchase copy(Purchase p) {
        Purchase d = new Purchase();
        d.player = p.player;
        d.offer = p.offer;
        d.channel = p.channel;
        d.method = p.method;
        d.currency = p.currency;
        d.amount = p.amount;
        d.key = p.key;
        d.status = "succeeded";
        return d;
    }

    private static Purchase base(People ppl, World w, int i, Rng r, int offer, String cur, long t) {
        Purchase p = new Purchase();
        p.player = i + 1;
        p.offer = offer;
        p.created = t;
        p.currency = cur;
        p.amount = price(w, offer, cur, t);
        p.key = hex(r, 16);
        payment(p, ppl, i, r, cur);
        p.completed = t + 3 + r.nextInt(p.method.equals("sbp") ? 120 : 30);
        p.status = fails(r, p.method) ? "failed" : "succeeded";
        World.Offer o = w.offers.get(offer - 1);
        if (p.status.equals("succeeded") && p.method.equals("card") && r.chance(0.004)) {
            p.status = "chargeback";
            p.chargebackAt = p.completed + (20 + r.nextInt(56)) * (long) World.DAY + r.nextInt(World.DAY);
        } else if (p.status.equals("succeeded") && o.kind().equals("runes") && r.chance(0.012)) {
            p.refundAskAt = p.completed + (1 + r.nextInt(14)) * (long) World.DAY + r.nextInt(World.DAY);
        }
        return p;
    }

    /** Мошенник с подарками: в первые дни — серия отказов карты, затем 1–3 оплаты (руны — подарком получателю). */
    private static void fraud(People ppl, World w, int i, Rng r, List<Purchase> out, long now) {
        String cur = Geo.currency(ppl.countries.get(ppl.country[i]));
        long t = ppl.created[i] + 600 + r.nextInt(7200);
        int fails = 6 + r.nextInt(10), oks = 1 + r.nextInt(3);
        for (int k = 0; k < fails + oks && t < now - 600 && t < ppl.deleted[i]; k++) {
            Purchase p = base(ppl, w, i, r, 4 + r.nextInt(3), cur, t);
            p.channel = "web";
            p.method = "card";
            p.receipt = null;
            p.refundAskAt = 0;
            p.chargebackAt = 0;
            p.status = k < fails ? "failed" : "succeeded";
            out.add(p);
            t += 40 + r.nextInt(k < fails ? 300 : 3 * 3600);
        }
    }

    /**
     * Смены ника: первая — даром (четверть живших больше трёх дней, в активный день не раньше второго дня жизни), платные — у части
     * платящих сразу после оплаты пакета от 300 рун, не раньше 30 дней после прежней смены. Ники выдаются здесь же:
     * {@code nick[i]} — ник на срез.
     */
    static void renames(People ppl, World w, Activity act, RandomStreams rs, long now, Nicknames names, String[] nick) {
        RandomStreams.Stream st = rs.stream("people.renames");
        record R(int player, long at, boolean paid, int purchase) {
        }
        List<R> plan = new ArrayList<>();
        java.util.Map<Integer, List<Purchase>> byPlayer = new java.util.HashMap<>();
        for (Purchase p : ppl.purchases) {
            if (p.status.equals("succeeded") && p.refundAskAt == 0 && p.duplicateOf == 0 && !p.doubleGrant) {
                byPlayer.computeIfAbsent(p.player, k -> new ArrayList<>()).add(p);
            }
        }
        for (int i = 0; i < ppl.n; i++) {
            if (ppl.planted[i] != People.NONE || ppl.life[i] < 3) continue;
            Rng r = st.at(i + 1);
            if (!r.chance(0.25)) continue;
            List<Long> days = activeDays(ppl, i, act, now);
            long firstDay = ppl.day0[i] + 1;
            days.removeIf(d -> d < firstDay);
            if (days.isEmpty()) continue;
            long day = days.get(r.nextInt(days.size()));
            long t = localToEpoch(day, r.weighted(HOUR_W) * 3600 + r.nextInt(3600), ppl.zones.get(ppl.zone[i]));
            if (t >= now || t >= ppl.deleted[i] || t <= ppl.created[i]) continue;
            plan.add(new R(i + 1, t, false, 0));
            List<Purchase> ps = byPlayer.get(i + 1);
            if (ps == null || !r.chance(0.3)) continue;
            long last = t;
            int paid = 0;
            int want = 1 + r.nextInt(2);
            for (Purchase p : ps) {
                World.Offer o = w.offers.get(p.offer - 1);
                if (o.runes() + o.bonus() < 300 || p.completed < last + 30L * World.DAY) continue;
                long at = p.completed + 60 + r.nextInt(540);
                if (at >= now || at >= ppl.deleted[i]) continue;
                plan.add(new R(i + 1, at, true, p.id));
                last = at;
                if (++paid >= want) break;
            }
        }
        plan.sort((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Integer.compare(a.player, b.player));
        int[] changes = new int[ppl.n];
        for (R x : plan) {
            int i = x.player - 1;
            String nw = names.next(x.player, ++changes[i]);
            ppl.renames.add(new Rename(ppl.renames.size() + 1, x.player, nick[i], nw, x.at, x.paid, x.purchase));
            nick[i] = nw;
            if (x.paid) ppl.purchases.get(x.purchase - 1).renameId = ppl.renames.size();
        }
    }
}
