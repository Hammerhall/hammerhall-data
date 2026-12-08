package io.hammerhall.data.crp.people;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Самопроверки людей: id подряд по регистрации; у мерчанта-персоны «Имя Ф.» реквизитов — его имя; связанные с банком
 * сделки-кандидаты — у мерчанта есть реквизиты в банке стороны перевода и на её «Имя Ф.» (кроме заложенных).
 */
final class PeopleChecks {
    private PeopleChecks() {
    }

    static void run(GenContext ctx, People p, CheckReport report) {
        List<String> bad = new ArrayList<>();
        for (int i = 0; i < p.users.size(); i++) {
            User u = p.users.get(i);
            if (u.id != i + 1) bad.add("id " + u.id + " на месте " + (i + 1));
            if (i > 0 && u.registeredAt < p.users.get(i - 1).registeredAt) bad.add("id " + u.id + ": регистрация раньше предыдущей");
            if (u.persona >= 0) for (User.Detail d : u.details) if (!d.holder.equals(u.holder())) bad.add("мерчант " + u.id + ": чужое имя реквизитов");
        }
        report.expectNone("пользователи: id по регистрации, реквизиты мерчантов — на их имя", bad, p.users.size() + " пользователей");
        List<String> link = new ArrayList<>();
        for (People.Linked l : p.linked) {
            if (l.kind() == People.LinkKind.CB_BASE || l.kind() == People.LinkKind.DROPPER) continue;
            User.Detail ext = l.kind() == People.LinkKind.SELL ? l.buyerDetail() : l.sellerDetail();
            if (!ext.bank.equals(l.t().externalBank()) || !ext.holder.equals(l.t().externalName())) link.add("перевод " + l.t().id());
        }
        report.expectNone("связанные сделки: реквизиты мерчанта = банк и «Имя Ф.» перевода", link, p.linked.size() + " кандидатов");
    }
}
