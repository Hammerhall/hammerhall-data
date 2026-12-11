package io.hammerhall.data.spt.raw;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Две формы тела сообщения ленты. Строка {@code feed_messages} — нормализованная запись приёмника; тело — как прислал
 * поставщик:
 *
 * <ul>
 *   <li><b>«руна»</b> — плоский объект camelCase: {@code eventId}, {@code matchId}, {@code action}
 *       ({@code new}/{@code update}/{@code delete}), {@code type} (свой словарь: {@code yellowCard}, {@code freeKick} …),
 *       {@code minute} и {@code addedTime} (минута по табло и добавленная, как в строке), {@code teamId},
 *       {@code playerId} (пустое — {@code null}, ключ есть всегда), {@code sentAt} — ISO 8601 UTC с миллисекундами;</li>
 *   <li><b>«скальд»</b> — snake_case и вложенный {@code event}: {@code feed}, {@code msg_type}
 *       ({@code event.created}/{@code event.amended}/{@code event.retracted}), {@code fixture_id}, {@code event} —
 *       {@code id}, {@code category} (заглавными), {@code period}, {@code clock} — часы матча «ММ:СС» (второй тайм — с
 *       45:00, дополнительное время — с 90:00 и 105:00, серия пенальти — «120:00»), {@code team} и {@code player} —
 *       объектами {@code {"id": …}} и только если есть; {@code sent_ts} — миллисекунды Unix.</li>
 * </ul>
 */
public final class FeedForms {
    private FeedForms() {
    }

    /** Виды событий ленты (как в {@code feed_messages.kind}) и их имена у поставщиков. */
    static final List<String> KINDS = List.of("period_start", "period_end", "goal", "own_goal", "shot", "corner", "foul",
            "free_kick", "goal_kick", "offside", "save", "yellow", "second_yellow", "red", "substitution", "var");
    static final List<String> RUNA_TYPES = List.of("periodStart", "periodEnd", "goal", "ownGoal", "shot", "corner", "foul",
            "freeKick", "goalKick", "offside", "save", "yellowCard", "secondYellowCard", "redCard", "substitution", "varReview");
    static final List<String> SKALD_CATEGORIES = List.of("PERIOD_START", "PERIOD_END", "GOAL", "OWN_GOAL", "SHOT", "CORNER",
            "FOUL", "FREE_KICK", "GOAL_KICK", "OFFSIDE", "SAVE", "YELLOW_CARD", "SECOND_YELLOW", "RED_CARD", "SUBSTITUTION",
            "VAR");
    static final List<String> ACTIONS = List.of("new", "update", "delete");
    static final List<String> SKALD_TYPES = List.of("event.created", "event.amended", "event.retracted");

    /** Начало периода по часам матча, минуты: тайм 1 — 0, тайм 2 — 45, дополнительные — 90 и 105, серия — 120. */
    static int base(int period) {
        return switch (period) {
            case 1 -> 0;
            case 2 -> 45;
            case 3 -> 90;
            case 4 -> 105;
            default -> 120;
        };
    }

    /** Минута по табло и добавленная (−1 — нет) по периоду и миллисекундам от его начала — правило ленты. */
    static int[] minute(int period, int periodMs) {
        if (period == 5) return new int[]{120, -1};
        int len = period <= 2 ? 45 : 15;
        int m = periodMs / 60_000 + 1;
        if (m > len) return new int[]{base(period) + len, m - len};
        return new int[]{base(period) + m, -1};
    }

    /** Часы матча «ММ:СС»: от начала матча до момента события (у серии пенальти часы стоят — «120:00»). */
    static String clock(int period, int periodMs) {
        if (period == 5) return "120:00";
        int sec = base(period) * 60 + periodMs / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60);
    }

    /** Часы «ММ:СС» → секунды от начала матча; −1 — не по форме. */
    static int clockSeconds(String s) {
        int c = s == null ? -1 : s.indexOf(':');
        if (c < 2 || s.length() - c != 3) return -1;
        try {
            int mm = Integer.parseInt(s.substring(0, c)), ss = Integer.parseInt(s.substring(c + 1));
            return mm < 0 || ss < 0 || ss > 59 ? -1 : mm * 60 + ss;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Минута по табло и добавленная по часам и периоду тела «скальда» — обратное к {@link #clock}. */
    static int[] minuteOfClock(int period, String clock) {
        int sec = clockSeconds(clock);
        if (sec < 0 || period < 1 || period > 5) return null;
        if (period == 5) return "120:00".equals(clock) ? new int[]{120, -1} : null;
        int ms = (sec - base(period) * 60) * 1000;
        return ms < 0 ? null : minute(period, ms);
    }

    /** Момент ISO 8601 UTC с миллисекундами всегда (три знака): {@code 2027-03-14T18:05:12.340Z}. */
    static String isoMs(long epochMs) {
        long s = Math.floorDiv(epochMs, 1000);
        long ms = Math.floorMod(epochMs, 1000L);
        String t = Instant.ofEpochSecond(s).toString();
        return t.substring(0, t.length() - 1) + String.format(Locale.ROOT, ".%03dZ", ms);
    }

    /** Тело «руны». */
    static Map<String, Object> runa(String eventId, int match, int action, int kind, int minute, int stoppage, Integer club,
                                    Integer player, long sentMs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eventId", eventId);
        m.put("matchId", (long) match);
        m.put("action", ACTIONS.get(action));
        m.put("type", RUNA_TYPES.get(kind));
        m.put("minute", (long) minute);
        m.put("addedTime", stoppage < 0 ? null : (Object) (long) stoppage);
        m.put("teamId", club == null ? null : (Object) (long) club);
        m.put("playerId", player == null ? null : (Object) (long) player);
        m.put("sentAt", isoMs(sentMs));
        return m;
    }

    /** Тело «скальда». */
    static Map<String, Object> skald(String eventId, int match, int action, int kind, int period, String clock, Integer club,
                                     Integer player, long sentMs) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("id", eventId);
        ev.put("category", SKALD_CATEGORIES.get(kind));
        ev.put("period", (long) period);
        ev.put("clock", clock);
        if (club != null) ev.put("team", idObject(club));
        if (player != null) ev.put("player", idObject(player));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("feed", "skald");
        m.put("msg_type", SKALD_TYPES.get(action));
        m.put("fixture_id", (long) match);
        m.put("event", ev);
        m.put("sent_ts", sentMs);
        return m;
    }

    private static Map<String, Object> idObject(int id) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", (long) id);
        return m;
    }
}
