package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankAccess.Login;
import io.hammerhall.data.bnk.BankCore.PeerTransfer;
import io.hammerhall.data.bnk.BankModel.Account;
import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.bnk.TransferSignals.Credit;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.hammerhall.data.bnk.BankModel.DAY;
import static io.hammerhall.data.bnk.TransferSignals.HOLD_SECONDS;

final class BankAntifraud implements Module {
    static final Key<Map<String, Long>> COVERAGE = Key.of("antifraud.coverage");

    private record Watch(int id, Account target, long listedAt) {
    }

    private record Pair(int first, int second) {
        static Pair between(Account from, Account to) {
            return new Pair(Math.min(from.person.id, to.person.id), Math.max(from.person.id, to.person.id));
        }
    }

    private record Request(Account sender, Account recipient, long at, long amountKop) {
    }

    @Override public String name() { return "antifraud"; }
    @Override public List<String> requires() { return List.of("ledger", "access"); }
    @Override public List<String> tables() { return List.of("fraud_watchlist", "fraud_cases", "fraud_case_evidence"); }

    @Override
    public void generate(GenContext ctx) throws IOException {
        var watchlist = ctx.streamSink("fraud_watchlist");
        var cases = ctx.streamSink("fraud_cases");
        var evidence = ctx.streamSink("fraud_case_evidence");
        var history = new History(ctx, watchlist, cases, evidence);
        List<PeerTransfer> peers = ctx.get(BankCore.PEER_TRANSFERS);
        List<Account> accounts = ctx.get(BankCore.CLIENTS).stream().map(Client::primary)
                .filter(account -> account.person.bank == BankCatalog.DRAUPNIR && account.closed == null).toList();
        history.prepareWatchlist(accounts, peers);
        ctx.close("fraud_watchlist");
        history.reviewTransfers(peers);
        history.submitRequests(accounts);
        ctx.close("fraud_cases");
        ctx.close("fraud_case_evidence");
        ctx.put(COVERAGE, history.coverage);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("fraud_cases", "status", "pending"),
                Aggregate.countEq("fraud_cases", "status", "released"),
                Aggregate.countEq("fraud_cases", "status", "declined"),
                Aggregate.countEq("fraud_cases", "status", "flagged"));
    }

    private static final class History {
        final Map<String, Long> coverage = new LinkedHashMap<>();
        private final GenContext ctx;
        private final long cutoff;
        private final TableSink watchlist;
        private final TableSink cases;
        private final TableSink evidence;
        private final Map<Integer, List<Login>> sessions;
        private final Map<Integer, Watch> watched = new LinkedHashMap<>();

        History(GenContext ctx, TableSink watchlist, TableSink cases, TableSink evidence) {
            this.ctx = ctx;
            this.watchlist = watchlist;
            this.cases = cases;
            this.evidence = evidence;
            sessions = ctx.get(BankAccess.SUCCESSFUL);
            cutoff = Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive());
            for (String status : List.of("pending", "released", "declined", "flagged")) coverage.put(status, 0L);
        }

        void prepareWatchlist(List<Account> accounts, List<PeerTransfer> peers) throws IOException {
            Map<Integer, Long> lastIncoming = new HashMap<>();
            for (PeerTransfer transfer : peers) lastIncoming.put(transfer.recipient().id, transfer.at());
            for (Account a : accounts) {
                Rng rng = ctx.stream("fraud.watchlist").at(a.person.id);
                if (!rng.chance(0.016)) continue;
                long since = Math.max(a.opened + DAY, cutoff - rng.between(8, 30) * DAY);
                long listed = Math.max(since, lastIncoming.getOrDefault(a.id, since - 1) + 1);
                if (listed >= cutoff - 3 * DAY) continue;
                int id = (int) watchlist.rows() + 1;
                watchlist.add(id, a.id, listed, "synthetic");
                watched.put(a.id, new Watch(id, a, listed));
            }
        }

        void reviewTransfers(List<PeerTransfer> peers) throws IOException {
            Map<Integer, List<Credit>> incoming = new HashMap<>();
            Set<Pair> known = new HashSet<>();
            for (PeerTransfer tx : peers) {
                long t = tx.at();
                List<Credit> related = TransferSignals.recentInflows(incoming.getOrDefault(tx.sender().id, List.of()),
                        t, tx.amountKop());
                Login login = lastLogin(tx.sender(), t);
                if (!related.isEmpty() && login != null && t + 60 < cutoff) {
                    var request = new Request(tx.sender(), tx.recipient(), t, tx.amountKop());
                    long id = add(request, login, null, tx.id(), null, t + 60, "rapid_pass_through", "flagged");
                    for (Credit credit : related.stream().sorted(Comparator.comparingLong(Credit::transfer)).toList()) {
                        evidence.add(id, credit.transfer());
                    }
                } else if (ctx.stream("fraud.reviews").at(tx.id()).chance(0.011)) {
                    long requestedAt = t - HOLD_SECONDS;
                    var request = new Request(tx.sender(), tx.recipient(), requestedAt, tx.amountKop());
                    Login earlier = lastLogin(tx.sender(), requestedAt);
                    if (earlier != null && tx.sender().active(requestedAt) && tx.recipient().active(requestedAt)) {
                        add(request, earlier, null, tx.id(), t, t, "routine_review", "released");
                    }
                }
                if (known.add(Pair.between(tx.sender(), tx.recipient()))) {
                    incoming.computeIfAbsent(tx.recipient().id, unused -> new ArrayList<>())
                            .add(new Credit(tx.id(), tx.sender().person.id, t, tx.amountKop()));
                }
            }
        }

        void submitRequests(List<Account> accounts) throws IOException {
            if (accounts.size() < 2) return;
            for (Watch watch : watched.values()) {
                Rng rng = ctx.stream("fraud.deny").at(watch.id());
                Account sender = rng.pick(accounts);
                long time = Math.max(watch.listedAt(), cutoff - (rng.between(1, 45) * 3600L));
                Login login = lastLogin(sender, time);
                if (sender != watch.target() && sender.active(time) && login != null) {
                    var request = new Request(sender, watch.target(), time, amount(rng));
                    add(request, login, watch.id(), null, null, time, "watchlist_match", "declined");
                }
            }
            List<Account> targets = accounts.stream().filter(a -> !watched.containsKey(a.id)).toList();
            if (targets.size() < 2) return;
            for (Account sender : accounts) {
                Rng rng = ctx.stream("fraud.requests").at(sender.person.id);
                int draw = rng.nextInt(100);
                if (draw >= 4) continue;
                boolean reported = draw >= 2;
                long time = cutoff - (reported ? rng.between(70, 180) : rng.between(3, 42)) * 3600L;
                Account target = rng.pick(targets);
                Login login = lastLogin(sender, time);
                if (target == sender || !target.active(time) || !sender.active(time) || login == null) continue;
                var request = new Request(sender, target, time, amount(rng));
                Long resolved = reported ? time + rng.between(2, 20) * 3600L : null;
                add(request, login, null, null, time + HOLD_SECONDS, resolved,
                        reported ? "customer_report" : "routine_review", reported ? "declined" : "pending");
            }
        }

        private Login lastLogin(Account a, long at) {
            List<Login> logins = sessions.getOrDefault(a.person.id, List.of());
            for (int i = logins.size() - 1; i >= 0; i--) {
                Login login = logins.get(i);
                if (login.at() <= at) return at - login.at() <= TransferSignals.HISTORY_SECONDS ? login : null;
            }
            return null;
        }

        private long add(Request r, Login login, Integer watch, Long transfer, Long hold, Long resolved,
                         String reason, String status) throws IOException {
            long id = cases.rows() + 1;
            cases.add(id, r.sender().id, r.recipient().id, login.id(), watch, transfer, r.at(), hold,
                    resolved, r.amountKop(), reason, status);
            coverage.merge(status, 1L, Long::sum);
            return id;
        }

        private static long amount(Rng rng) {
            return rng.between(5_000, 95_000) * 100L;
        }
    }
}
