package io.hammerhall.data.sup.people;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sup.causes.Causes;
import io.hammerhall.data.sup.causes.Kinds;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.CenterModule;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;
import io.hammerhall.data.sup.world.World;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Модуль {@code people}: истина (люди, их записи, ящики), записи единого клиента (записи брендов и профили поддержки),
 * их контакты и согласия; поводы обращений всего мира ({@link Causes}) и кто написал ({@link People}). Пишет строки
 * людей профиля: человек целиком (все его записи) по хешу канонической записи.
 */
public final class PeopleModule implements Module {
    @Override
    public String name() {
        return "people";
    }

    @Override
    public List<String> requires() {
        return List.of("center");
    }

    @Override
    public List<String> tables() {
        return List.of("persons", "person_records", "person_mailboxes", "mdm_records", "contacts", "consents");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long seed = ctx.config().seed();
        double scale = ctx.profile().scale();
        Catalog cat = ctx.get(CenterModule.KEY).catalog();
        World w = World.load(ctx.config());
        for (Map.Entry<String, Long> e : w.stats.entrySet()) ctx.log("мир: " + e.getKey() + " = " + e.getValue());
        Persons ps = Persons.build(w, seed);
        ctx.log("люди: " + ps.n + " (записей " + w.recs.n + ", связей истины " + w.links.size() + ")");
        Causes.Result cr = Causes.plan(w, ps, cat, seed);
        People pe = new People(w, ps, cat, cr, seed);
        plant(pe, seed);
        for (Map.Entry<String, Long> e : pe.stats.entrySet()) ctx.log("обращения: " + e.getKey() + " = " + e.getValue());
        ctx.put(People.KEY, pe);
        io.hammerhall.data.sup.Mem.log(ctx, "мир и люди");
        Recs r = w.recs;

        // ---- истина
        TableSink t = ctx.streamSink("persons");
        long nPersons = 0;
        for (int p = 0; p < ps.n; p++) {
            if (!ps.selected(p, scale)) continue;
            t.add(ps.id(p), ps.names.get(ps.last[p]), ps.names.get(ps.first[p]), ps.names.get(ps.middle[p]),
                    ps.sex[p] == 2 ? "f" : "m", LocalDate.ofEpochDay(ps.bday[p]), (long) ps.city[p], ps.family[p] == 0 ? null : ps.family[p]);
            nPersons++;
        }
        ctx.close("persons");
        Map<Integer, String[]> evidence = new HashMap<>();
        for (World.Link l : w.links) evidence.putIfAbsent(l.b(), new String[]{l.evidence(), l.key()});

        // ---- записи по id: источник за источником (номер источника — порядок id); заведённые после «сейчас» центр не видит
        long nowT = w.now();
        TableSink rec = ctx.streamSink("mdm_records"), pr = ctx.streamSink("person_records"),
                con = ctx.streamSink("contacts"), cons = ctx.streamSink("consents");
        long contactId = 0, consentId = 0;
        RandomStreams.Stream mk = new RandomStreams(seed).stream("sup.people.marketing");
        String[] consentChannel = {"web", "app", "chat", "phone", "email"};
        for (int s = 0; s <= Recs.AIR; s++) {
            for (int i = r.start[s]; i < r.end[s]; i++) {
                int p = ps.personOf[i];
                if (!ps.selected(p, scale) || r.created[i] >= nowT) continue;
                long id = r.id(i);
                Long anon = pe.anonymized.get(i);
                boolean company = r.display[i] != null && (s == Recs.STO || s == Recs.AUC) && r.first[i] < 0;
                String display = s == Recs.MOV || s == Recs.GAM || s == Recs.AIR || company ? r.display[i] : null;
                rec.add(id, Recs.SOURCE[s], Recs.DATASET[s], Recs.TABLE[s], s == Recs.AIR ? r.handle[i] : Long.toString(r.key[i]),
                        r.last(i), r.first(i), r.middle(i), display, r.sex[i] == 0 ? null : r.sex[i] == 1 ? "m" : "f",
                        r.year[i] == 0 ? null : r.year[i], r.bday[i] == Integer.MIN_VALUE ? null : LocalDate.ofEpochDay(r.bday[i]),
                        r.city[i] == 0 ? null : (long) r.city[i], r.country(i), r.created[i], anon);
                String[] ev = evidence.get(i);
                pr.add(id, ps.id(p), ev == null ? "own" : ev[0], ev == null ? null : ev[1]);
                for (People.Contact c : pe.contacts(i)) {
                    con.add(++contactId, id, c.kind(), c.value(), c.verified(), c.from(), c.to() == 0 ? null : c.to());
                }
                if (s == Recs.AIR) continue;
                Rng g = mk.at(id);
                String chn = consentChannel[g.nextInt(consentChannel.length)];
                if (pe.crossGiven[i] > 0) {
                    cons.add(++consentId, id, "cross_brand", (long) pe.crossGiven[i], pe.crossWithdrawn[i] == 0 ? null : Long.valueOf(pe.crossWithdrawn[i]), chn);
                }
                if (g.chance(0.45)) {
                    long given = r.created[i] + g.nextInt(3_600);
                    long wd = g.chance(0.1) ? given + (long) (g.exponential(250) * 86_400) : 0;
                    cons.add(++consentId, id, "marketing", given, wd > 0 && wd < w.now() ? wd : null, chn);
                }
            }
        }
        for (People.Profile f : pe.profiles) {
            if (!ps.selected(f.person(), scale)) continue;
            long id = f.id();
            rec.add(id, "support", null, null, Long.toString(f.number()), f.last(), f.first(), null, f.display(), null, null, null,
                    null, null, f.created(), null);
            pr.add(id, ps.id(f.person()), "support", null);
            if (f.mailbox() != null) con.add(++contactId, id, "email", f.mailbox(), false, f.created(), null);
        }
        ctx.close("mdm_records");
        ctx.close("person_records");
        ctx.close("contacts");
        ctx.close("consents");

        TableSink mb = ctx.streamSink("person_mailboxes");
        for (int p = 0; p < ps.n; p++) {
            if (!ps.selected(p, scale)) continue;
            TreeMap<String, int[]> boxes = new TreeMap<>();
            for (int b = ps.boxStart[p]; b < ps.boxStart[p + 1]; b++) boxes.putIfAbsent(ps.box(p, b), new int[]{b});
            List<int[]> byFrom = new ArrayList<>();
            for (int b = ps.boxStart[p]; b < ps.boxStart[p + 1]; b++) if (!ps.boxShared[b]) byFrom.add(new int[]{ps.boxFrom[b], b});
            byFrom.sort((a, c) -> Integer.compare(a[0], c[0]));
            for (Map.Entry<String, int[]> e : boxes.entrySet()) {
                int b = e.getValue()[0];
                Integer to = null;
                if (!ps.boxShared[b]) {
                    for (int k = 0; k + 1 < byFrom.size(); k++) if (byFrom.get(k)[1] == b) to = byFrom.get(k + 1)[0];
                }
                mb.add(ps.id(p), e.getKey(), LocalDate.ofEpochDay(ps.boxFrom[b]), to == null ? null : LocalDate.ofEpochDay(to), ps.boxShared[b]);
            }
        }
        ctx.close("person_mailboxes");
        ctx.log("люди профиля: " + nPersons + ", профилей поддержки всего " + pe.profiles.size());
        io.hammerhall.data.sup.Mem.log(ctx, "people");
    }

