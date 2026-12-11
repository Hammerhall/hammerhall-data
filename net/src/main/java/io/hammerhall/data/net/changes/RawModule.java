package io.hammerhall.data.net.changes;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;

/**
 * Вебхуки тревог Alertmanager ({@code alert_webhooks}). Модуль расширения: идёт после {@code response}, берёт
 * опубликованные тревоги и справочники из папки выпуска, потоки — {@code raw.*}. Расписание отправок — {@link Webhooks}:
 * загорелась (в секунду срабатывания), повтор каждые 4 ч, погасла (на такте группы раз в 5 мин); группа — одна тревога;
 * в теле — имя узла, а не адрес. Заложено: редкие дубли от второй реплики пары Alertmanager — то же тело через 15–20 с
 * (отсеивают по ключу группы, статусу и отпечатку с началом тревоги).
 */
public final class RawModule implements Module {
    public static final String NAME = "raw";
    public static final List<String> TABLES = List.of("alert_webhooks");

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("response");
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    /** Последний момент с полными данными: «сейчас» или конец укороченного окна. */
    static long cutoff(GenContext ctx) {
        return Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive());
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Path dir = ctx.config().out();
        String domain = Webhooks.providerDomain(dir);
        List<Webhooks.Alert> alerts = Webhooks.load(dir);
        RandomStreams.Stream st = ctx.stream("raw.webhooks");
        List<Webhooks.Send> sends = Webhooks.sends(alerts, cutoff(ctx), st);
        TableSink out = ctx.streamSink("alert_webhooks");
        int id = 0, dups = 0;
        int[] kinds = new int[ChangesTables.KINDS.length];
        for (Webhooks.Send s : sends) {
            out.add(++id, s.alert().id, ChangesTables.KINDS[s.kind()], Webhooks.receiver(s.alert()), Webhooks.groupKey(s.alert()),
                    ChangesTables.REPLICAS[s.replica()], Math.floorDiv(s.sentMs(), 1000), (short) Math.floorMod(s.sentMs(), 1000),
                    Webhooks.body(s, domain));
            kinds[s.kind()]++;
            if (s.replica() == 1) {
                dups++;
                ctx.planted().add("alert_webhook_duplicate", id);
            }
        }
        ctx.close("alert_webhooks");
        ran = true;
        ctx.log("raw: тревог " + alerts.size() + ", вебхуков " + sends.size() + " (firing " + kinds[0] + ", repeat " + kinds[1]
                + ", resolved " + kinds[2] + "; дублей второй реплики " + dups + ")");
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
        return List.of(countEq("alert_webhooks", "kind", "firing"), countEq("alert_webhooks", "kind", "repeat"),
                countEq("alert_webhooks", "kind", "resolved"), countEq("alert_webhooks", "replica", "am-1"),
                min("alert_webhooks", "sent_at"), max("alert_webhooks", "sent_at"));
    }
}
