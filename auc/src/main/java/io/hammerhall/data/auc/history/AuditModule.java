package io.hammerhall.data.auc.history;

import io.hammerhall.data.auc.people.ClientsModule;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.schema.Table;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Модуль {@code audit} ({@code auc-gen 0.2.0}): аудит клиентов в духе Hibernate Envers — {@code revinfo} (ревизия —
 * транзакция: номер по моменту, момент в миллисекундах, сотрудник, источник) и {@code clients_aud} (состояние клиента
 * после каждой его ревизии, REVTYPE, REVEND; почта не аудируется). Ревизии — {@link ClientHistory}. Модуль расширения:
 * идёт после прежних, читает опубликованные {@code clients}, {@code staff}, {@code cities} из папки выпуска, потоки —
 * {@code audit.*}.
 */
public final class AuditModule implements Module {
    public static final String NAME = "audit";

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(ClientsModule.NAME);
    }

    @Override
    public List<String> tables() {
        return HistoryTables.AUDIT;
    }

    /** Значение поля по тексту TSV и типу схемы (пусто — NULL). */
    static Object typed(Table t, String col, String text) {
        if (text == null || text.isEmpty()) return null;
        return switch (t.column(col).type()) {
            case SMALLINT -> Short.parseShort(text);
            case INT -> Integer.parseInt(text);
            case BIGINT, MOMENT -> Long.parseLong(text);
            case BOOL -> text.equals("t");
            case DATE -> LocalDate.parse(text);
            default -> text;
        };
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Path dir = ctx.config().out();
        long w0 = ctx.period().startEpoch();
        ClientHistory.Roster roster = ClientHistory.Roster.read(dir);
        int[] cities = ClientHistory.cityIds(dir);
        RandomStreams.Stream stPlan = ctx.stream("audit.plan"), stSrc = ctx.stream("audit.source");

        // 1. ревизии всех клиентов: момент, источник, сотрудник; ключ сортировки — (момент в мс, порядковый номер клиента)
        int[] nClients = {0};
        long[][] tms = {new long[1 << 16]};
        byte[][] source = {new byte[1 << 16]};
        int[][] staff = {new int[1 << 16]};
        int[][] offset = {new int[1 << 12]};
        int[] nRev = {0};
        ClientHistory.lines(dir.resolve("clients.tsv.gz"), (h, f) -> {
            ClientHistory.Cols c = ClientHistory.Cols.of(h);
            int k = nClients[0]++;
            if (k + 1 >= offset[0].length) offset[0] = Arrays.copyOf(offset[0], offset[0].length * 2);
            long id = Long.parseLong(f[c.id()]);
            List<ClientHistory.Rev> revs = ClientHistory.plan(f, c, roster, cities, stPlan.at(id), stSrc.at(id), w0,
                    code -> ctx.planted().add(code, id));
            offset[0][k] = nRev[0];
            for (ClientHistory.Rev r : revs) {
                int g = nRev[0]++;
                if (g == tms[0].length) {
                    tms[0] = Arrays.copyOf(tms[0], g * 2);
                    source[0] = Arrays.copyOf(source[0], g * 2);
                    staff[0] = Arrays.copyOf(staff[0], g * 2);
                }
                tms[0][g] = r.tms();
                source[0][g] = r.source();
                staff[0][g] = r.staff();
            }
            offset[0][k + 1] = nRev[0];
        });
        int n = nRev[0], clients = nClients[0];
        if (clients >= 1 << 22) throw new IllegalStateException("клиентов больше 2^22");
        long[] key = new long[n];
        for (int k = 0; k < clients; k++) {
            for (int g = offset[0][k]; g < offset[0][k + 1]; g++) key[g] = (tms[0][g] << 22) | k;
        }
        Arrays.sort(key);
        int[] revOf = new int[n], idxOfRev = new int[n], seen = new int[clients];
        for (int i = 0; i < n; i++) {
            int k = (int) (key[i] & ((1 << 22) - 1));
            int g = offset[0][k] + seen[k]++;
            revOf[g] = i + 1;
            idxOfRev[i] = g;
        }

        // 2. revinfo — по номеру ревизии
        TableSink ri = ctx.streamSink("revinfo");
        long[] bySource = new long[3];
        for (int i = 0; i < n; i++) {
            int g = idxOfRev[i];
            ri.add(i + 1, tms[0][g], staff[0][g] == 0 ? null : staff[0][g], HistoryTables.SOURCES[source[0][g]]);
            bySource[source[0][g]]++;
        }
        ctx.close("revinfo");

        // 3. clients_aud — по клиенту и ревизии; ревизии клиента те же (план — от тех же потоков)
        Table aud = ctx.schema().table("clients_aud"), cl = ctx.schema().table("clients");
        TableSink ca = ctx.streamSink("clients_aud");
        int[] k2 = {0};
        ClientHistory.lines(dir.resolve("clients.tsv.gz"), (h, f) -> {
            ClientHistory.Cols c = ClientHistory.Cols.of(h);
            int k = k2[0]++;
            long id = Long.parseLong(f[c.id()]);
            List<ClientHistory.Rev> revs = ClientHistory.plan(f, c, roster, cities, stPlan.at(id), stSrc.at(id), w0, code -> {
            });
            int base = offset[0][k];
            if (revs.size() != offset[0][k + 1] - base) throw new IllegalStateException("клиент " + id + ": план не повторился");
            for (int j = 0; j < revs.size(); j++) {
                ClientHistory.Rev r = revs.get(j);
                ClientHistory.State s = r.state();
                if (tms[0][base + j] != r.tms()) throw new IllegalStateException("клиент " + id + ": план не повторился");
                ca.add((int) id, revOf[base + j], (short) r.revtype(), j + 1 < revs.size() ? revOf[base + j + 1] : null,
                        f[h.indexOf("kind")], typed(cl, "first_name", f[h.indexOf("first_name")]),
                        typed(cl, "patronymic", f[h.indexOf("patronymic")]), typed(cl, "last_name", f[h.indexOf("last_name")]),
                        typed(cl, "company_name", f[h.indexOf("company_name")]), typed(cl, "gender", f[h.indexOf("gender")]),
                        typed(aud, "birth_year", f[h.indexOf("birth_year")]), Integer.parseInt(s.city()), s.language(),
                        s.dealer().equals("t"), Long.parseLong(f[c.registered()]), typed(aud, "verified_at", s.verified()),
                        typed(aud, "enhanced_verified_at", s.enhanced()), s.consent().equals("t"),
                        typed(aud, "blocked_at", s.blocked()), typed(aud, "block_reason", s.reason()));
            }
        });
        ctx.close("clients_aud");
        ran = true;
        ctx.log("аудит: клиентов " + clients + ", ревизий " + n + " (web " + bySource[0] + ", crm " + bySource[1] + ", batch "
                + bySource[2] + ")");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("аудит: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            AuditChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("аудит: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("revinfo", "source", "web"), Aggregate.countEq("revinfo", "source", "crm"),
                Aggregate.countEq("revinfo", "source", "batch"), Aggregate.countEq("clients_aud", "revtype", "0"),
                Aggregate.countEq("clients_aud", "revtype", "1"), Aggregate.max("revinfo", "revtstmp"));
    }
}
