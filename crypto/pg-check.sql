DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM trades AS t
        JOIN orders AS maker ON maker.id = t.maker_order_id
        JOIN orders AS taker ON taker.id = t.taker_order_id
        WHERE maker.id >= taker.id OR maker.market_id <> t.market_id OR taker.market_id <> t.market_id
           OR maker.account_id = taker.account_id OR maker.side = taker.side
           OR maker.round_no <> taker.round_no OR t.executed_at <> taker.submitted_at
           OR t.price_minor <> maker.price_minor
           OR (taker.side = 'buy' AND t.price_minor > taker.price_minor)
           OR (taker.side = 'sell' AND t.price_minor < taker.price_minor)
    ) OR EXISTS (
        WITH fills AS (
            SELECT maker_order_id AS order_id, lots FROM trades
            UNION ALL
            SELECT taker_order_id, lots FROM trades
        ), volumes AS (
            SELECT order_id, sum(lots) AS lots FROM fills GROUP BY order_id
        )
        SELECT 1 FROM orders AS o LEFT JOIN volumes AS v ON v.order_id = o.id
        WHERE o.filled_lots <> COALESCE(v.lots, 0)
    ) THEN
        RAISE EXCEPTION 'Не сходятся цены, стороны или исполненные объёмы заявок';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        WITH open_levels AS (
            SELECT market_id, round_no, side, price_minor, sum(lots - filled_lots) AS lots
            FROM orders WHERE lots > filled_lots
            GROUP BY market_id, round_no, side, price_minor
        )
        SELECT 1 FROM open_levels AS expected
        FULL JOIN book_levels AS actual USING (market_id, round_no, side, price_minor)
        WHERE expected.lots IS DISTINCT FROM actual.lots
    ) OR EXISTS (
        SELECT 1 FROM book_levels GROUP BY market_id, round_no
        HAVING max(price_minor) FILTER (WHERE side = 'buy') >= min(price_minor) FILTER (WHERE side = 'sell')
    ) THEN
        RAISE EXCEPTION 'Не сходится снимок открытого стакана';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        WITH trades_with_accounts AS (
            SELECT m.base_asset, m.quote_asset, t.lots * m.lot_size_minor AS base_minor, t.quote_minor,
                CASE WHEN maker.side = 'buy' THEN maker.account_id ELSE taker.account_id END AS buyer,
                CASE WHEN maker.side = 'sell' THEN maker.account_id ELSE taker.account_id END AS seller
            FROM trades AS t JOIN markets AS m ON m.id = t.market_id
            JOIN orders AS maker ON maker.id = t.maker_order_id
            JOIN orders AS taker ON taker.id = t.taker_order_id
        ), movements AS (
            SELECT buyer AS account_id, base_asset AS asset_code, base_minor AS amount FROM trades_with_accounts
            UNION ALL SELECT seller, base_asset, -base_minor FROM trades_with_accounts
            UNION ALL SELECT buyer, quote_asset, -quote_minor FROM trades_with_accounts
            UNION ALL SELECT seller, quote_asset, quote_minor FROM trades_with_accounts
            UNION ALL SELECT account_id, 'RUB',
                CASE direction WHEN 'deposit' THEN amount_minor ELSE -amount_minor END FROM fiat_transfers
        ), totals AS (
            SELECT account_id, asset_code, sum(amount) AS amount FROM movements GROUP BY account_id, asset_code
        )
        SELECT 1 FROM balances AS b FULL JOIN totals AS t USING (account_id, asset_code)
        WHERE b.closing_minor IS DISTINCT FROM b.opening_minor + COALESCE(t.amount, 0) OR b.account_id IS NULL
    ) THEN
        RAISE EXCEPTION 'Остатки не сходятся с расчётами и сделками';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM blocks AS b LEFT JOIN blocks AS p ON p.id = b.parent_id
        WHERE (b.height = 0 AND (b.parent_id IS NOT NULL OR b.branch_status <> 'canonical'))
           OR (b.height > 0 AND (
               p.height IS DISTINCT FROM b.height - 1 OR p.branch_status IS DISTINCT FROM 'canonical'
               OR p.observed_at >= b.observed_at))
    ) OR EXISTS (
        SELECT 1 FROM blocks AS b
        LEFT JOIN blocks AS canonical ON canonical.height = b.height AND canonical.branch_status = 'canonical'
        WHERE b.branch_status = 'orphan' AND b.parent_id IS DISTINCT FROM canonical.parent_id
    ) THEN
        RAISE EXCEPTION 'Не сходятся высоты, родители или боковые блоки';
    END IF;
END
$$;