    /**
     * Заложенное у людей — у людей профиля {@code small} (значит, во всех профилях): вставка в промпт (единицы) и ложные
     * претензии одних и тех же людей (магазин, спор P2P, возврат игры).
     */
    static void plant(People pe, long seed) {
        Plan p = pe.plan;
        Persons ps = pe.persons;
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.people.plant");
        int[] inj = People.pickSome(p, i -> p.person[i] >= 0 && ps.selected(p.person[i], 0.01) && (p.channel[i] == 1 || p.channel[i] == 2)
                && p.kind[i] == Kinds.BG, 12, st);
        for (int i : inj) p.flags[i] |= Plan.F_INJECTION;
        Map<Integer, Integer> sources = new HashMap<>();
        Recs r = pe.world.recs;
        for (int pi = 0; pi < ps.n; pi++) {
            if (!ps.selected(pi, 0.01)) continue;
            int mask = 0;
            for (int q = ps.recStart[pi]; q < ps.recStart[pi + 1]; q++) {
                int s = r.src[ps.recList[q]];
                if (s == Recs.STO) mask |= 1;
                if (s == Recs.CRP) mask |= 2;
                if (s == Recs.GAM) mask |= 4;
            }
            if (Integer.bitCount(mask) >= 2) sources.put(pi, mask);
        }
        int fraud = 0;
        for (int i = 0; i < p.n && fraud < 60; i++) {
            Integer mask = sources.get(p.person[i]);
            if (mask == null || p.kind[i] != Kinds.BG || p.rec[i] < 0) continue;
            int src = r.src[p.rec[i]];
            String code = src == Recs.STO ? "delivery.lost" : src == Recs.CRP ? "p2p.not_paid" : src == Recs.GAM ? "purchases.refund" : null;
            if (code == null || !st.at(i).chance(0.5)) continue;
            p.cat[i] = (short) pe.catalog.category(pe.catalog.brands.get(p.brand[i]).code(), code).id();
            p.flags[i] |= Plan.F_FALSE_CLAIM | Plan.F_REFUND_FRAUD;
            p.type[i] = 1;
            fraud++;
        }
        pe.stats.put("planted.prompt_injection", (long) inj.length);
        pe.stats.put("planted.refund_fraud", (long) fraud);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        People pe = ctx.get(People.KEY);
        World w = pe.world;
        // связи с банком по правилам мира: доказательство — ключ соседа в операции или ФИО и рождение. Зритель без «Имя Ф.»
        // и без платежей Movie получил в банке случайное имя — его клиента не найти (такие остаются разными людьми)
        Map<String, Long> st = w.stats;
        long conflicts = st.getOrDefault("truth.bank_evidence_conflicts", 0L) + st.getOrDefault("truth.bank_taken_twice", 0L);
        long store = st.getOrDefault("truth.bank_store_ref", 0L) + st.getOrDefault("truth.bank_store_attr", 0L);
        long movie = st.getOrDefault("truth.bank_movie_ref", 0L) + st.getOrDefault("truth.bank_movie_attr", 0L);
        long air = st.getOrDefault("truth.bank_air", 0L);
        long storeMiss = st.getOrDefault("truth.bank_store_missing", 0L), movieMiss = st.getOrDefault("truth.bank_movie_missing", 0L),
                airMiss = st.getOrDefault("truth.bank_air_missing", 0L);
        boolean linked = storeMiss <= 0.01 * (store + storeMiss) && airMiss <= 0.01 * (air + airMiss) && movieMiss <= 0.10 * (movie + movieMiss)
                && conflicts <= 0.005 * (store + movie + air);
        report.expect("истина: связи с банком найдены (магазин и авиа ≥ 99 %, зрители ≥ 90 %), доказательств вразрез ≤ 0,5 %", linked,
                String.format(java.util.Locale.ROOT, "магазин %d (без доказательства %d), зрители %d (%d), авиа %d (%d); вразрез %d",
                        store, storeMiss, movie, movieMiss, air, airMiss, conflicts));
        long bad = 0;
        List<String> ex = new ArrayList<>();
        for (int i = 0; i < w.recs.n; i++) {
            String b = pe.knownBox(i);
            if (b == null) continue;
            // зарезервированные домены: своя зона .example; ящики аукциона — его example.com/.org/.net как есть
            boolean ok = b.endsWith(".example") || (w.recs.src[i] == Recs.AUC && b.matches(".*@example\\.(com|org|net)$"));
            if (!ok) {
                bad++;
                if (ex.size() < 5) ex.add(b);
            }
        }
        report.expectNone("почта — только .example (у аукциона — свои example.com/.org/.net)", bad, ex, "ящики в порядке");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("mdm_records", "source", "support"), Aggregate.countEq("person_records", "evidence", "own"),
                Aggregate.countEq("consents", "purpose", "cross_brand"), Aggregate.distinct("persons", "family_id"));
    }
}
