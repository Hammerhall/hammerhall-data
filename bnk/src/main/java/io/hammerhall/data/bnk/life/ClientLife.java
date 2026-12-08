package io.hammerhall.data.bnk.life;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** Всё, что видит поведение о клиенте и мире; окно жизни клиента — {@link #from()} … {@link #to()} (до «сейчас»). */
public final class ClientLife {
    public final Client client;
    public final Bank bank;
    public final World world;
    public final GenContext ctx;
    public final ZoneId zone;
    final Directory directory;

    ClientLife(Client client, Bank bank, World world, GenContext ctx, Directory directory) {
        this.client = client;
        this.bank = bank;
        this.world = world;
        this.ctx = ctx;
        this.zone = ZoneId.of(client.zone != null ? client.zone : bank.zone());
        this.directory = directory;
    }

    /** Случайность поведения: поток {@code bnk.<смысл>}, ключ — клиент. */
    public Rng rng(String stream) {
        return ctx.stream("bnk." + stream).at(client.id);
    }

    /** Случайность на день: поток {@code bnk.<смысл>}, ключ — клиент и дата. */
    public Rng rng(String stream, LocalDate day) {
        return ctx.stream("bnk." + stream).at(client.id, day);
    }

    public Period period() {
        return ctx.period();
    }

    /** Первый день жизни в окне: начало окна или день прихода. */
    public LocalDate from() {
        LocalDate f = ctx.period().from();
        return client.joined.isAfter(f) ? client.joined : f;
    }

    /** Последний день (исключая): уход или день «сейчас» выгрузки. */
    public LocalDate toExclusive() {
        LocalDate now = Period.localDate(ctx.period().nowEpoch(), zone);
        return client.left != null && client.left.isBefore(now) ? client.left : now;
    }

    /** Пришёл до начала окна — у счетов есть остаток на начало. */
    public boolean before() {
        return client.joined.isBefore(ctx.period().from());
    }

    /** Момент — местное время клиента. */
    public long at(LocalDate day, int hour, int minute, int second) {
        return Period.epochOf(LocalDateTime.of(day, java.time.LocalTime.of(hour, minute, second)), zone);
    }

    /** Местный день момента. */
    public LocalDate day(long epochSecond) {
        return Period.localDate(epochSecond, zone);
    }

    /**
     * Момент не раньше начала окна (полночь UTC первого дня): раньше — сдвинут вперёд на целые часы, минуты и секунды
     * те же. Восточнее UTC+10 утро первого дня окна — ещё до его начала (Камчатка, UTC+12: 11:22 01.10.2025 — это
     * 23:22 UTC 30.09), а события до начала окна движок не исполняет ({@link Exec}). Для событий, от которых зависят
     * следующие (выдача кредита: id кредита и деньги на текущий счёт). Местный день сдвиг не меняет: начало окна у
     * поясов восточнее UTC — уже первый день окна.
     */
    public long notBeforeStart(long at) {
        return notBefore(at, ctx.period().startEpoch());
    }

    static long notBefore(long at, long start) {
        return at >= start ? at : at + Math.ceilDiv(start - at, 3_600L) * 3_600L;
    }

    /** Другой клиент профиля для перевода: того же банка или любого из {@code bankIds}; −1 — некому. */
    public int peer(Rng r, int... bankIds) {
        return directory.pick(r, client, bankIds);
    }

    /** Клиент по номеру в списке профиля (для имени и банка получателя). */
    public Client peerClient(int index) {
        return directory.client(index);
    }
}
