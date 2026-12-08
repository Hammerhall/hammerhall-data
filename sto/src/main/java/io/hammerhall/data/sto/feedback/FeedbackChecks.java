package io.hammerhall.data.sto.feedback;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.customers.Customers;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.PublishedOrders;
import io.hammerhall.data.sto.ext.TsvReader;
import io.hammerhall.data.sto.ext.Violations;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * Самопроверки отзывов и вопросов — по готовым файлам выпуска:
 * <ul>
 *   <li>каждый отзыв {@code reviews} — ровно одна подача {@code published} (тот же клиент, товар, заказ, оценка, момент);
 *       опубликовано — только с заказом; модерация — после подачи и раньше ответа; без покупки ({@code no_purchase}) —
 *       автор товар к моменту подачи не получал; статус, причина и модерация согласованы;</li>
 *   <li>ответ на отзыв — к каждому {@code answered_at} и в тот же момент; продавец — тот, чья строка в заказе;</li>
 *   <li>голос — не автора, после модерации, голосующий зарегистрирован раньше, до конца фактов;</li>
 *   <li>ответы на вопрос — только у опубликованных, позже вопроса, по порядку времени; покупатель — получил товар
 *       раньше ответа;</li>
 *   <li>тексты без внутренних имён; коридоры: 5★ среди поданных 40–50 %, отзывов без голосов — больше половины.</li>
 * </ul>
 */
final class FeedbackChecks {
    private FeedbackChecks() {
    }

