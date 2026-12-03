package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.TransferSignals.Credit;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.hammerhall.data.bnk.BankModel.DAY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferSignalsTest {
    private static final long OUTGOING_AT = 30 * DAY;

    @Test
    void requiresDistinctNewSendersAndEnoughConfirmedIncomingMoney() {
        var recent = new Credit(1, 10, OUTGOING_AT - DAY, 500);
        var other = new Credit(2, 20, OUTGOING_AT - 6 * DAY, 400);
        assertEquals(List.of(recent, other), TransferSignals.recentInflows(List.of(recent, other), OUTGOING_AT, 900));
        assertTrue(TransferSignals.recentInflows(List.of(recent, other), OUTGOING_AT, 901).isEmpty());

        var sameSender = new Credit(3, 10, OUTGOING_AT - 2 * DAY, 900);
        assertTrue(TransferSignals.recentInflows(List.of(recent, sameSender), OUTGOING_AT, 900).isEmpty());
    }

    @Test
    void ignoresFutureAndOldCreditsAndRequiresARecentCredit() {
        var older = new Credit(1, 10, OUTGOING_AT - 3 * DAY, 900);
        var outsideWindow = new Credit(2, 20, OUTGOING_AT - 15 * DAY, 900);
        var future = new Credit(3, 30, OUTGOING_AT, 900);
        assertTrue(TransferSignals.recentInflows(List.of(older, outsideWindow, future), OUTGOING_AT, 500).isEmpty());
        assertTrue(TransferSignals.recentInflows(List.of(older, new Credit(4, 20, OUTGOING_AT - 4 * DAY, 900)),
                OUTGOING_AT, 500).isEmpty());
    }
}
