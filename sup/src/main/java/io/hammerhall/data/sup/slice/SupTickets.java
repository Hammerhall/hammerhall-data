package io.hammerhall.data.sup.slice;

import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;

/**
 * Заявка в срезе — как {@code DeskModule.inProfile} генератора, по строке выпуска:
 * <ol>
 *   <li>есть автор ({@code requester_id} — запись бренда или профиль поддержки) — своя, если своя запись: человек
 *       заявки — человек записи;</li>
 *   <li>автора нет и {@code type = problem} — заявка-проблема по инциденту «Хвергельмира»: целиком (одни во всех
 *       профилях);</li>
 *   <li>автора нет — спам: жребий генератора {@code unit(0, «sup.desk.profile», id − 1)} (seed 0, номер слота
 *       {@code id − 1}) меньше доли среза — срез ⊂ {@code small} при доле ≤ 1 %.</li>
 * </ol>
 */
public final class SupTickets implements SliceRule {
    public static final String NAME = "SupTickets";
    /** Поток и seed отбора спама генератором (у спама нет человека). */
    public static final String SPAM_STREAM = "sup.desk.profile";
    public static final long SPAM_SEED = 0L;

    private int id, requester, type;
    private OwnKeys records;
    private Draw spam;

    @Override
    public void bind(RuleContext ctx) {
        id = ctx.col("id");
        requester = ctx.col("requester_id");
        type = ctx.col("type");
        records = ctx.own("mdm_records");
        spam = ctx.draw(SPAM_STREAM, SPAM_SEED);
    }

    @Override
    public boolean keep(Row row) {
        if (!row.isNull(requester)) return records.contains(row.asLong(requester));
        if ("problem".equals(row.text(type))) return true;
        return spam.pick(row.asLong(id) - 1);
    }
}
