package io.hammerhall.data.gam.moderation;

import io.hammerhall.data.gam.chat.Tsv;

import java.util.Arrays;

/**
 * Дела модерации до записи — компактно, по порядку создания: вид, игрок, причина, открыто и закрыто, итог, кем, модератор,
 * санкция, обжалуемое дело, приоритет, жалоб, источник (номер дела повтора, группы строк, санкции), момент первого
 * просмотра, выборочная проверка. Id — по моменту открытия ({@link #assignIds}).
 */
final class Book {
    final Tsv.Ints kind = new Tsv.Ints(), player = new Tsv.Ints(), reason = new Tsv.Ints(), outcome = new Tsv.Ints(),
            decider = new Tsv.Ints(), moderator = new Tsv.Ints(), sanction = new Tsv.Ints(), appealOf = new Tsv.Ints(),
            priority = new Tsv.Ints(), reports = new Tsv.Ints(), src = new Tsv.Ints(), spotModerator = new Tsv.Ints(),
            spotVerdict = new Tsv.Ints(), truth = new Tsv.Ints();
    final Tsv.Longs opened = new Tsv.Longs(), closed = new Tsv.Longs(), assigned = new Tsv.Longs(), spot = new Tsv.Longs();
    /** Id дела по номеру создания и номер создания по порядку id. */
    long[] id;
    int[] byId;

    int add(int kind, int player, int reason, long opened, long closed, int outcome, int decider, int sanction, int priority,
            int reports, int src) {
        int i = this.kind.size();
        this.kind.add(kind);
        this.player.add(player);
        this.reason.add(reason);
        this.opened.add(opened);
        this.closed.add(closed);
        this.outcome.add(outcome);
        this.decider.add(decider);
        this.moderator.add(-1);
        this.sanction.add(sanction);
        this.appealOf.add(-1);
        this.priority.add(priority);
        this.reports.add(reports);
        this.src.add(src);
        this.assigned.add(0);
        this.spot.add(0);
        this.spotModerator.add(-1);
        this.spotVerdict.add(-1);
        this.truth.add(-1);
        return i;
    }

    int size() {
        return kind.size();
    }

    /** Id — по (открыто, вид, порядок создания). */
    void assignIds(long base) {
        int n = size();
        if (n >= (1 << 27)) throw new IllegalStateException("дел больше 2^27");
        long[] key = new long[n];
        for (int i = 0; i < n; i++) {
            long rel = opened.get(i) - base;
            if (rel < 0 || rel >= (1L << 33)) throw new IllegalStateException("дело " + i + ": открыто вне окна");
            key[i] = (rel << 30) | ((long) kind.get(i) << 27) | i;
        }
        Arrays.sort(key);
        id = new long[n];
        byId = new int[n];
        for (int q = 0; q < n; q++) {
            int i = (int) (key[q] & ((1 << 27) - 1));
            id[i] = q + 1L;
            byId[q] = i;
        }
    }
}
