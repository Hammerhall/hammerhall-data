package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Устройства и входы в приложение и интернет-банк. Ничего не стоят денег — строки пишутся одним динамическим событием в
 * начале жизни клиента в окне (id идут по клиентам, внутри клиента — по времени входа).
 */
public final class Access implements Behavior {
    /** Страны, где у айфона большая доля (остальные — больше Android). */
    static final Set<String> IOS_HEAVY = Set.of("USA", "GBR", "JPN", "ARE", "FRA", "DEU");
    /** Входов в месяц у клиента со средней активностью (весь набор full — ≈ 15 млн). */
    static final double LOGINS_PER_MONTH = 1.6;

    record Device(long id, String platform, long firstSeen) {
    }

    @Override
    public String name() {
        return "access";
    }

    @Override
    public List<String> tables() {
        return List.of("devices", "logins");
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        LocalDate from = c.from();
        LocalDate to = c.toExclusive();
        if (!from.isBefore(to)) return;
        long start = Math.max(c.period().startEpoch(), c.at(from, 0, 0, 1));
        long end = Math.min(c.period().nowEpoch(), c.at(to, 0, 0, 0));
        if (end <= start) return;
        p.dynamic(start, (v, plan) -> {
            Rng r = c.rng("access");
            String country = c.bank.country();
            int n = 1 + (r.chance(0.45) ? 1 : 0) + (r.chance(0.12) ? 1 : 0);
            List<Device> devices = new ArrayList<>();
            double ios = IOS_HEAVY.contains(country) ? 0.55 : 0.25;
            long span = end - start;
            for (int i = 0; i < n; i++) {
                String platform = i == 0 ? (r.chance(ios) ? "ios" : "android")
                        : r.chance(0.5) ? "web" : (r.chance(ios) ? "ios" : "android");
                long first = i == 0 ? start + r.nextInt(3_600) : start + (long) (r.nextDouble() * span * 0.8);
                long id = v.nextId("devices");
                devices.add(new Device(id, platform, first));
                v.row("devices", id, c.client.id, platform, first, r.chance(0.85));
            }
            double months = span / (30.4 * 86_400.0);
            int logins = r.poisson(LOGINS_PER_MONTH * c.client.activity * months);
            long[] times = new long[logins];
            for (int i = 0; i < logins; i++) times[i] = start + (long) (r.nextDouble() * span);
            java.util.Arrays.sort(times);
            int wrongInRow = 0;
            for (long at : times) {
                List<Device> seen = new ArrayList<>();
                for (Device x : devices) if (x.firstSeen() <= at) seen.add(x);
                if (seen.isEmpty()) continue;
                Device d = seen.size() == 1 || r.chance(0.7) ? seen.getFirst() : seen.get(1 + r.nextInt(seen.size() - 1));
                String result;
                if (wrongInRow >= 3) {
                    result = "blocked";
                    wrongInRow = 0;
                } else if (r.chance(0.035)) {
                    result = "wrong_password";
                    wrongInRow++;
                } else {
                    result = "success";
                    wrongInRow = 0;
                }
                String where = r.chance(0.012) ? abroad(country, r) : country;
                v.row("logins", v.nextId("logins"), c.client.id, d.id(), at, result, where);
            }
        });
    }

    private static final String[] TRAVEL = {"TUR", "ARE", "THA", "EGY", "CHN", "ITA", "ESP", "FRA", "DEU", "USA", "GBR",
            "JPN", "GEO", "ARM", "KAZ"};

    static String abroad(String home, Rng r) {
        for (int i = 0; i < 5; i++) {
            String c = TRAVEL[r.nextInt(TRAVEL.length)];
            if (!c.equals(home)) return c;
        }
        return home.equals("USA") ? "CAN" : "USA";
    }
}
