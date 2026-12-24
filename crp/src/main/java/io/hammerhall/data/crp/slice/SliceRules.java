package io.hammerhall.data.crp.slice;

import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Особые случаи среза мира набора {@code crp} (роль {@code rule} в {@code crp/slice-roles.csv}). Генератор набора этот
 * класс не зовёт — файлы выпуска не меняются.
 *
 * <p><b>Партнёры площадки</b> — маркетмейкеры и алгоритмы ({@code users.kind} = {@code market_maker}, {@code algo};
 * 30 учёток): вне истины людей, в срезе — целиком вместе с денежной жизнью (запасное правило корня {@code all}: проверки,
 * реквизиты, история уровня, AML, адреса, депозиты, выводы, рубли, проводки). Их заявки — только касанием: встречная
 * заявка сделки зерна; лесенки котировок и сделки партнёр × партнёр в срез не идут (стакан — окном, свечи — целиком).
 *
 * <ul>
 *   <li>{@code CrpOrders} — заявка «своя», если её пользователь свой и не партнёр.</li>
 *   <li>{@code CrpAddresses} — депозитный адрес — за своим пользователем; горячий, холодный, собственный — целиком
 *       (кошельки площадки); внешний — только касанием (откуда депозит, куда вывод).</li>
 * </ul>
 */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    /** Виды учёток партнёров площадки. */
    public static final Set<String> PARTNERS = Set.of("market_maker", "algo");

    @Override
    public Map<String, SliceRule> rules() {
        return Map.of("CrpOrders", new Orders(), "CrpAddresses", new Addresses());
    }

    /** Заявки спота. */
    static final class Orders implements SliceRule {
        private int user;
        private OwnKeys users;
        private final Set<Long> partners = new HashSet<>();

        @Override
        public void bind(RuleContext ctx) {
            user = ctx.col("user_id");
            users = ctx.own("users");
            for (Map.Entry<String, String> e : ctx.lookup("users", "id", "kind").entrySet()) {
                if (PARTNERS.contains(e.getValue())) partners.add(Long.parseLong(e.getKey()));
            }
        }

        @Override
        public boolean keep(Row row) {
            long u = row.asLong(user);
            return users.contains(u) && !partners.contains(u);
        }
    }

    /** Адреса сетей. */
    static final class Addresses implements SliceRule {
        private int owner, user;
        private OwnKeys users;

        @Override
        public void bind(RuleContext ctx) {
            owner = ctx.col("owner");
            user = ctx.col("user_id");
            users = ctx.own("users");
        }

        @Override
        public boolean keep(Row row) {
            return switch (row.text(owner)) {
                case "user_deposit" -> !row.isNull(user) && users.contains(row.asLong(user));
                case "hot", "cold", "treasury" -> true;
                default -> false;
            };
        }
    }
}
