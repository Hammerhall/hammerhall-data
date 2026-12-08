package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы модуля {@code player} — плеер «Свартальвхейма» (синтетика): семь таблиц в двух группах — «Приложения и
 * доставка» (версии приложения по платформам, лестница качеств, точки CDN, версии на устройствах) и «Плеер» (сессии,
 * события, отсчёты). Каждый просмотр {@code views} — ровно одна сессия {@code played}; сверх — отказы старта и уходы до
 * первого кадра. {@code city_id} точки — город World ({@code wld-data-v1}) мягкой ссылкой. Моменты — секунды Unix (UTC);
 * у событий и отсчётов {@code at} — по часам устройства (с миллисекундами в {@code ms}), {@code received_at} — приход на
 * сервер. {@link #addTo} дописывает таблицы в схему набора после таблиц синтетики {@code site}: прежние таблицы и их
 * порядок не меняются.
 */
public final class PlayerSchema {
    private PlayerSchema() {
    }

    /** Таблицы модуля {@code player} — в порядке описания. */
    public static final List<String> TABLES = List.of("app_versions", "renditions", "cdn_edges", "device_apps",
            "player_sessions", "player_events", "player_heartbeats");

    public static final String[] PLATFORMS = {"android", "ios", "android_tv", "box", "tvos", "tizen", "webos", "web"};
    public static final String[] QUALITIES = {"SD", "HD", "FHD", "UHD"};
    public static final String[] CODECS = {"avc", "hevc"};
    public static final String[] OUTCOMES = {"played", "failed", "abandoned"};
    public static final String[] END_REASONS = {"completed", "credits", "next_episode", "still_watching", "user_exit", "error"};
    public static final String[] NETWORKS = {"wifi", "cellular", "ethernet"};
    /** Коды ошибок: {@code vsf_*} — отказ старта (до первого кадра), {@code mid_*} — во время игры. */
    public static final String[] ERRORS = {"vsf_edge_timeout", "vsf_http_5xx", "vsf_drm_license", "vsf_decoder_init",
            "mid_decoder_error", "mid_network_lost"};
    public static final String[] EVENTS = {"request", "first_frame", "pause", "resume", "seek", "skip_intro", "stall_start",
            "stall_end", "quality_change", "ad_start", "ad_end", "error", "still_watching", "next_episode", "end"};
    static final String WLD = "wld-data-v1";

    public static void addTo(Schema s) {
        s.group("delivery", "Приложения и доставка: версии приложения по платформам, лестница качеств, точки CDN, версии "
                        + "на устройствах")
                .group("player", "Плеер: сессии воспроизведения, события плеера, отсчёты раз в минуту");

        s.add(Table.of("app_versions", "delivery", "Версии приложения «Свартальвхейма» по платформам (у приставки — прошивка): "
                        + "выпуск, конец поэтапной раскатки, отзыв")
                .title("Версии приложения")
                .col("id", INT, "Версия — по моменту выпуска")
                .col("platform", TEXT, "Платформа: телефоны и планшеты Android и iOS, Android TV, приставка «Свартальвхейм "
                        + "Бокс» (прошивка), приставки tvOS, телевизоры Tizen и webOS, сайт").values(PLATFORMS)
                .col("version", TEXT, "Номер: major.minor.patch")
                .col("released_at", MOMENT, "Выпущена: начало раскатки")
                .col("rollout_until", MOMENT, "Конец поэтапной раскатки — с него версия доступна всем устройствам платформы "
                        + "(у сайта и магазинов телевизоров — сразу)")
                .col("withdrawn_at", MOMENT, "Отозвана: новых установок нет (у сайта — откат)").nullable()
                .pk("id")
                .unique("platform", "version")
                .check("rollout", "rollout_until >= released_at")
                .check("withdrawn", "withdrawn_at IS NULL OR withdrawn_at > released_at"));

        s.add(Table.of("renditions", "delivery", "Лестница качеств потока: качество, кадр, битрейт, кодек, HDR — ступени "
                        + "SD … UHD просмотров (views.quality)")
                .title("Лестница качеств")
                .col("id", INT, "Ступень: сначала H.264 по битрейту, затем HEVC")
                .col("quality", TEXT, "Качество (как views.quality)").values(QUALITIES)
                .col("width", SMALLINT, "Ширина кадра, пикселей")
                .col("height", SMALLINT, "Высота кадра, пикселей")
                .col("kbps", INT, "Битрейт, кбит/с")
                .col("codec", TEXT, "Кодек: H.264 (avc) или HEVC").values(CODECS)
                .col("hdr", BOOL, "HDR")
                .pk("id")
                .check("kbps", "kbps > 0"));

        s.add(Table.of("cdn_edges", "delivery", "Точки CDN: 24 в России и 6 за рубежом — в городах с наибольшим числом "
                        + "ожидаемых зрителей; код — ИАТА главного аэропорта города и номер")
                .title("Точки CDN")
                .col("id", INT, "Точка: сначала Россия, затем зарубежные — по ожидаемым зрителям")
                .col("code", TEXT, "Код: ИАТА главного аэропорта города (air-data-v1) и номер точки в городе")
                .col("city_id", INT, "Город — id города World (wld-data-v1, cities.id = geonameid); мягкая ссылка").source(WLD)
                .col("country_code", TEXT, "Страна — ISO 3166-1 alpha-3")
                .col("opened_at", MOMENT, "Открыта")
                .col("closed_at", MOMENT, "Закрыта; пусто — работает на срез").nullable()
                .col("capacity_gbps", SMALLINT, "Пропускная способность, Гбит/с")
                .pk("id")
                .unique("code")
                .check("closed", "closed_at IS NULL OR closed_at > opened_at"));

        s.add(Table.of("device_apps", "delivery", "Версия приложения на устройстве с момента: установки и обновления; у сайта — "
                        + "с первой сессии после выпуска")
                .title("Версии на устройствах")
                .col("device_id", INT, "Устройство").ref("devices")
                .col("seq", SMALLINT, "Номер установки на устройстве, с 1")
                .col("version_id", INT, "Версия").ref("app_versions")
                .col("installed_at", MOMENT, "Стоит с этого момента (у устройств старше таблицы версий — первая строка — "
                        + "установка первой версии платформы)")
                .pk("device_id", "seq")
                .index("version_id"));

        s.add(Table.of("player_sessions", "player", "Сессии плеера: у каждого просмотра (views) — ровно одна удачная "
                        + "(played), сверх — отказы старта (failed) и уходы до первого кадра (abandoned); версия, точка CDN, "
                        + "сеть, старт, игра, паузы, остановки, качество, объём")
                .title("Сессии плеера")
                .col("id", INT, "Сессия — по началу")
                .col("view_id", INT, "Просмотр (у played); у неудачных — пусто").ref("views").nullable()
                .col("user_id", INT, "Пользователь").ref("users")
                .col("device_id", INT, "Устройство").ref("devices")
                .col("version_id", INT, "Версия приложения на устройстве в момент начала").ref("app_versions")
                .col("edge_id", INT, "Точка CDN").ref("cdn_edges")
                .col("movie_id", INT, "Фильм; пусто — своё").ref("movies").nullable()
                .col("original_id", INT, "Свой сериал или фильм").ref("originals").nullable()
                .col("episode_no", SMALLINT, "Серия своего сериала").nullable()
                .col("started_at", MOMENT, "Начало — запрос воспроизведения (у played — views.started_at)")
                .col("startup_ms", INT, "До первого кадра, мс; пусто — первого кадра не было").nullable()
                .col("ended_at", MOMENT, "Конец; пусто — идёт на срез").nullable()
                .col("outcome", TEXT, "Исход: сыграла, отказ старта, уход до первого кадра").values(OUTCOMES)
                .col("end_reason", TEXT, "Чем кончилась: дошла до конца, закрыта на титрах, «далее», не ответили «вы ещё "
                        + "смотрите?», закрыл зритель, ошибка; пусто — идёт на срез").values(END_REASONS).nullable()
                .col("start_position_s", INT, "Позиция в фильме или серии в начале, с (продолжение — с прежней)")
                .col("end_position_s", INT, "Позиция в конце, с; пусто — идёт на срез").nullable()
                .col("play_s", INT, "Секунд игры содержимого (без рекламы, пауз и остановок)")
                .col("pause_s", INT, "Секунд на паузе")
                .col("ad_s", INT, "Секунд рекламы (у бесплатного доступа)")
                .col("stalls", INT, "Остановок на подгрузку")
                .col("stall_ms", INT, "Остановки, мс")
                .col("switches", INT, "Переключений качества")
                .col("avg_kbps", INT, "Средний битрейт содержимого, кбит/с; пусто — без игры").nullable()
                .col("top_quality", TEXT, "Верхнее качество за сессию (у played — views.quality)").values(QUALITIES).nullable()
                .col("mb", INT, "Получено содержимого, МБ").nullable()
                .col("network", TEXT, "Сеть устройства").values(NETWORKS)
                .col("error_code", TEXT, "Код ошибки, которой кончилась сессия").values(ERRORS).nullable()
                .pk("id")
                .unique("view_id")
                .index("user_id")
                .index("device_id")
                .check("what", "(movie_id IS NULL) <> (original_id IS NULL)")
                .check("played", "(outcome = 'played') = (view_id IS NOT NULL) AND (outcome = 'played') = (startup_ms IS NOT NULL)")
                .check("ended", "(ended_at IS NULL) = (end_reason IS NULL) AND (ended_at IS NULL) = (end_position_s IS NULL) AND (ended_at IS NULL OR ended_at >= started_at)")
                .check("error", "(error_code IS NOT NULL) = (end_reason IS NOT DISTINCT FROM 'error')")
                .check("play", "play_s >= 0 AND pause_s >= 0 AND ad_s >= 0 AND stalls >= 0 AND stall_ms >= 0"));

        s.add(Table.of("player_events", "player", "События плеера за всё окно: запрос, первый кадр, пауза и продолжение, "
                        + "перемотка, пропуск заставки, остановка и её конец, смена качества, реклама, ошибка, «вы ещё "
                        + "смотрите?», «далее», конец; момент по часам устройства и приход на сервер")
                .title("События плеера")
                .col("session_id", INT, "Сессия").ref("player_sessions")
                .col("seq", SMALLINT, "Номер события в сессии, с 1")
                .col("kind", TEXT, "Событие").values(EVENTS)
                .col("at", MOMENT, "Момент по часам устройства")
                .col("ms", SMALLINT, "Миллисекунды момента at (0–999)")
                .col("received_at", MOMENT, "Пришло на сервер")
                .col("position_s", INT, "Позиция в фильме или серии, с")
                .col("rendition_id", INT, "Ступень качества после события; пусто — до первого кадра").ref("renditions").nullable()
                .col("value", BIGINT, "Значение: first_frame — до кадра, мс; resume — пауза, мс; seek и skip_intro — куда, с; "
                        + "stall_end — остановка, мс; quality_change — прежняя ступень; ad_start — блок рекламы, с; "
                        + "still_watching — ответ, мс (пусто — не ответили)").nullable()
                .col("error_code", TEXT, "Код ошибки (у error)").values(ERRORS).nullable()
                .pk("session_id", "seq"));

        s.add(Table.of("player_heartbeats", "player", "Отсчёты плеера раз в 60 с игры (и остановок, и рекламы) за всё окно: "
                        + "позиция, ступень, оценка канала, буфер; поздние — пачкой, копии — при повторе отправки")
                .title("Отсчёты плеера")
                .col("session_id", INT, "Сессия").ref("player_sessions")
                .col("seq", INT, "Номер отсчёта в сессии, с 1 (у копии — тот же)")
                .col("at", MOMENT, "Момент по часам устройства")
                .col("ms", SMALLINT, "Миллисекунды момента at (0–999)")
                .col("received_at", MOMENT, "Пришёл на сервер (копия — позже первой)")
                .col("position_s", INT, "Позиция в фильме или серии, с")
                .col("rendition_id", INT, "Ступень качества").ref("renditions")
                .col("bandwidth_kbps", INT, "Оценка канала плеером, кбит/с")
                .col("buffer_ms", INT, "Буфер впереди позиции, мс")
                .col("stall_ms", INT, "Остановки с прошлого отсчёта, мс")
                .col("dropped_frames", INT, "Потерянных кадров с прошлого отсчёта")
                .pk("session_id", "seq", "received_at"));
    }
}
