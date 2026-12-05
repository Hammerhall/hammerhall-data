package io.hammerhall.data.bnk.life;

import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Справочник клиентов профиля для переводов между ними: номер клиента в списке ↔ банк, основной счёт (известен после
 * прохода 0) и даты, когда он открыт.
 */
final class Directory {
    private final List<Client> clients;
    private final int[][] byBank = new int[15][];
    final long[] mainAccount;
    final LocalDate[] mainOpened;
    final LocalDate[] mainClosed;
    final String[] mainCurrency;

    Directory(List<Client> clients) {
        this.clients = clients;
        List<List<Integer>> tmp = new ArrayList<>();
        for (int i = 0; i < 15; i++) tmp.add(new ArrayList<>());
        for (int i = 0; i < clients.size(); i++) tmp.get(clients.get(i).bankId).add(i);
        for (int b = 0; b < 15; b++) byBank[b] = tmp.get(b).stream().mapToInt(Integer::intValue).toArray();
        mainAccount = new long[clients.size()];
        mainOpened = new LocalDate[clients.size()];
        mainClosed = new LocalDate[clients.size()];
        mainCurrency = new String[clients.size()];
    }

    int size() {
        return clients.size();
    }

    Client client(int index) {
        return clients.get(index);
    }

    int pick(Rng r, Client self, int... bankIds) {
        int[] banks = bankIds.length == 0 ? new int[]{self.bankId} : bankIds;
        int total = 0;
        for (int b : banks) total += byBank[b].length;
        if (total <= 1) return -1;
        for (int attempt = 0; attempt < 4; attempt++) {
            int k = r.nextInt(total);
            for (int b : banks) {
                if (k < byBank[b].length) {
                    int idx = byBank[b][k];
                    if (clients.get(idx).id != self.id) return idx;
                    break;
                }
                k -= byBank[b].length;
            }
        }
        return -1;
    }

    /** Основной счёт клиента открыт в этот день — можно зачислить перевод. */
    boolean receives(int index, LocalDate day) {
        // накануне закрытия остаток выводится — зачислять уже некуда
        return mainAccount[index] != 0 && !day.isBefore(mainOpened[index])
                && (mainClosed[index] == null || day.isBefore(mainClosed[index].minusDays(1)));
    }
}
