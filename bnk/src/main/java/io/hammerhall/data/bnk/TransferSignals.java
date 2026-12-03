package io.hammerhall.data.bnk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class TransferSignals {
    static final long HOLD_SECONDS = 48 * 3600L;
    static final long HISTORY_SECONDS = 14 * BankModel.DAY;

    record Credit(long transfer, int sender, long at, long amountKop) {
    }

    private TransferSignals() {
    }

    static List<Credit> recentInflows(List<Credit> incoming, long outgoingAt, long outgoingKop) {
        List<Credit> evidence = new ArrayList<>();
        Set<Integer> senders = new HashSet<>();
        long total = 0;
        boolean recent = false;
        for (Credit credit : incoming) {
            if (credit.at() >= outgoingAt || outgoingAt - credit.at() > HISTORY_SECONDS) continue;
            evidence.add(credit);
            senders.add(credit.sender());
            total = Math.addExact(total, credit.amountKop());
            if (outgoingAt - credit.at() <= HOLD_SECONDS) recent = true;
        }
        return recent && senders.size() >= 2 && total >= outgoingKop ? List.copyOf(evidence) : List.of();
    }
}
