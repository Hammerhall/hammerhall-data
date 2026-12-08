package io.hammerhall.data.sto.feedback;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.sto.ext.PublishedOrders;
import io.hammerhall.data.sto.orders.OrderModule;

import java.io.IOException;
import java.util.List;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;
import static io.hammerhall.data.core.check.Aggregate.sum;

/**
 * Отзывы и вопросы «Кременъ»: всё поданное в отзывы и модерация ({@code review_submissions}), ответы на отзывы
 * ({@code review_answers}), голоса «полезно» ({@code review_votes}), вопросы о товаре и ответы ({@code product_questions},
 * {@code product_answers}). Модуль расширения: идёт после {@code orders}, берёт его опубликованные {@code reviews},
 * {@code orders} и {@code order_items} из папки выпуска и модели каталога, клиентов, продавцов и цен — только для
 * чтения; прежние таблицы не меняются. Как устроено — {@link FeedbackSim}, тексты — {@link FeedbackTexts}, проверки —
 * {@link FeedbackChecks}.
 */
public final class FeedbackModule implements Module {
    public static final String NAME = "feedback";
    public static final List<String> TABLES = List.of("review_submissions", "review_answers", "review_votes",
            "product_questions", "product_answers");

    private FeedbackStats stats;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(OrderModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        PublishedOrders orders = PublishedOrders.load(ctx.config().out());
        FeedbackSim sim = new FeedbackSim(ctx, orders);
        sim.loadReviews(ctx.config().out());
        List<FeedbackSim.Sub> plan = sim.plan();
        ctx.log("feedback: отзывов " + sim.nReviews + ", прочих подач " + plan.size());
        TableSink subs = ctx.streamSink("review_submissions"), answers = ctx.streamSink("review_answers"),
                votes = ctx.streamSink("review_votes"), questions = ctx.streamSink("product_questions"),
                qAnswers = ctx.streamSink("product_answers");
        sim.writeSubmissions(plan, subs, ctx.ids().of("review_submissions"));
        ctx.close("review_submissions");
        sim.writeAnswers(answers);
        sim.writeVotes(votes);
        sim.writeQuestions(sim.questions(), questions, qAnswers, ctx.ids().of("product_questions"));
        stats = sim.st;
        ctx.log("feedback: " + stats);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (stats == null) {
            report.fail("feedback: самопроверка", "модуль не прогнан");
            return;
        }
        FeedbackChecks.run(ctx, report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(
                min("review_submissions", "submitted_at"), max("review_submissions", "submitted_at"),
                sum("review_submissions", "score"), countEq("review_submissions", "score", "5"),
                countEq("review_submissions", "status", "published"), countEq("review_submissions", "status", "rejected"),
                countEq("review_submissions", "status", "pending"), countEq("review_submissions", "status", "withdrawn"),
                countEq("review_submissions", "reason", "no_purchase"), countEq("review_submissions", "reason", "off_topic"),
                countEq("review_submissions", "reason", "suspicious_device"),
                countEq("review_submissions", "moderated_by", "human"), countEq("review_submissions", "channel", "email"),
                countEq("review_answers", "author", "seller"), max("review_answers", "answered_at"),
                countEq("review_votes", "helpful", "t"), min("review_votes", "voted_at"), max("review_votes", "voted_at"),
                countEq("product_questions", "topic", "spec"), countEq("product_questions", "status", "published"),
                min("product_questions", "asked_at"), max("product_questions", "asked_at"),
                countEq("product_answers", "author", "buyer"), countEq("product_answers", "author", "seller"),
                max("product_answers", "seq"));
    }
}
