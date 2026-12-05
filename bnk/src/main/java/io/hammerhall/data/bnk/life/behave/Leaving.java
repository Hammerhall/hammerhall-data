package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;

/**
 * Уход клиента: накануне дня закрытия весь остаток каждого счёта (со входящими от наших клиентов) выдаётся клиенту —
 * проводка {@code closing} без перевода: сумма зависит от прохода, а id переводов не должны.
 */
public final class Leaving implements Behavior {
    @Override
    public String name() {
        return "leaving";
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Client cl = c.client;
        if (cl.left == null) return;
        LocalDate day = cl.left.minusDays(1);
        if (day.isBefore(c.from()) || !day.isBefore(c.toExclusive())) return;
        Rng r = c.rng("behave.leaving");
        long at = c.at(day, 17 + r.nextInt(3), r.nextInt(60), r.nextInt(60));
        for (Plan.Acc a : p.accounts()) {
            if (a.limit() != 0 || !(a.kind().equals("current") || a.kind().equals("card") || a.kind().equals("savings"))) {
                continue;
            }
            if (a.closed() == null || !a.closed().equals(cl.left)) continue;
            p.closing(at, a);
        }
    }
}
