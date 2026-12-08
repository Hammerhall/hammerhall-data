package io.hammerhall.data.sto.search;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.ext.PublishedOrders;
import io.hammerhall.data.sto.orders.OrderModule;

import java.io.IOException;
import java.util.List;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;
import static io.hammerhall.data.core.check.Aggregate.sum;

/**
 * Поиск по сайту «Кременъ»: журнал сервера поиска ({@code search_queries}), первый экран выдачи
 * ({@code search_impressions}), клики ({@code search_clicks}). Модуль расширения: идёт после {@code orders}, берёт его
 * опубликованные таблицы из папки выпуска (сессии, события, заказы, строки) и модели каталога, клиентов, продавцов и
 * цен — только для чтения; прежние таблицы не меняются. Как устроен журнал — {@link SearchSim}, движок —
 * {@link SearchIndex}, проверки — {@link SearchChecks}.
 */
public final class SearchModule implements Module {
    public static final String NAME = "search";
    public static final List<String> TABLES = List.of("search_queries", "search_impressions", "search_clicks");

    private SearchStats stats;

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
        SearchIndex idx = new SearchIndex(ctx.get(StoKeys.CATALOG));
        ctx.log("search: фраз индекса " + idx.intentCount() + ", вариантов без буквы " + idx.deleteCount());
        PublishedOrders orders = PublishedOrders.load(ctx.config().out());
        ctx.log("search: заказов " + orders.n + ", строк " + orders.itemProduct.length);
        TableSink q = ctx.streamSink("search_queries"), i = ctx.streamSink("search_impressions"),
                c = ctx.streamSink("search_clicks");
        SearchSim sim = new SearchSim(ctx, idx, orders, q, i, c);
        sim.run(ctx.config().out());
        stats = sim.st;
        ctx.log("search: " + stats);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (stats == null) {
            report.fail("search: самопроверка", "модуль не прогнан");
            return;
        }
        SearchChecks.run(ctx, report, stats);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(
                min("search_queries", "at"), max("search_queries", "at"),
                countEq("search_queries", "platform", "app"), countEq("search_queries", "client", "script"),
                countEq("search_queries", "correction", "typo"), countEq("search_queries", "correction", "layout"),
                countEq("search_queries", "correction", "translit"), countEq("search_queries", "found", "0"),
                countEq("search_queries", "ab_bucket", "b"), countEq("search_queries", "engine", "s-2027.06.2"),
                sum("search_queries", "found"), sum("search_queries", "shown"), sum("search_queries", "took_ms"),
                max("search_queries", "page"), sum("search_queries", "filters"),
                countEq("search_impressions", "is_ad", "t"), sum("search_impressions", "position"),
                countEq("search_impressions", "position", "1"),
                sum("search_clicks", "position"), countEq("search_clicks", "position", "1"),
                countEq("search_clicks", "added_to_cart", "t"), min("search_clicks", "clicked_at"),
                max("search_clicks", "clicked_at"));
    }
}