    static void run(GenContext ctx, CheckReport report) {
        try {
            check(ctx.config().out(), Facts.cutoff(ctx.period()), ctx.get(StoKeys.CUSTOMERS), report);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void check(Path dir, long cutoff, Customers cs, CheckReport report) throws IOException {
        PublishedOrders po = PublishedOrders.load(dir);
        int nc = cs.size();
        int[] custStart = new int[nc + 2];
        for (int o = 1; o <= po.n; o++) custStart[po.customer[o] + 1]++;
        for (int c = 1; c <= nc + 1; c++) custStart[c] += custStart[c - 1];
        int[] custOrders = new int[po.n];
        int[] fill = Arrays.copyOf(custStart, nc + 1);
        for (int o = 1; o <= po.n; o++) custOrders[fill[po.customer[o]]++] = o;

        Violations sub = new Violations("review_submissions: id по моменту, статус, причина и модерация согласованы");
        Violations pub = new Violations("review_submissions ↔ reviews: каждый отзыв — ровно одна подача published с теми же полями");
        Violations mod = new Violations("review_submissions: модерация опубликованного — раньше ответа");
        Violations np = new Violations("review_submissions: no_purchase — автор товар к подаче не получал");
        Violations names = new Violations("feedback: тексты без внутренних имён");
        int cap = 1 << 16;
        int[] author = new int[cap], moderated = new int[cap], answered = new int[cap], order = new int[cap],
                product = new int[cap];
        int reviews = 0;
        long rows = 0, five = 0;
        try (TsvReader s = TsvReader.open(dir.resolve("review_submissions.tsv.gz"));
             TsvReader rv = TsvReader.open(dir.resolve("reviews.tsv.gz"))) {
            int sId = s.col("id"), sC = s.col("customer_id"), sP = s.col("product_id"), sO = s.col("order_id"),
                    sR = s.col("review_id"), sAt = s.col("submitted_at"), sSc = s.col("score"), sT = s.col("text"),
                    sSt = s.col("status"), sRe = s.col("reason"), sM = s.col("moderated_at"), sBy = s.col("moderated_by");
            int rId = rv.col("id"), rO = rv.col("order_id"), rP = rv.col("product_id"), rC = rv.col("customer_id"),
                    rSc = rv.col("score"), rCr = rv.col("created_at"), rA = rv.col("answered_at");
            long prev = Long.MIN_VALUE;
            while (s.next()) {
                rows++;
                int id = s.getInt(sId);
                long at = s.getLong(sAt);
                if (s.getInt(sSc) == 5) five++;
                boolean published = s.is(sSt, "published"), rejected = s.is(sSt, "rejected"),
                        queued = s.is(sSt, "pending") || s.is(sSt, "withdrawn");
                boolean ok = id == rows && at >= prev && at < cutoff && published == !s.isNull(sR) && rejected == !s.isNull(sRe)
                        && s.isNull(sM) == queued && s.isNull(sM) == s.isNull(sBy) && (s.isNull(sM) || s.getLong(sM) >= at)
                        && (s.isNull(sM) || s.getLong(sM) < cutoff) && published == s.isNull(sT);
                sub.check(ok, "подача " + id);
                prev = at;
                if (!s.isNull(sT) && PublicNames.isInternal(s.get(sT))) names.add("подача " + id);
                if (published) {
                    if (!rv.next()) {
                        pub.add("подача " + id + ": отзывов меньше");
                        continue;
                    }
                    int rid = rv.getInt(rId);
                    reviews = rid;
                    if (rid >= cap) {
                        cap *= 2;
                        author = Arrays.copyOf(author, cap);
                        moderated = Arrays.copyOf(moderated, cap);
                        answered = Arrays.copyOf(answered, cap);
                        order = Arrays.copyOf(order, cap);
                        product = Arrays.copyOf(product, cap);
                    }
                    author[rid] = rv.getInt(rC);
                    moderated[rid] = s.getInt(sM);
                    answered[rid] = rv.getInt(rA, 0);
                    order[rid] = rv.getInt(rO);
                    product[rid] = rv.getInt(rP);
                    pub.check(s.getInt(sR) == rid && s.getInt(sC) == author[rid] && s.getInt(sP) == product[rid]
                            && !s.isNull(sO) && s.getInt(sO) == order[rid] && s.getInt(sSc) == rv.getInt(rSc)
                            && at == rv.getLong(rCr), "подача " + id + " ↔ отзыв " + rid);
                    mod.check(answered[rid] == 0 || moderated[rid] < answered[rid], "отзыв " + rid);
                } else if (s.is(sRe, "no_purchase")) {
                    int c = s.getInt(sC), p = s.getInt(sP);
                    boolean got = false;
                    for (int i = custStart[c]; i < custStart[c + 1]; i++) {
                        int o = custOrders[i];
                        got |= po.delivered[o] != 0 && po.delivered[o] < at && po.lineOf(o, p) > 0;
                    }
                    np.check(s.isNull(sO) && !got, "подача " + id + ", клиент " + c + ", товар " + p);
                }
            }
            if (rv.next()) pub.add("отзыв " + rv.getInt(rId) + " без подачи published");
        }
        // ответы на отзывы
        Violations ans = new Violations("review_answers: к каждому answered_at, в тот же момент; продавец — строки заказа");
        long answers = 0;
        try (TsvReader a = TsvReader.open(dir.resolve("review_answers.tsv.gz"))) {
            int aR = a.col("review_id"), aAt = a.col("answered_at"), aAu = a.col("author"), aS = a.col("seller_id"),
                    aT = a.col("text");
            int next = 1;
            while (a.next()) {
                answers++;
                int rid = a.getInt(aR);
                for (; next < rid && next <= reviews; next++) ans.check(answered[next] == 0, "отзыв " + next + " без ответа");
                next = rid + 1;
                if (rid > reviews || answered[rid] == 0 || a.getLong(aAt) != answered[rid]) {
                    ans.add("ответ на отзыв " + rid);
                    continue;
                }
                int line = po.lineOf(order[rid], product[rid]);
                int seller = line > 0 ? po.itemSeller[po.itemStart[order[rid]] + line - 1] : -1;
                boolean ok = line > 0 && (seller == 0 ? a.is(aAu, "shop") && a.isNull(aS)
                        : a.is(aAu, "seller") && !a.isNull(aS) && a.getInt(aS) == seller);
                ans.check(ok, "отзыв " + rid);
                if (PublicNames.isInternal(a.get(aT))) names.add("ответ на отзыв " + rid);
            }
            for (; next <= reviews; next++) ans.check(answered[next] == 0, "отзыв " + next + " без ответа");
        }
        // голоса
        Violations votes = new Violations("review_votes: не автора, после модерации, голосующий зарегистрирован раньше");
        long nVotes = 0, withVotes = 0;
        try (TsvReader v = TsvReader.open(dir.resolve("review_votes.tsv.gz"))) {
            int vR = v.col("review_id"), vC = v.col("customer_id"), vAt = v.col("voted_at");
            int last = 0;
            while (v.next()) {
                nVotes++;
                int rid = v.getInt(vR), c = v.getInt(vC);
                long at = v.getLong(vAt);
                if (rid != last) withVotes++;
                last = rid;
                votes.check(rid <= reviews && c != author[rid] && at >= moderated[rid] && at < cutoff && c <= nc
                        && cs.registeredAt(c) < at, "отзыв " + rid + ", клиент " + c);
            }
        }
        // вопросы и ответы
        Violations qa = new Violations("product_answers: у опубликованных вопросов, позже вопроса, по порядку; покупатель "
                + "получил товар раньше ответа");
        long questions = 0, qAnswers = 0;
        try (TsvReader q = TsvReader.open(dir.resolve("product_questions.tsv.gz"));
             TsvReader a = TsvReader.open(dir.resolve("product_answers.tsv.gz"))) {
            int qId = q.col("id"), qP = q.col("product_id"), qAt = q.col("asked_at"), qT = q.col("text"), qSt = q.col("status");
            int aQ = a.col("question_id"), aSeq = a.col("seq"), aAt = a.col("answered_at"), aAu = a.col("author"),
                    aC = a.col("customer_id"), aT = a.col("text");
            boolean have = a.next();
            long prev = Long.MIN_VALUE;
            while (q.next()) {
                questions++;
                int id = q.getInt(qId), p = q.getInt(qP);
                long at = q.getLong(qAt);
                qa.check(id == questions && at >= prev && at < cutoff, "вопрос " + id + ": id по моменту");
                prev = at;
                if (PublicNames.isInternal(q.get(qT))) names.add("вопрос " + id);
                boolean published = q.is(qSt, "published");
                long last = at;
                int seq = 0;
                while (have && a.getInt(aQ) == id) {
                    qAnswers++;
                    long t = a.getLong(aAt);
                    boolean ok = published && a.getInt(aSeq) == ++seq && t >= last && t > at && t < cutoff;
                    if (a.is(aAu, "buyer")) {
                        int c = a.getInt(aC);
                        boolean got = false;
                        for (int i = custStart[c]; i < custStart[c + 1]; i++) {
                            int o = custOrders[i];
                            got |= po.delivered[o] != 0 && po.delivered[o] < t && po.lineOf(o, p) > 0;
                        }
                        ok &= got;
                    }
                    qa.check(ok, "вопрос " + id + ", ответ " + seq);
                    if (PublicNames.isInternal(a.get(aT))) names.add("ответ на вопрос " + id);
                    last = t;
                    have = a.next();
                }
                if (have && a.getInt(aQ) < id) qa.add("ответ на вопрос " + a.getInt(aQ) + " без вопроса");
            }
            if (have) qa.add("ответы после последнего вопроса");
        }
        sub.report(report, "подач " + rows);
        pub.report(report, "отзывов " + reviews);
        mod.report(report, "");
        np.report(report, "");
        ans.report(report, "ответов " + answers);
        votes.report(report, "голосов " + nVotes);
        qa.report(report, "вопросов " + questions + ", ответов " + qAnswers);
        names.report(report, "");
        double fiveShare = rows == 0 ? 0 : (double) five / rows;
        report.expect("feedback: 5★ среди поданных — 40–50 %", fiveShare >= 0.40 && fiveShare <= 0.50,
                String.format(Locale.ROOT, "%.1f %%", 100 * fiveShare));
        double noVotes = reviews == 0 ? 0 : 1 - (double) withVotes / reviews;
        report.expect("feedback: отзывов без голосов — больше половины", noVotes > 0.5,
                String.format(Locale.ROOT, "%.1f %%", 100 * noVotes));
    }
}
