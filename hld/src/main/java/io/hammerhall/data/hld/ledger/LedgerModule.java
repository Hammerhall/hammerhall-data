package io.hammerhall.data.hld.ledger;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.hld.book.Currencies;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.book.Line;
import io.hammerhall.data.hld.close.Periods;
import io.hammerhall.data.hld.model.Chart;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Kinds;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Книга в таблицах: документы месяца упорядочиваются по дате и моменту, получают окончательные id и номера (серия
 * юрлица и вида, год); проводки построчно; журнал документов у ручных, закупочных, ВГО, зарплатных и регламентных.
 */
public final class LedgerModule implements Module {
    /** Временный id книги → окончательный id документа. */
    public static final Key<int[]> IDS = Key.of("hld.doc_ids");
    static final long NOW = 1_819_756_800L;

    @Override
    public String name() {
        return "ledger";
    }

    @Override
    public List<String> requires() {
        return List.of("close", "parties", "budget");
    }

    @Override
    public List<String> tables() {
        return List.of("documents", "gl_lines", "document_events");
    }

    private long lateUnplanted, afterNow;
    private final List<String> lateExamples = new ArrayList<>(), afterExamples = new ArrayList<>();
    private long written, lines, events;

    @Override
    public void generate(GenContext ctx) throws IOException {
        Journal j = ctx.get(Journal.KEY);
        j.finish();
        Flows flows = ctx.get(Flows.KEY);
        Periods per = ctx.get(Periods.KEY);
        int[] ids = new int[(int) j.documents() + 1];
        TableSink docs = ctx.streamSink("documents"), gl = ctx.streamSink("gl_lines"), ev = ctx.streamSink("document_events");
        SourceRefs sources = SourceRefs.of(ctx);
        Map<String, Integer> numbers = new HashMap<>();
        int next = 1;
        // месяц → сутки: документы месяца раскладываются по файлам суток, сутки сортируются в памяти по моменту
        Path days = j.dir().resolve("days");
        Files.createDirectories(days);
        for (int m = 0; m < Journal.MONTHS; m++) {
            DataOutputStream[] out = new DataOutputStream[32];
            long[] count = new long[32];
            j.each(m, r -> {
                int dd = r.date.getDayOfMonth();
                if (out[dd] == null) out[dd] = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(days.resolve("d" + dd)), 1 << 16));
                Journal.writeRec(out[dd], r);
                count[dd]++;
            });
            for (DataOutputStream o : out) if (o != null) o.close();
            long monthDocs = 0;
            for (int dd = 1; dd <= 31; dd++) {
                if (count[dd] == 0) continue;
                List<Journal.Rec> recs = new ArrayList<>((int) count[dd]);
                Path f = days.resolve("d" + dd);
                try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(f), 1 << 16))) {
                    Journal.Rec r;
                    while ((r = Journal.readRec(in)) != null) recs.add(r);
                }
                Files.delete(f);
                recs.sort(Comparator.comparingLong((Journal.Rec r) -> r.eventAt).thenComparingLong(r -> r.temp));
                for (Journal.Rec r : recs) ids[(int) r.temp] = next++;
                for (Journal.Rec r : recs) {
                    int id = ids[(int) r.temp];
                    String prefix = Kinds.prefix(r.kind);
                    String series = r.entity + "|" + prefix + "|" + r.date.getYear();
                    int n = numbers.merge(series, 1, Integer::sum);
                    String number = Group.get(r.entity).prefix() + "-" + prefix + "-" + (r.date.getYear() % 100) + "-" + String.format("%07d", n);
                    LocalDate period = r.date.withDayOfMonth(1);
                    Long corrects = r.corrects == 0 ? null : (long) ids[(int) r.corrects];
                    docs.add((long) id, (short) r.entity, r.kind, number, r.date, r.eventAt, r.status == 1 ? null : r.postedAt, period,
                            r.status == 0 ? "posted" : r.status == 1 ? "unposted" : "deleted", r.cp == 0 ? null : r.cp, r.ct == 0 ? null : r.ct,
                            r.amount, r.vat == Long.MIN_VALUE ? null : r.vat, Currencies.code(r.cur),
                            r.curNano == Long.MIN_VALUE ? null : BigDecimal.valueOf(r.curNano, 8), r.srcDataset, r.srcTable, r.srcKey,
                            r.authorKind == 0 ? "integration" : r.authorKind == 1 ? "user" : "routine", r.author == 0 ? null : r.author, corrects,
                            r.summary == 0 ? null : r.summary, r.comment);
                    sources.addDocument(r.srcDataset, r.srcTable, r.srcKey, r.summary == 0 ? null : r.summary);
                    written++;
                    // поздняя проводка: после жёсткого закрытия своего периода — только заложенное
                    int mi = Journal.month(r.date);
                    long hard = per.hard[r.entity][mi];
                    boolean reopened = per.reopen[r.entity][mi] != 0 && r.postedAt >= per.reopen[r.entity][mi] && r.postedAt < per.reclose[r.entity][mi];
                    if (hard != 0 && r.postedAt >= hard && !reopened && !flows.late.contains(r.temp)) {
                        lateUnplanted++;
                        if (lateExamples.size() < 5) lateExamples.add(r.kind + " " + Group.get(r.entity).code() + " " + r.date + " проведён " + r.postedAt);
                    }
                    if (r.postedAt >= NOW || r.date.isAfter(LocalDate.of(2027, 8, 31))) {
                        afterNow++;
                        if (afterExamples.size() < 5) afterExamples.add(r.kind + " " + Group.get(r.entity).code() + " " + r.date + " проведён " + r.postedAt);
                    }
                    if (r.status == 0) {
                        int ln = 1;
                        for (Line l : r.lines) {
                            gl.add((long) id, ln++, (short) l.entry(), (short) r.entity, r.date, l.account(), l.debit() ? "D" : "C",
                                    l.amount(), l.cur() >= 0 ? Currencies.code(l.cur()) : null,
                                    l.cur() >= 0 ? BigDecimal.valueOf(l.curNano(), 8) : null,
                                    l.hasQty() ? BigDecimal.valueOf(l.qtyMilli(), 3) : null, nz(l.cp()), nz(l.ct()), nz(l.ou()), nz(l.emp()),
                                    l.item() == 0 ? null : (short) l.item(), nz(l.asset()), l.ic() == 0 ? null : (short) l.ic(),
                                    l.srcDataset(), l.srcTable(), l.key());
                            sources.add("gl_lines", l.srcDataset(), l.srcTable(), l.key(), false);
                            lines++;
                        }
                    }
                    if (r.authorKind != 0) {
                        short seq = 1;
                        Integer who = r.author == 0 ? null : r.author;
                        ev.add((long) id, seq++, "created", r.createdAt, who, per.status(r.entity, r.date, r.createdAt));
                        if ((r.flags & Doc.CHANGED) != 0) {
                            long t = r.createdAt + Math.max(30, (r.postedAt - r.createdAt) / 2);
                            ev.add((long) id, seq++, "changed", t, who, per.status(r.entity, r.date, t));
                        }
                        if (r.status != 1) ev.add((long) id, seq++, "posted", r.postedAt, who, per.status(r.entity, r.date, r.postedAt));
                        if (r.status == 2) ev.add((long) id, seq++, "deleted", r.postedAt + 3600, who, per.status(r.entity, r.date, r.postedAt + 3600));
                        events += seq - 1;
                    }
                }
                monthDocs += recs.size();
            }
            j.deleteSpill(m);
            ctx.log("книга: месяц " + Journal.ym(m) + " — документов " + monthDocs);
        }
        Files.deleteIfExists(days);
        docs.close();
        gl.close();
        ev.close();
        ctx.put(IDS, ids);
        ctx.log("книга записана: документов " + written + ", строк проводок " + lines + ", событий " + events);
    }

    private static Integer nz(int v) {
        return v == 0 ? null : v;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Journal j = ctx.get(Journal.KEY);
        report.expectNone("двойная запись: Σ Дт = Σ Кт по каждой проводке, одна сторона — одна строка", j.violations(), j.violationExamples(),
                "все проводки сбалансированы");
        report.expect("Σ Дт = Σ Кт по юрлицу за сутки", j.dayImbalance() == 0, "суток с расхождением: " + j.dayImbalance());
        String ev = j.tbDigest(true), tb = j.tbDigest(false);
        report.expect("оборотка (юрлицо × счёт × месяц) по проводкам = по событиям источников (профиль не меняет книгу)", ev.equals(tb),
                "sha256 " + tb.substring(0, 16) + ", строк " + j.tbRows());
        report.expectNone("в закрытом периоде — только проведённое до закрытия (кроме заложенных поздних проводок)", lateUnplanted, lateExamples,
                "поздних незаложенных проводок нет");
        report.expectNone("после «сейчас» документов нет", afterNow, afterExamples, "нет");
        report.expect("документов в книге = записано", written == j.documents(), written + " из " + j.documents());
    }
}
