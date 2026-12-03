package io.hammerhall.data.bnk;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class BankAccess implements Module {
    static final Key<Map<Integer, List<Login>>> SUCCESSFUL = Key.of("access.successful");

    record Login(long id, long at) {
    }

    private record Device(int id, Long trustedAt, Long revokedAt) {
        boolean trusted(long at) {
            return trustedAt != null && trustedAt <= at && (revokedAt == null || revokedAt > at);
        }
    }

    private record Attempt(int device, long at, String outcome) {
    }

    @Override public String name() { return "access"; }
    @Override public List<String> requires() { return List.of("ledger"); }
    @Override public List<String> tables() { return List.of("bank_devices", "bank_logins"); }

    @Override
    public void generate(GenContext ctx) throws IOException {
        var devices = ctx.streamSink("bank_devices");
        var logins = ctx.streamSink("bank_logins");
        long cutoff = Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive());
        Map<Integer, List<Login>> successes = new HashMap<>();
        for (var client : ctx.get(BankCore.CLIENTS)) {
            if (client.person().bank != BankCatalog.DRAUPNIR) continue;
            long stop = client.primary().closed != null ? Math.min(cutoff, client.primary().closed) : cutoff;
            long first = client.primary().opened + 600;
            if (first >= stop) continue;
            int id = client.person().id;
            Rng rng = ctx.stream("access.devices").at(id);
            List<Attempt> attempts = profile(id, first, stop, rng, devices);
            attempts.sort(Comparator.comparingLong(Attempt::at));
            List<Login> accepted = new ArrayList<>();
            for (Attempt attempt : attempts) {
                long login = logins.rows() + 1;
                logins.add(login, attempt.device(), attempt.at(), attempt.outcome());
                if (attempt.outcome().equals("success")) accepted.add(new Login(login, attempt.at()));
            }
            successes.put(id, List.copyOf(accepted));
        }
        ctx.close("bank_devices");
        ctx.close("bank_logins");
        ctx.put(SUCCESSFUL, successes);
    }

    private static List<Attempt> profile(int client, long first, long stop, Rng rng, TableSink devices) throws IOException {
        long secondSeen = first + rng.between(20, 365) * BankModel.DAY;
        boolean secondExists = secondSeen < stop && rng.chance(0.61);
        long verification = secondSeen + 3 * 3600;
        Long secondTrusted = secondExists && verification < stop && rng.chance(0.87) ? verification : null;
        long change = verification + 2 * BankModel.DAY;
        Long revoked = secondTrusted != null && change < stop && rng.chance(0.36) ? change : null;

        var primary = new Device((int) devices.rows() + 1, first, revoked);
        devices.add(primary.id(), client, platform(rng), first, first, revoked);
        var attempts = new ArrayList<Attempt>();
        attempts.add(new Attempt(primary.id(), first, "success"));
        Device secondary = null;
        if (secondExists) {
            secondary = new Device((int) devices.rows() + 1, secondTrusted, null);
            devices.add(secondary.id(), client, platform(rng), secondSeen, secondTrusted, null);
            attempts.add(new Attempt(secondary.id(), secondSeen, "challenge_failed"));
            if (secondTrusted != null) attempts.add(new Attempt(secondary.id(), secondTrusted, "success"));
        }
        for (long at = first + 2 * BankModel.DAY; at < stop; at += rng.between(2, 9) * BankModel.DAY) {
            if (revoked != null && at >= revoked && rng.chance(0.09)) {
                attempts.add(new Attempt(primary.id(), at, "device_revoked"));
                continue;
            }
            Device chosen = secondary != null && secondary.trusted(at) && (!primary.trusted(at) || rng.chance(0.42))
                    ? secondary : primary;
            attempts.add(new Attempt(chosen.id(), at, rng.chance(0.045) ? "bad_credentials" : "success"));
        }
        return attempts;
    }

    private static String platform(Rng rng) {
        return rng.pick(List.of("android", "ios", "web"));
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("bank_logins", "outcome", "success"),
                Aggregate.countEq("bank_logins", "outcome", "device_revoked"));
    }
}
