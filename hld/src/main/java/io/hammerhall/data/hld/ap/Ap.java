package io.hammerhall.data.hld.ap;

import io.hammerhall.data.core.gen.Key;

import java.util.ArrayList;
import java.util.List;

/** Строки расчётных таблиц, которые пишет модуль settle после книги (у ссылок на документы — временные id книги). */
public final class Ap {
    public static final Key<Ap> KEY = Key.of("hld.ap");

    /** Заявка на закупку. */
    public static final class Request {
        public int id, entity, ou, requester, item;
        public String description, status;
        public long amount, createdAt;
        public java.time.LocalDate neededBy;
    }

    /** Согласование. */
    public static final class Approval {
        public String objectKind, role, decision;
        public long objectId, requestedAt, decidedAt;
        public int step, approver;
        public Long limit;
    }

    /** Разноска: строка выписки ↔ счёт. */
    public static final class Allocation {
        /** Строка выписки — номер создания ({@code Flows.Stmt.seq}). */
        public int stmtSeq;
        public int supplierInvoice, customerInvoice;
        public long amount;
    }

    public final List<Request> requests = new ArrayList<>();
    public final List<Approval> approvals = new ArrayList<>();
    public final List<Allocation> allocations = new ArrayList<>();
}
