package io.hammerhall.data.sup;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.sup.io.TsvIn;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Входы набора — полные выпуски всех десяти наборов связанного мира (у всех профилей одни и те же). Каждый файл
 * читается один раз ({@link io.hammerhall.data.sup.world.World#load}): сумма sha256_tsv сверяется с паспортом; разбор —
 * поток с отбором (запись человека, событие с ключом и моментом, доказательство связи «кто есть кто»).
 */
public final class SupInputs {
    /** Вход: имя в паспорте, файл, выпуск, эталон sha256_tsv. */
    public record In(String name, String file, String release, String sha256Tsv) {
        public Dataset.Input input() {
            return new Dataset.Input(name, file, sha256Tsv, null);
        }
    }

    public static final List<In> INPUTS = List.of(
            new In("cities", "cities.tsv.gz", "wld-data-v1", "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
            new In("countries", "countries.tsv.gz", "wld-data-v1", "d1092f7e875d2cc9146b212529e36a242ed770a8bcbf72d7481832682419c1d1"),
            new In("airports", "airports.tsv.gz", "air-data-v1", "97cc510bc0c24e7eb14abf0c44b9f0cae875e4bcec66cf8cf46e2d0eca89aa10"),
            new In("bookings", "bookings.tsv.gz", "air-data-v1", "fb814eb92f4bdbfa250147fbcd3ea8a71dea2ffdf45a9d5eb8e1fc6ba2f62da4"),
            new In("air_tickets", "tickets.tsv.gz", "air-data-v1", "65a9ba30a0a6f7c5357693e220007b58e064ed00c5c1d5738b0a0b16845121c5"),
            new In("segments", "segments.tsv.gz", "air-data-v1", "0573dd4c956099d59b4c72ec9a199163b960bde23b6481bd701192d967c9bae9"),
            new In("flights", "flights.tsv.gz", "air-data-v1", "4c1bf9ffb08e5cb85e1637cbbed0f5e88bb5d96873bb3818a8b8c68b54a4ba28"),
            new In("store_cities", "cities.tsv.gz", "sto-data-v1", "d8bbfdf8b08a6df360922c55698e2789835b71f2d1da81c967c9ccd3a8931cee"),
            new In("store_customers", "customers.tsv.gz", "sto-data-v1", "680921a43b98a29438a28654af497342fd557b8321df709656409c970c64eaa5"),
            new In("store_orders", "orders.tsv.gz", "sto-data-v1", "7d24b2e3cdcc2737a0016b833c515e25bc042be9f154ba3e5bb8997b5c6a5b3f"),
            new In("store_payments", "payments.tsv.gz", "sto-data-v1", "c272e59a5ae80836cbd6611bd030b0d3e765804b772366cb628ae0b0f7e739b0"),
            new In("store_shipments", "shipments.tsv.gz", "sto-data-v1", "b76e01f659c99dea76f6b9fc4c4a4d8124e3289d66ea0fd32da4b6c879ef1a3a"),
            new In("store_returns", "returns.tsv.gz", "sto-data-v1", "b4ed8501bd028ee40714a31a15c5050a331d036eeed13daff25971790885475a"),
            new In("store_codes", "activation_codes.tsv.gz", "sto-data-v1", "9496844e265692d63bfdadd8491c50a0c6d3581c131364020448f528dee94a6a"),
            new In("auction_clients", "clients.tsv.gz", "auc-data-v1", "371b4b6dcf34c222ffd9a1a3622c9fb01c611cbbec80e1d6b0326b6f42e67446"),
            new In("auction_registrations", "registrations.tsv.gz", "auc-data-v1", "68a4265cdbd3015594bfb2de9c6ce49d5d615715f2d6fbf08d807b122ed696d3"),
            new In("auction_invoices", "invoices.tsv.gz", "auc-data-v1", "462edef45083cfcb36a9527107e2dd21ef37d1a907252512bf051db729a43bee"),
            new In("auction_payments", "payments.tsv.gz", "auc-data-v1", "d532652c78cd743136dbfeb7364e8675c9182e921cca575068a248c8d2baf835"),
            new In("auction_settlements", "settlements.tsv.gz", "auc-data-v1", "1bd9a13c169c718a5f0527b180722aff2bde67248621776ed5f2f7197e103d8c"),
            new In("auction_notifications", "notifications.tsv.gz", "auc-data-v1", "45df34f270551a3b6dbc02e6003798885d74a57cad29461d80d0b3463b3cff52"),
            new In("movie_users", "users.tsv.gz", "mov-data-v1", "db960fbae57790607294fc8cef64ad104acdee4147ac375d7181066b7fe69517"),
            new In("movie_devices", "devices.tsv.gz", "mov-data-v1", "f1f811e549803cd199211fc859cf6beb0d4967de17dee5cf2bdcbcb7a85e934d"),
            new In("movie_subscriptions", "subscriptions.tsv.gz", "mov-data-v1", "6756b19451603c5503dfe064683fe914fd638537097c953022b3b9d39e1dda0d"),
            new In("movie_payments", "payments.tsv.gz", "mov-data-v1", "e475104810b508b9d5cbace9e2476ca06bfd227f4e30432f91f96d8f781c4e20"),
            new In("movie_activations", "activations.tsv.gz", "mov-data-v1", "7c144c9ef916e9dab8abc63eb046affd3e04d3f7a096fc51a69c23b4fe79f6a9"),
            new In("movie_attempts", "activation_attempts.tsv.gz", "mov-data-v1", "7d587da8d35e769128396acc9ffba58366e1e018e5cab0b4f91a4d5b434d5b77"),
            new In("movie_views", "views.tsv.gz", "mov-data-v1", "45610fc8315f0270f90af016c66e2b00dfc96423b7743cc5e4cc90031fc55a69"),
            new In("game_players", "players.tsv.gz", "gam-data-v1", "88eacd16107a2f4476cd894cc72bbb1bd1909e334c53cdacdd2a692b045258fd"),
            new In("game_links", "account_links.tsv.gz", "gam-data-v1", "2aa9cc2c93efaa8d997a87e213c67a509dcae97cc415247aea34129af08d2dc1"),
            new In("game_regions", "regions.tsv.gz", "gam-data-v1", "54a89c49b5de6cf45b2767d0cad08b11373d4afea738380c6b569b0d9fe88317"),
            new In("game_incidents", "incidents.tsv.gz", "gam-data-v1", "73c5050a29a5d3aa091116ef1efe4ff3eca6635eb1e9691bcad16fdb07c14e1c"),
            new In("game_purchases", "purchases.tsv.gz", "gam-data-v1", "5c69adfa0cf060ef1183bbd03736dfe8f7157e1135281f3b4dc6fa58279a1de2"),
            new In("game_sanctions", "sanctions.tsv.gz", "gam-data-v1", "8703a222565937b14e51e891cff3fac2fde474627de12f74b92783214959dd36"),
            new In("game_reports", "reports.tsv.gz", "gam-data-v1", "29fde4821b00ab9538086a5fcad82f9f8d8f907e6f6ecbbb7093f3cb14304c91"),
            new In("sport_clubs", "clubs.tsv.gz", "spt-data-v1", "9fc6a8c0493013dc75c0cea3bbc6b3a1710f524b5ef29e1f6be97e72f0666cdd"),
            new In("sport_fans", "fans.tsv.gz", "spt-data-v1", "a155d7600682e56c91a283aaa1e99e7affb6aa0cf3149f1488fe25dcf83543de"),
            new In("sport_matches", "matches.tsv.gz", "spt-data-v1", "13d7ed98979b581f50e0157602c7f89861a5c3278529cac687af0a7e9a25366f"),
            new In("sport_changes", "schedule_changes.tsv.gz", "spt-data-v1", "d0d966208c42122007d3c6302ccb6c85ffe6a1f62928ed662c7c1343fe8131a2"),
            new In("sport_orders", "ticket_orders.tsv.gz", "spt-data-v1", "1e33d5a0c94a9d8646777593d130f06c1d1c0fe955b25152c1a70208f2d2d76d"),
            new In("sport_entries", "entries.tsv.gz", "spt-data-v1", "ee3b9d1a8148dc4c1228540dd5eee83d8183d2b4a6b4d146fe3f3fe9f2556e5a"),
            new In("sport_broadcasts", "broadcasts.tsv.gz", "spt-data-v1", "c6989aa15e7652193ec08a3d60c0f9397818eb13df7b4573c5a873ec57a9b8a5"),
            new In("sport_views", "broadcast_views.tsv.gz", "spt-data-v1", "692ba7e7da11165399b5cfde68c3ee1f5a53cbb299cedea58a2b5f3379ec0994"),
            new In("bank_banks", "banks.tsv.gz", "bnk-data-v1", "6b36700ce99f45ef8f0435303e5ce8dab71ea2d4bc719229ad999cdd53055f4c"),
            new In("bank_clients", "clients.tsv.gz", "bnk-data-v1", "184c977339998f7c15dc08ca5189ab8d40575bf41c7852e2b0697d715bcc900e"),
            new In("bank_accounts", "accounts.tsv.gz", "bnk-data-v1", "9aeeac649d6192f0595913862d06d4e9e0043d062f551a260134f948db77bb8e"),
            new In("bank_cards", "cards.tsv.gz", "bnk-data-v1", "3ddf18e2948224dc84b737d516b6cf173bf82b8bf774c31514f90a23c1d9fc27"),
            new In("bank_operations", "card_operations.tsv.gz", "bnk-data-v1", "e45c81d7005e15f18c8fbb349ba5595199b9b1de39182191f29ea79b5dadefdf"),
            new In("bank_fraud_checks", "fraud_checks.tsv.gz", "bnk-data-v1", "7e7e4b3c8d2de32145cccafbab012f8d99edc99acf6af445565af2d10b9adc92"),
            new In("bank_devices", "devices.tsv.gz", "bnk-data-v1", "db872621555b7ab87e60f23795ed0e924e7cc67e51a4b0ada1c5fa5eb1546ddf"),
            new In("bank_logins", "logins.tsv.gz", "bnk-data-v1", "004e9b86f5ee44db2c6026cce087d4c019db1ead14f7dd475b2ba484320087e8"),
            new In("net_tenants", "tenants.tsv.gz", "net-data-v1", "4f1bfa66bf4f352171befd250ce8ebf651338d80f45a319ecaeef9b6c7d46abb"),
            new In("net_services", "services.tsv.gz", "net-data-v1", "541298b36bda66ca6a381058220d9a6b50035bd20432fbb40b5400ff19f627ec"),
            new In("net_routes", "routes.tsv.gz", "net-data-v1", "4c22c8c30fdd6ad944d0e889c0a6bf08bf87cf32d4d38bd060af3edd2cb93f46"),
            new In("net_incidents", "incidents.tsv.gz", "net-data-v1", "e6e18d297dd2ee71f078f6419ad5a3a53cf9c5cd7cbe67d685e1a1b79ea2070f"),
            new In("net_incident_services", "incident_services.tsv.gz", "net-data-v1", "9ea3f559f98b1c2e2919a53adac8e055bc5e7abd744d13bee6143223246695b0"),
            new In("net_requests", "http_requests.tsv.gz", "net-data-v1", "93f38cb2256afc83584bbf7061c4b82ab45080924ab46d159ff6bb8411fedc33"),
            new In("crypto_users", "users.tsv.gz", "crp-data-v1", "47bb8e3b04843257575f8d5cdb4efecbc5fce6e9126ecc47e2203de5e6307788"),
            new In("crypto_kyc", "kyc_checks.tsv.gz", "crp-data-v1", "12bf484c37bd5373ec4d4534b17797bca138f5c8588d5908d574bb204050a2a0"),
            new In("crypto_details", "bank_details.tsv.gz", "crp-data-v1", "728a7dded0342690f788f1416fc777bae5720a2a3aaafcf812a6004c8e63d607"),
            new In("crypto_p2p", "p2p_orders.tsv.gz", "crp-data-v1", "62b404e086008bc3b82f38c3c35504b3a60ff89238f3eaa61e3ce8c02898a059"),
            new In("crypto_withdrawals", "withdrawals.tsv.gz", "crp-data-v1", "979d335ab0bfe7c92c0e8b5669cbaa927369e0ca4aa6457853e8ff939efd8099"),
            new In("crypto_deposits", "deposits.tsv.gz", "crp-data-v1", "d6e3c59eae00540120309f23e80b09f91094d3bd49ed20f827beabed0ac28a0e"),
            new In("crypto_fiat", "fiat_transfers.tsv.gz", "crp-data-v1", "20ed5146357015349018dc4212a425afb29d6ae01e6b76e30e962e8f6e2d3cd5"),
            new In("crypto_aml", "aml_alerts.tsv.gz", "crp-data-v1", "08db048f1b340a65ddf376f9db187ce7c0378d2cbd6143614031cb27d51967c9"));

    private SupInputs() {
    }

    public static In in(String name) {
        for (In i : INPUTS) if (i.name().equals(name)) return i;
        throw new IllegalArgumentException("нет входа " + name);
    }

    /** Сверка прочитанного с паспортом и описание входов для манифеста (в порядке паспорта). */
    public static List<Map<String, Object>> manifest(Config cfg, Map<String, TsvIn.Result> got, boolean strict) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<String> bad = new ArrayList<>();
        for (In in : INPUTS) {
            TsvIn.Result r = got.get(in.name());
            if (r == null) throw new IllegalStateException("вход " + in.name() + " не прочитан");
            if (!r.sha256Tsv().equals(in.sha256Tsv())) {
                bad.add(in.name() + " (" + cfg.input(in.name()) + "): sha256_tsv " + r.sha256Tsv() + ", в паспорте " + in.sha256Tsv());
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", in.file());
            m.put("input", in.name());
            m.put("release", in.release());
            m.put("rows", r.rows());
            m.put("sha256_tsv", r.sha256Tsv());
            out.add(m);
        }
        if (!bad.isEmpty()) {
            if (strict) throw new IllegalStateException("входы не совпали с паспортом:\n" + String.join("\n", bad));
            for (String b : bad) System.out.println("ВНИМАНИЕ: " + b);
        }
        return out;
    }

    /** Имена входов по набору-соседу (для документации). */
    public static Map<String, List<String>> byRelease() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (In in : INPUTS) m.computeIfAbsent(in.release(), k -> new ArrayList<>()).add(in.file().replace(".tsv.gz", ""));
        return m;
    }

    static Map<String, TsvIn.Result> newGot() {
        return new HashMap<>();
    }
}
