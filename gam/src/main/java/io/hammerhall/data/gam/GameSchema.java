package io.hammerhall.data.gam;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.gam.people.PeopleTables;
import io.hammerhall.data.gam.play.PlayTables;
import io.hammerhall.data.gam.replay.ReplayTables;
import io.hammerhall.data.gam.world.WorldTables;

/** Схема выпуска {@code gam-data-v1}: 39 таблиц в шести группах (в каждой — не больше 12). */
public final class GameSchema {
    public static final String VERSION = "gam-data-v1";

    private GameSchema() {
    }

    public static Schema build() {
        Schema s = new Schema("gam", VERSION);
        s.group(WorldTables.GROUP, "Мир игры: регионы, сервера, задержки, герои, карты, сезоны, патчи, баланс, события, "
                + "инциденты", true);
        s.group(PeopleTables.GROUP, "Игроки: учётные записи, ники, устройства, привязки подписки, награды, друзья, кланы");
        s.group(PlayTables.GROUP, "Игра: сессии, группы, заявки, матчи, участия, сезонный рейтинг");
        s.group(PlayTables.ECONOMY, "Экономика: предметы, предложения, цены, витрина, покупки, журнал кошелька, инвентарь, «Сага»");
        s.group(PlayTables.FAIR, "Честная игра: жалобы, сигналы античита, санкции");
        s.group(ReplayTables.GROUP, "Записи поединков: тики, команды, снимки, выстрелы");
        WorldTables.define(s);
        PeopleTables.define(s);
        PlayTables.define(s);
        WorldTables.defineCatalog(s);
        PlayTables.defineEconomy(s);
        PlayTables.defineFair(s);
        ReplayTables.define(s);
        return s;
    }
}
