package io.hammerhall.data.hld;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.hld.io.Tsv;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Входы набора — полные выпуски всех одиннадцати соседей ({@code full} у всех профилей: книга одна). Имя входа —
 * {@code <код набора>_<таблица>}. Сверка — sha256 разжатого содержимого против паспорта, параллельно по файлам; сами
 * строки модули читают потоком позже ({@link Tsv}).
 *
 * <p><b>Режим разработки без «Фенсалира».</b> Пока выпуска {@code sup-data-v1} нет, сборку можно гонять с
 * {@code -Dhld.dev.without_sup=true} (или {@code HLD_DEV_WITHOUT_SUP=1}): входов {@code sup_*} может не быть, операторы
 * и смены порождаются заглушкой, в манифесте — поле {@code development}. Со строгой сверкой входов
 * ({@code --inputs strict}, CI и выпуск) режим запрещён: сборка падает.
 */
public final class HldInputs {
    /** Вход: имя в паспорте, файл, выпуск, эталон sha256_tsv. */
    public record In(String name, String file, String release, String sha256Tsv) {
        public Dataset.Input input() {
            return new Dataset.Input(name, file, sha256Tsv, null);
        }

        public String dataset() {
            return name.substring(0, name.indexOf('_'));
        }
    }

    public static final List<In> INPUTS = List.of(
            new In("wld_cities", "cities.tsv.gz", "wld-data-v1", "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
            new In("wld_countries", "countries.tsv.gz", "wld-data-v1", "d1092f7e875d2cc9146b212529e36a242ed770a8bcbf72d7481832682419c1d1"),
            new In("air_airports", "airports.tsv.gz", "air-data-v1", "97cc510bc0c24e7eb14abf0c44b9f0cae875e4bcec66cf8cf46e2d0eca89aa10"),
            new In("air_routes", "routes.tsv.gz", "air-data-v1", "68aacb81d848f833998af876eb3cc0069e41dc7bb38ed400d29180894b0b9d14"),
            new In("air_flights", "flights.tsv.gz", "air-data-v1", "4c1bf9ffb08e5cb85e1637cbbed0f5e88bb5d96873bb3818a8b8c68b54a4ba28"),
            new In("sto_cities", "cities.tsv.gz", "sto-data-v1", "d8bbfdf8b08a6df360922c55698e2789835b71f2d1da81c967c9ccd3a8931cee"),
            new In("sto_customers", "customers.tsv.gz", "sto-data-v1", "680921a43b98a29438a28654af497342fd557b8321df709656409c970c64eaa5"),
            new In("sto_warehouses", "warehouses.tsv.gz", "sto-data-v1", "444ba88bcc0348fe2b20aaaa423e1aeacfc5cb16a672bde9f0b6e694330d0a76"),
            new In("sto_carriers", "carriers.tsv.gz", "sto-data-v1", "fb2cff492ffbc74e5835bbf4f87b9cd0c63e85eb333604414403ee39edbb32a7"),
            new In("sto_suppliers", "suppliers.tsv.gz", "sto-data-v1", "1f2b0baf0b66f57ffafbbc83a49c6f637c65fe3b29680749886ab290eb4fe1d2"),
            new In("sto_sellers", "sellers.tsv.gz", "sto-data-v1", "e2d5d9e426c14f149d44d1aeb04255e64b31b9202f124f65cb8c311b149e2eea"),
            new In("sto_categories", "categories.tsv.gz", "sto-data-v1", "06f63325f16eec00707adc2f9da19983a56fb9a603aedd03bc0dc5fe12ff4bf0"),
            new In("sto_products", "products.tsv.gz", "sto-data-v1", "f690392add429cb2ac341cc924d3009108f274dae1e8627900fca9517bd5f6bf"),
            new In("sto_purchase_orders", "purchase_orders.tsv.gz", "sto-data-v1", "858d9fd03f46f75b11dd39b7d82c412f274c858aae80afa8a5990399ce624bde"),
            new In("sto_batches", "batches.tsv.gz", "sto-data-v1", "023fecc4b2d495568ec7cdc3e15f3c101296b613bd943692a62f5fc58f8aea4a"),
            new In("sto_stock_movements", "stock_movements.tsv.gz", "sto-data-v1", "edd782b2291bd3e020086492777eba542004d8ce036e54c844fd91a2af1dd6b7"),
            new In("sto_orders", "orders.tsv.gz", "sto-data-v1", "7d24b2e3cdcc2737a0016b833c515e25bc042be9f154ba3e5bb8997b5c6a5b3f"),
            new In("sto_order_items", "order_items.tsv.gz", "sto-data-v1", "652a48b4d91d901c2798e1e7f2843a004c328d69e9e622e1a0fc16eaf21afe9c"),
            new In("sto_payments", "payments.tsv.gz", "sto-data-v1", "c272e59a5ae80836cbd6611bd030b0d3e765804b772366cb628ae0b0f7e739b0"),
            new In("sto_shipments", "shipments.tsv.gz", "sto-data-v1", "b76e01f659c99dea76f6b9fc4c4a4d8124e3289d66ea0fd32da4b6c879ef1a3a"),
            new In("sto_returns", "returns.tsv.gz", "sto-data-v1", "b4ed8501bd028ee40714a31a15c5050a331d036eeed13daff25971790885475a"),
            new In("sto_activation_codes", "activation_codes.tsv.gz", "sto-data-v1", "9496844e265692d63bfdadd8491c50a0c6d3581c131364020448f528dee94a6a"),
            new In("auc_offices", "offices.tsv.gz", "auc-data-v1", "b043d5d74119376363f3208def90d6ce2b76cecd11df2a5e2d3d0c6697ae68f1"),
            new In("auc_departments", "departments.tsv.gz", "auc-data-v1", "60df410849581b778eddf45cd9ba999310f29a024161d1ae04182a94ee7c03dd"),
            new In("auc_staff", "staff.tsv.gz", "auc-data-v1", "841680e984ee6097b132fd884371a024f881cae1f50e51eb7b9993849579880e"),
            new In("auc_consignments", "consignments.tsv.gz", "auc-data-v1", "826df34c27a94a92e07d0fd01103272dca9ed7b4fb74d47099fcc351bdb8dcf5"),
            new In("auc_sale_sessions", "sale_sessions.tsv.gz", "auc-data-v1", "1aa8a3fe4791a2bbc97920da1071b3d28508beca5d9162ac19df2887b401e879"),
            new In("auc_lots", "lots.tsv.gz", "auc-data-v1", "db8bca4e2759a62f275f8eb4a5259b153e77730cd50c8bfeafdbba3f794aea66"),
            new In("auc_invoices", "invoices.tsv.gz", "auc-data-v1", "462edef45083cfcb36a9527107e2dd21ef37d1a907252512bf051db729a43bee"),
            new In("auc_invoice_lines", "invoice_lines.tsv.gz", "auc-data-v1", "f64094242a2992af87abd5e9f7120977a2383f21e7a3980bdb7511760b851657"),
            new In("auc_payments", "payments.tsv.gz", "auc-data-v1", "d532652c78cd743136dbfeb7364e8675c9182e921cca575068a248c8d2baf835"),
            new In("auc_settlements", "settlements.tsv.gz", "auc-data-v1", "1bd9a13c169c718a5f0527b180722aff2bde67248621776ed5f2f7197e103d8c"),
            new In("auc_settlement_lines", "settlement_lines.tsv.gz", "auc-data-v1", "a5b06a477bb502881737d4f9b5109271840fe172a84282332d036f669bf464a9"),
            new In("mov_plans", "plans.tsv.gz", "mov-data-v1", "9a509499589962b1422f8ae3bb116a3a08185edf6d436fd7346b18df1f4aa7ce"),
            new In("mov_plan_prices", "plan_prices.tsv.gz", "mov-data-v1", "cf20cda1823cd8e0aed0b3f401f1494ce153c811045cee75336c6b03c38a2799"),
            new In("mov_subscriptions", "subscriptions.tsv.gz", "mov-data-v1", "6756b19451603c5503dfe064683fe914fd638537097c953022b3b9d39e1dda0d"),
            new In("mov_payments", "payments.tsv.gz", "mov-data-v1", "e475104810b508b9d5cbace9e2476ca06bfd227f4e30432f91f96d8f781c4e20"),
            new In("mov_purchases", "purchases.tsv.gz", "mov-data-v1", "8fbf32e641bf0b96711f076cf58b383e951fdba76bb193a2a966b3c07e44823f"),
            new In("mov_activations", "activations.tsv.gz", "mov-data-v1", "7c144c9ef916e9dab8abc63eb046affd3e04d3f7a096fc51a69c23b4fe79f6a9"),
            new In("mov_views", "views.tsv.gz", "mov-data-v1", "45610fc8315f0270f90af016c66e2b00dfc96423b7743cc5e4cc90031fc55a69"),
            new In("mov_originals", "originals.tsv.gz", "mov-data-v1", "d6edb9e0242a9fcd98b530c852591d6aa18c8dfc87bfeb88b394667433f5e742"),
            new In("mov_crew", "crew.tsv.gz", "mov-data-v1", "7a12d046843544d472dd0e0017417213f98fa796accba6cd1a4a43fc3cf70967"),
            new In("mov_shoot_blocks", "shoot_blocks.tsv.gz", "mov-data-v1", "de483154cc0e74295d8511e87e2655cf4631a82a9574cd45ac2136937188fa28"),
            new In("mov_production_trips", "production_trips.tsv.gz", "mov-data-v1", "5259ec5b135a089077b5a7a1eac29c8f14a235262d4d0ed10d5e40d6236a1fe9"),
            new In("gam_regions", "regions.tsv.gz", "gam-data-v1", "54a89c49b5de6cf45b2767d0cad08b11373d4afea738380c6b569b0d9fe88317"),
            new In("gam_servers", "servers.tsv.gz", "gam-data-v1", "475fff838cd3c76c20f39e88d0537a9e791de07aab2d4b6f1dd9d3d614517303"),
            new In("gam_purchases", "purchases.tsv.gz", "gam-data-v1", "5c69adfa0cf060ef1183bbd03736dfe8f7157e1135281f3b4dc6fa58279a1de2"),
            new In("gam_reports", "reports.tsv.gz", "gam-data-v1", "29fde4821b00ab9538086a5fcad82f9f8d8f907e6f6ecbbb7093f3cb14304c91"),
            new In("spt_competitions", "competitions.tsv.gz", "spt-data-v1", "f141594c6190ce17eebaa112d85a7cf8a9b7fd5b9b41c78fb52d25e77b7bd6c3"),
            new In("spt_seasons", "seasons.tsv.gz", "spt-data-v1", "e4392b9d96ae0e0fcb60b1928a94d1fe83018bc6893d5b926c26912e39ea9a4a"),
            new In("spt_clubs", "clubs.tsv.gz", "spt-data-v1", "9fc6a8c0493013dc75c0cea3bbc6b3a1710f524b5ef29e1f6be97e72f0666cdd"),
            new In("spt_stadiums", "stadiums.tsv.gz", "spt-data-v1", "fa84cd89edbab2430356ca87cfcd5ed780c415e1110985a9fdd71c621fac1c4f"),
            new In("spt_referees", "referees.tsv.gz", "spt-data-v1", "75958ad7d047a6b7ac04d429b693cded50a827ed3d9c035e0e8109dfa02f3c66"),
            new In("spt_matches", "matches.tsv.gz", "spt-data-v1", "13d7ed98979b581f50e0157602c7f89861a5c3278529cac687af0a7e9a25366f"),
            new In("spt_broadcasts", "broadcasts.tsv.gz", "spt-data-v1", "c6989aa15e7652193ec08a3d60c0f9397818eb13df7b4573c5a873ec57a9b8a5"),
            new In("spt_ticket_orders", "ticket_orders.tsv.gz", "spt-data-v1", "1e33d5a0c94a9d8646777593d130f06c1d1c0fe955b25152c1a70208f2d2d76d"),
            new In("spt_season_tickets", "season_tickets.tsv.gz", "spt-data-v1", "7f24fba35eab63eb03b787f158890399b7d878dfed1fc60f427b75fc5d567aac"),
            new In("bnk_banks", "banks.tsv.gz", "bnk-data-v1", "6b36700ce99f45ef8f0435303e5ce8dab71ea2d4bc719229ad999cdd53055f4c"),
            new In("bnk_fx_rates", "fx_rates.tsv.gz", "bnk-data-v1", "ff04412cab2a4faed2d616726aa8e6713a51c8d985c69c553f43c2459db6fd85"),
            new In("bnk_key_rates", "key_rates.tsv.gz", "bnk-data-v1", "9a1658b95d45659506ef6461e4e67c7631bdabed930f78612e9279a5ba99776c"),
            new In("bnk_merchants", "merchants.tsv.gz", "bnk-data-v1", "2a4550bc6221dd4570664e890940df91013c89f6f2fe9c4af172637496b9edc6"),
            new In("bnk_accounts", "accounts.tsv.gz", "bnk-data-v1", "9aeeac649d6192f0595913862d06d4e9e0043d062f551a260134f948db77bb8e"),
            new In("bnk_loans", "loans.tsv.gz", "bnk-data-v1", "cc66526116d84475646c78201ef38cb09369febab3ef0bb198f818352ae7f8ea"),
            new In("bnk_loan_payments", "loan_payments.tsv.gz", "bnk-data-v1", "c7dca1d5e520dc04e53420b7f726a57a9f18dac0bf969ea7b0e500fa00996c6e"),
            new In("bnk_credit_cards", "credit_cards.tsv.gz", "bnk-data-v1", "4966527b803dc1b84ffbc1fc49ab1f4eee9c7e713af519c1ca13199a1784c9dd"),
            new In("bnk_card_statements", "card_statements.tsv.gz", "bnk-data-v1", "4b1502bbe38dc09751e2bcba42d829ad549c2c13deb4fee11a8d5a5f53681b7d"),
            new In("bnk_deposits", "deposits.tsv.gz", "bnk-data-v1", "9304e2918246f534f1083b9470350df6a41cc9b582466d492f5d3f9074baa03a"),
            new In("bnk_cashback", "cashback.tsv.gz", "bnk-data-v1", "e36a41fb2707303da5d9bc74ad4e9f322a2f59be2a515f4130173954618fadd4"),
            new In("bnk_transfers", "transfers.tsv.gz", "bnk-data-v1", "4849fd93e0deaa18a9bc72b3241a8184882dce6074b59712de89934c3c8acdc8"),
            new In("bnk_account_entries", "account_entries.tsv.gz", "bnk-data-v1", "7bf0d5eb198700dff5f8ac7ee24147ecf008309ce25eb43f4a3129b8865dab94"),
            new In("net_tenants", "tenants.tsv.gz", "net-data-v1", "4f1bfa66bf4f352171befd250ce8ebf651338d80f45a319ecaeef9b6c7d46abb"),
            new In("net_teams", "teams.tsv.gz", "net-data-v1", "0d339f71d07a0f93abd6b85cc295a8a44003857e5a2d14ed1ce5e559a6307037"),
            new In("net_engineers", "engineers.tsv.gz", "net-data-v1", "38316fbafbe00697d7fcc72909695bc96b1ae7ee35a2a376f3807a334d6516f7"),
            new In("net_oncall_shifts", "oncall_shifts.tsv.gz", "net-data-v1", "d2f8c2eb479b654c6d97609964c8c89302809d7a00eda0b0b81c2ec4de5abea7"),
            new In("net_sites", "sites.tsv.gz", "net-data-v1", "d3f8d8139f54b95341366e6d6afdd9bc49dfd1875069e278cd52745285316653"),
            new In("net_hosts", "hosts.tsv.gz", "net-data-v1", "08be56e285a9923f4416ed9796304cd911672e9b545918db1e52c697f8c73bd5"),
            new In("net_services", "services.tsv.gz", "net-data-v1", "541298b36bda66ca6a381058220d9a6b50035bd20432fbb40b5400ff19f627ec"),
            new In("net_service_metrics", "service_metrics.tsv.gz", "net-data-v1", "8417650632460bf21ca8f57059d1b8395d0748d51d0e7623625e27910cf1b671"),
            new In("net_pop_metrics", "pop_metrics.tsv.gz", "net-data-v1", "c5157abb5505b9c3c43db8653886d20f2d9cd7bc6d0b496ca5d4a9a85b6bc2ec"),
            new In("net_playback_sessions", "playback_sessions.tsv.gz", "net-data-v1", "57f88c79d87e4ef9189de139348207ef3cbc2e9e75c81004cb69de103215db6e"),
            new In("net_incidents", "incidents.tsv.gz", "net-data-v1", "e6e18d297dd2ee71f078f6419ad5a3a53cf9c5cd7cbe67d685e1a1b79ea2070f"),
            new In("crp_assets", "assets.tsv.gz", "crp-data-v1", "9f80c1078eada3c1f2f6133769af9d920b8d0026e00388cb6d6e3d65b1a49e8d"),
            new In("crp_markets", "markets.tsv.gz", "crp-data-v1", "39af583ac549e091b3a3179a5075dc9869a720772b81ac7e4bd0d9e732c6dde2"),
            new In("crp_index_prices", "index_prices.tsv.gz", "crp-data-v1", "f08b8197371677ae91d7156147278ece69af49e3c9647abee9857ab46868c06c"),
            new In("crp_trades", "trades.tsv.gz", "crp-data-v1", "41d71dfae1a7e29b30a6d434d00a890adbc71ef80aaf753f211f3e90938c9377"),
            new In("crp_withdrawals", "withdrawals.tsv.gz", "crp-data-v1", "979d335ab0bfe7c92c0e8b5669cbaa927369e0ca4aa6457853e8ff939efd8099"),
            new In("crp_fiat_transfers", "fiat_transfers.tsv.gz", "crp-data-v1", "20ed5146357015349018dc4212a425afb29d6ae01e6b76e30e962e8f6e2d3cd5"),
            new In("crp_custody_moves", "custody_moves.tsv.gz", "crp-data-v1", "ea99aa6589bb9f03391e273e2b04231aa3eaa0268c29222338af79ee6b804c1c"),
            new In("sup_brands", "brands.tsv.gz", "sup-data-v1", "6ad95ac915f4a83693c464b99c8029a330361171957974f3638119954f748a03"),
            new In("sup_sites", "sites.tsv.gz", "sup-data-v1", "8f8a4d84992456b521be6d0b27399097e00d98148e722dcfa78107e3dbbebdf5"),
            new In("sup_agents", "agents.tsv.gz", "sup-data-v1", "c9f94e3f47cb38ba9b9c9bea949fc7d9d7d33801174b657a74d901416d54f0ce"),
            new In("sup_shifts", "shifts.tsv.gz", "sup-data-v1", "08f624a0e737029ed73d899f433cf79190b2b618534060718fedc0145f570b1a"),
            new In("sup_tickets", "tickets.tsv.gz", "sup-data-v1", "25e20fd1e867c0811fbff8aa8d2bdb8d6ca7f65cc316d4ecdd3e25009f2f4e43"));

    private HldInputs() {
    }

    /** Режим разработки без входов «Фенсалира» (см. описание класса). */
    public static boolean devWithoutSup() {
        return Boolean.getBoolean("hld.dev.without_sup") || "1".equals(System.getenv("HLD_DEV_WITHOUT_SUP"));
    }

    /** Есть ли входы «Фенсалира» в этом прогоне. */
    public static boolean hasSup(Config cfg) {
        for (In in : INPUTS) if (in.dataset().equals("sup") && !Files.isRegularFile(cfg.input(in.name()))) return false;
        return true;
    }

    public static Path path(Config cfg, String name) {
        return cfg.input(name);
    }

    /** {@link Dataset#readInputs}: сверка всех входов (параллельно по файлам); описание — для манифеста. */
    public static List<Map<String, Object>> verify(Config cfg, boolean strict) throws IOException {
        boolean dev = devWithoutSup();
        if (dev && strict) throw new IllegalStateException("режим разработки без «Фенсалира» (hld.dev.without_sup) — "
                + "не для выпуска: строгая сверка входов его не допускает");
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        List<Future<Tsv.Digest>> got = new ArrayList<>();
        try {
            for (In in : INPUTS) {
                Path p = cfg.input(in.name());
                if (!Files.isRegularFile(p)) {
                    if (dev && in.dataset().equals("sup")) {
                        got.add(null);
                        continue;
                    }
                    throw new IOException("нет входа " + in.name() + ": " + p + " (входы: bash tools/ci/inputs.sh hld hld/work)");
                }
                got.add(pool.submit(() -> Tsv.digest(p)));
            }
            List<Map<String, Object>> out = new ArrayList<>();
            for (int i = 0; i < INPUTS.size(); i++) {
                In in = INPUTS.get(i);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", in.file());
                m.put("input", in.name());
                m.put("release", in.release());
                Future<Tsv.Digest> f = got.get(i);
                if (f == null) {
                    System.out.println("ВНИМАНИЕ: режим разработки — входа " + in.name() + " нет, вместо него заглушка");
                    m.put("rows", 0L);
                    m.put("sha256_tsv", "missing");
                    out.add(m);
                    continue;
                }
                Tsv.Digest d;
                try {
                    d = f.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                } catch (ExecutionException e) {
                    throw new IOException(in.name() + ": " + e.getCause(), e.getCause());
                }
                if (!d.sha256Tsv().equals(in.sha256Tsv())) {
                    String msg = in.name() + " (" + cfg.input(in.name()) + "): sha256_tsv " + d.sha256Tsv() + ", в паспорте "
                            + in.sha256Tsv();
                    if (strict) throw new IllegalStateException(msg);
                    System.out.println("ВНИМАНИЕ: " + msg);
                }
                m.put("rows", d.rows());
                m.put("sha256_tsv", d.sha256Tsv());
                out.add(m);
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Вход для чтения потоком. */
    public static Tsv.Reader open(Config cfg, String name, String... required) throws IOException {
        return Tsv.open(cfg.input(name), required);
    }
}
