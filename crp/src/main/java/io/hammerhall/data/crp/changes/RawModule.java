package io.hammerhall.data.crp.changes;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.crp.sim.ExchangeModule;

import java.io.IOException;
import java.util.List;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;
import static io.hammerhall.data.core.check.Aggregate.nulls;
import static io.hammerhall.data.core.check.Aggregate.sum;

/**
 * Запросы наблюдателя биржи к узлам сетей и ответы ({@code chain_payloads}). Модуль расширения: идёт после
 * {@code exchange}, берёт опубликованные депозиты, выводы, блоки и адреса из папки выпуска, потоки — {@code raw.*}.
 * Когда и что спрашивается — {@link Polls}; хеши блоков эфира и адреса контрактов — {@link Fakes} (с
 * {@code hammerhall} внутри, не настоящие). Ключевые поля ответа продублированы столбцами.
 */
public final class RawModule implements Module {
    public static final String NAME = "raw";
    public static final List<String> TABLES = List.of("chain_payloads");

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(ExchangeModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    /** «Сейчас» биржи: как у прежних модулей — «сейчас» периода (укороченное окно его не сдвигает). */
    static long cutoff(GenContext ctx) {
        return ctx.period().nowEpoch();
    }

    /** Строка таблицы по запросу: поля в порядке схемы. */
    static Object[] row(Polls p, Polls.Poll q, long id, Fakes fakes, RandomStreams.Stream body) {
        Polls.Op o = q.op();
        Polls.State s = p.state(q, fakes);
        return new Object[]{id, o.deposit ? (Object) o.id : null, o.deposit ? null : (Object) o.id, o.chain, o.txid,
                Polls.method(o), Math.floorDiv(q.atMs(), 1000), (short) Math.floorMod(q.atMs(), 1000), q.latency(),
                s.confirmations(), s.hash() == null ? null : (Object) s.height(), s.hash(), p.request(q, id),
                p.response(q, id, s, fakes, body)};
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Polls p = Polls.load(ctx.config().out());
        List<Polls.Poll> polls = p.schedule(cutoff(ctx), ctx.stream("raw.chain_polls"));
        Fakes fakes = new Fakes(ctx.stream("raw.fakes"));
        RandomStreams.Stream body = ctx.stream("raw.chain_body");
        TableSink out = ctx.streamSink("chain_payloads");
        long id = 0, orphans = 0, pending = 0;
        for (Polls.Poll q : polls) {
            out.add(row(p, q, ++id, fakes, body));
            if (q.kind() == Polls.ORPHAN) orphans++;
            else if (q.op().confirmed == Polls.NONE) pending++;
        }
        ctx.close("chain_payloads");
        ran = true;
        ctx.log("raw: запросов к узлам " + polls.size() + " (операций " + p.ops.size() + ", в выпавшем блоке " + orphans
                + ", последний опрос неподтверждённых " + pending + ")");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("raw: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            RawChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("raw: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(countEq("chain_payloads", "chain", "bitcoin"), countEq("chain_payloads", "confirmations", "0"),
                nulls("chain_payloads", "deposit_id"), sum("chain_payloads", "confirmations"),
                min("chain_payloads", "called_at"), max("chain_payloads", "called_at"));
    }
}
