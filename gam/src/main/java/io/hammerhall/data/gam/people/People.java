package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.gen.Key;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Игроки для модуля {@code play}: неизменные свойства (массивы по индексу игрока {@code id − 1}), устройства, друзья,
 * кланы, привязки, планы покупок и смен ника, заложенные роли.
 */
public final class People {
    public static final Key<People> KEY = Key.of("gam.people");

    public int n;
    public long[] created, deleted;
    /** Город для задержек и пояса — индекс справочника задержек (у не определённого — столица страны). */
    public int[] cityIdx;
    /** Город «Мира» в таблице: 0 — не определён (NULL). */
    public long[] cityId;
    public short[] zone;
    public final List<ZoneId> zones = new ArrayList<>();
    public byte[] country;
    public final List<String> countries = new ArrayList<>();
    public float[] life, base;
    /** Местный день создания (эпоха суток). */
    public long[] day0;
    public float[] skill, growth, social;
    public boolean[] toxic;
    /** Тип плательщика: 0 — не платит, 1 — мелкий, 2 — средний, 3 — «кит». */
    public byte[] payer;
    public int[] clan;

    // устройства (CSR): платформа (0 pc, 1 console, 2 mobile, 3 tv), отпечаток, доступно с
    public int[] devStart;
    public byte[] devPlatform;
    public long[] devFingerprint, devFrom;

    // друзья (CSR): друг, с, по — секунды от выхода игры (World.LAUNCH); по срез — Integer.MAX_VALUE
    public int[] friendStart, friendId;
    public int[] friendSince, friendUntil;
    /** Клан игрока (0 — нет), вступил и вышел — секунды от выхода игры (вышел: Integer.MAX_VALUE — в клане). */
    public int[] clanJoin, clanLeave;

    // привязка к Movie: индекс пользователя во входе (−1 — нет), привязан, отвязан
    public int[] movieUser;
    public long[] linkedAt, unlinkedAt;
    /** Первое появление приставки у пользователя Movie (0 — нет). */
    public long[] boxFrom;

    // заложенное
    public static final byte NONE = 0, AIMBOT_CAUGHT = 1, AIMBOT_FREE = 2, SMURF = 3, SHARING = 4, WIN_TRADE = 5,
            BOT_FARM = 6, FARM_BUYER = 7, GIFT_FRAUD = 8, FRAUD_RECIPIENT = 9;
    public byte[] planted;
    /** Параметр роли: у смурфа — основной игрок, у торгующего победами — напарник, у фермы и мошенников — получатель. */
    public int[] plantedWith;
    /** У разделяющего учётную запись — город второго человека (индекс справочника задержек). */
    public int[] sharerCity;

    /** Плановые покупки по времени создания (id покупки = индекс + 1). */
    public final List<Plans.Purchase> purchases = new ArrayList<>();
    /** Смены ника: платные — после покупки (ledger), бесплатные — сами по себе. */
    public final List<Plans.Rename> renames = new ArrayList<>();

    public int idx(int playerId) {
        return playerId - 1;
    }
}
