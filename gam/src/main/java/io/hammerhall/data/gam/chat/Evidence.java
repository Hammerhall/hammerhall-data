package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.gen.Key;

import java.util.ArrayList;
import java.util.List;

/**
 * Что чат знает о каждой жалобе (по номеру жалобы = id − 1) — для улик дел модерации: обстановка матча (режим, счёт,
 * итог и статистика того, на кого жалоба, минута ухода, серия поражений, друзья ли и из одного ли клана) и у жалоб
 * {@code toxicity} — строка-улика (номер в матче, канал, момент, текст, фильтр, оценка). Плюс строки, не доставленные
 * фильтром (уровень 3, спам, ложные срабатывания) — очередь проактивной модерации. Кладёт модуль {@code chat}, читает
 * {@code moderation}; те же значения записаны в {@code chat_messages} и {@code clan_messages}.
 */
public final class Evidence {
    public static final Key<Evidence> KEY = Key.of("gam.chat.evidence");
    /** Канал строки. */
    public static final String[] CHANNELS = {"team", "all", "quick_team", "quick_all"};
    public static final int TEAM = 0, ALL = 1, QUICK_TEAM = 2, QUICK_ALL = 3;
    public static final String[] FILTERS = {"none", "masked", "blocked"};
    public static final int NONE = 0, MASKED = 1, BLOCKED = 2;
    public static final String[] STATUSES = {"delivered", "filtered", "blocked_muted"};
    public static final int DELIVERED = 0, FILTERED = 1, BLOCKED_MUTED = 2;
    /** Что в строке на самом деле (в выпуск не пишется): уровень токсичности 0–3, спам, ложное срабатывание. */
    public static final int K_NORMAL = 0, K_TOX1 = 1, K_TOX2 = 2, K_TOX3 = 3, K_LINK = 4, K_PHONE = 5, K_TRIGGER = 6,
            K_BANTER = 7, K_QUICK = 8, K_QUICK_SPAM = 9, K_GENERIC_TOX = 10;

    // обстановка жалобы
    public final boolean[] seen, sameTeam, friends, sameClan, banter;
    public final byte[] mode, s1, s2, targetTeam, targetResult, streak;
    public final short[] kills, deaths, assists, accuracy, headshots, leftMinute;
    public final int[] damage, matchesBefore;
    public final long[] matchStart, matchEnd;
    // улика toxicity
    public final short[] evSeq, evScore;
    public final byte[] evChannel, evFilter, evKind;
    public final long[] evAtMs;
    public final String[] evText;

    /** Строки, не доставленные фильтром: игрок, источник (матч или сообщение клана), момент, канал, текст, оценка, суть. */
    public final Tsv.Ints blkPlayer = new Tsv.Ints(), blkSeq = new Tsv.Ints(), blkChannel = new Tsv.Ints(),
            blkScore = new Tsv.Ints(), blkKind = new Tsv.Ints();
    public final Tsv.Longs blkMatch = new Tsv.Longs(), blkClanMsg = new Tsv.Longs(), blkAtMs = new Tsv.Longs();
    public final List<String> blkText = new ArrayList<>();

    public Evidence(int reports) {
        seen = new boolean[reports];
        sameTeam = new boolean[reports];
        friends = new boolean[reports];
        sameClan = new boolean[reports];
        banter = new boolean[reports];
        mode = new byte[reports];
        s1 = new byte[reports];
        s2 = new byte[reports];
        targetTeam = new byte[reports];
        targetResult = new byte[reports];
        streak = new byte[reports];
        kills = new short[reports];
        deaths = new short[reports];
        assists = new short[reports];
        accuracy = new short[reports];
        headshots = new short[reports];
        leftMinute = new short[reports];
        damage = new int[reports];
        matchesBefore = new int[reports];
        matchStart = new long[reports];
        matchEnd = new long[reports];
        evSeq = new short[reports];
        evScore = new short[reports];
        evChannel = new byte[reports];
        evFilter = new byte[reports];
        evKind = new byte[reports];
        evAtMs = new long[reports];
        evText = new String[reports];
    }

    /** Не доставленная фильтром строка: матч и номер ({@code clanMsg} = 0) или сообщение клана ({@code match} = 0). */
    void blocked(int player, long match, int seq, long clanMsg, long atMs, int channel, String text, int score, int kind) {
        blkPlayer.add(player);
        blkMatch.add(match);
        blkSeq.add(seq);
        blkClanMsg.add(clanMsg);
        blkAtMs.add(atMs);
        blkChannel.add(channel);
        blkText.add(text);
        blkScore.add(score);
        blkKind.add(kind);
    }

    public int blockedLines() {
        return blkPlayer.size();
    }

    /** Суть строки — нарушение (уровень 3 или спам), а не ложное срабатывание фильтра. */
    public static boolean violation(int kind) {
        return kind == K_TOX3 || kind == K_LINK || kind == K_PHONE || kind == K_TOX2;
    }
}
