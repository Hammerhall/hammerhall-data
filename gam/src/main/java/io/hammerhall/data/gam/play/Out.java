package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.TableSink;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Запись таблиц прогона. Id выдаются по времени появления сущности (вход, постановка в очередь, создание покупки), а
 * строка готова позже (выход, итог заявки, решение о возврате) — такие таблицы идут через {@link Reorder}: строка
 * ждёт, пока готовы все с меньшим id. Прочие (матчи, участия, журнал, инвентарь, жалобы, сигналы, санкции, награды) —
 * сразу в порядке id.
 */
final class Out {
    /** Буфер порядка: строки по id, запись — непрерывным префиксом. */
    static final class Reorder {
        private final TableSink sink;
        private final Map<Long, Object> pending = new HashMap<>();
        private long next = 1;
        private long written, skipped;
        private int peak;
        private static final Object SKIP = new Object();

        Reorder(TableSink sink) {
            this.sink = sink;
        }

        /** Строка (или несколько строк одного id — {@code List<Object[]>}). */
        void put(long id, Object row) throws IOException {
            if (id < next || pending.put(id, row) != null) throw new IllegalStateException(sink.table() + ": id " + id + " дважды");
            if (pending.size() > peak) peak = pending.size();
            drain();
        }

        /** Id выдан, строки не будет (сущность не завершена на срез). */
        void skip(long id) throws IOException {
            put(id, SKIP);
        }

        @SuppressWarnings("unchecked")
        private void drain() throws IOException {
            Object r;
            while ((r = pending.remove(next)) != null) {
                if (r == SKIP) {
                    skipped++;
                } else if (r instanceof List<?> rows) {
                    for (Object x : rows) sink.add((Object[]) x);
                    written++;
                } else {
                    sink.add((Object[]) r);
                    written++;
                }
                next++;
            }
        }

        /** Сколько id ждут (должно быть 0 в конце). */
        int pending() {
            return pending.size();
        }

        int peak() {
            return peak;
        }

        long skipped() {
            return skipped;
        }
    }

    final TableSink matches, participants, ledger, inventory, perks, reports, detections, sanctions, seasons, saga;
    final Reorder sessions, parties, tickets, purchases;
    long perkId = 1, reportId = 1, detectionId = 1, sanctionId = 1;

    Out(GenContext ctx) throws IOException {
        sessions = new Reorder(ctx.streamSink("sessions"));
        parties = new Reorder(ctx.streamSink("party_members"));
        tickets = new Reorder(ctx.streamSink("tickets"));
        purchases = new Reorder(ctx.streamSink("purchases"));
        matches = ctx.streamSink("matches");
        participants = ctx.streamSink("participants");
        ledger = ctx.streamSink("ledger");
        inventory = ctx.streamSink("inventory");
        perks = ctx.streamSink("perk_claims");
        reports = ctx.streamSink("reports");
        detections = ctx.streamSink("detections");
        sanctions = ctx.streamSink("sanctions");
        seasons = ctx.streamSink("season_ratings");
        saga = ctx.streamSink("saga_progress");
    }
}
