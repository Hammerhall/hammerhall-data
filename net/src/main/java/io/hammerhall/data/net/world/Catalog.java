package io.hammerhall.data.net.world;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Справочник мира, заданный кодом: клиенты провайдера, команды, сервисы, граф вызовов, маршруты. Одинаков во всех
 * профилях и не зависит от входов. Имена — выдуманные, без настоящих продуктов: «управляемая база», а не название СУБД.
 */
public final class Catalog {
    private Catalog() {
    }

    public static final int HVERGELMIR = 1, SVARTALFHEIM = 2, KREMEN = 3, DRAUPNIR = 4;

    public record Tenant(int id, String code, String name, String kind, String domain, String dataset, LocalDate since) {
    }

    public static final List<Tenant> TENANTS = List.of(
            new Tenant(HVERGELMIR, "hvergelmir", "Хвергельмир", "provider", "hvergelmir.example", null, LocalDate.of(2019, 3, 1)),
            new Tenant(SVARTALFHEIM, "svartalfheim", "Свартальвхейм", "customer", "svartalfheim.example", "mov-data-v1",
                    LocalDate.of(2021, 6, 1)),
            new Tenant(KREMEN, "kremen", "Кременъ", "customer", "kremen.example", "sto-data-v1", LocalDate.of(2020, 9, 1)),
            new Tenant(DRAUPNIR, "draupnir", "Драупнир", "customer", "draupnir.example", "bnk-data-v1", LocalDate.of(2023, 2, 1)));

    public record Team(int id, String code, String name, int tenant, String kind, int ackTargetMin) {
    }

    public static final List<Team> TEAMS = List.of(
            new Team(1, "kremen-storefront", "Витрина «Кременъ»", KREMEN, "product", 5),
            new Team(2, "kremen-checkout", "Оформление и оплата «Кременъ»", KREMEN, "product", 5),
            new Team(3, "kremen-catalog", "Каталог и поиск «Кременъ»", KREMEN, "product", 5),
            new Team(4, "svart-playback", "Воспроизведение «Свартальвхейма»", SVARTALFHEIM, "product", 5),
            new Team(5, "svart-content", "Каталог и аккаунты «Свартальвхейма»", SVARTALFHEIM, "product", 5),
            new Team(6, "draupnir-online", "Онлайн-банк «Драупнира»", DRAUPNIR, "product", 5),
            new Team(7, "edge", "Край и CDN", HVERGELMIR, "platform", 5),
            new Team(8, "security", "Защита", HVERGELMIR, "platform", 5),
            new Team(9, "network", "Сеть и DNS", HVERGELMIR, "platform", 5),
            new Team(10, "compute", "Вычисления и Kubernetes", HVERGELMIR, "platform", 30),
            new Team(11, "data", "Данные: базы, кэш, очередь, хранилище", HVERGELMIR, "platform", 30),
            new Team(12, "observability", "Наблюдаемость", HVERGELMIR, "platform", 30),
            new Team(13, "delivery", "Доставка кода", HVERGELMIR, "platform", 30),
            new Team(14, "access", "Доступ и бастионы", HVERGELMIR, "platform", 30));

    /**
     * Сервис и его модель: медиана задержки без нагрузки, отношение p95 и p99 к медиане, доля 5xx в покое.
     *
     * @param host публичное имя; {@code null} — внутренний
     */
    public record Service(int id, String code, int tenant, int team, int tier, String kind, String host, int minInst,
                          int maxInst, int sloMs, int baseMs, double k95, double k99, double baseErr) {
    }

    private static final List<Service> S = new ArrayList<>();

    private static void svc(String code, int tenant, int team, int tier, String kind, String host, int minI, int maxI,
                            int sloMs, int baseMs, double k95, double k99, double err) {
        S.add(new Service(S.size() + 1, code, tenant, team, tier, kind, host, minI, maxI, sloMs, baseMs, k95, k99, err));
    }

    static {
        String k = "kremen.example", ka = "api.kremen.example";
        svc("kremen-web", KREMEN, 1, 1, "web", k, 6, 40, 800, 120, 3.2, 6.5, 0.0006);
        svc("kremen-static", KREMEN, 1, 2, "edge", "static.kremen.example", 2, 8, 300, 15, 4.0, 9.0, 0.0002);
        svc("kremen-images", KREMEN, 1, 2, "api", "img.kremen.example", 4, 24, 400, 35, 3.5, 8.0, 0.0003);
        svc("kremen-api-gateway", KREMEN, 3, 1, "api", ka, 6, 40, 500, 8, 3.0, 6.0, 0.0001);
        svc("kremen-catalog", KREMEN, 3, 1, "api", null, 6, 40, 300, 45, 3.0, 6.0, 0.0004);
        svc("kremen-search", KREMEN, 3, 1, "api", null, 4, 30, 600, 90, 3.4, 7.5, 0.0006);
        svc("kremen-prices", KREMEN, 3, 1, "api", null, 4, 24, 200, 20, 2.8, 5.5, 0.0003);
        svc("kremen-stock", KREMEN, 3, 1, "api", null, 4, 24, 200, 25, 2.8, 5.5, 0.0003);
        svc("kremen-cart", KREMEN, 2, 1, "api", null, 4, 24, 300, 40, 3.0, 6.0, 0.0004);
        svc("kremen-orders", KREMEN, 2, 1, "api", null, 4, 30, 800, 180, 2.6, 5.0, 0.0005);
        svc("kremen-payments", KREMEN, 2, 1, "api", null, 4, 24, 1500, 450, 2.4, 4.5, 0.0005);
        svc("kremen-promo", KREMEN, 2, 2, "api", null, 2, 12, 300, 30, 3.0, 6.0, 0.0004);
        svc("kremen-recommendations", KREMEN, 1, 2, "api", null, 4, 24, 500, 70, 3.2, 7.0, 0.0008);
        svc("kremen-reviews", KREMEN, 1, 2, "api", null, 2, 12, 400, 50, 3.0, 6.5, 0.0005);
        svc("kremen-accounts", KREMEN, 3, 1, "api", null, 4, 20, 400, 60, 2.8, 5.5, 0.0004);
        svc("kremen-delivery", KREMEN, 3, 2, "api", null, 2, 12, 500, 80, 3.0, 6.5, 0.0006);
        svc("kremen-notifications", KREMEN, 3, 3, "worker", null, 2, 8, 2000, 200, 2.5, 5.0, 0.0010);
        svc("kremen-backoffice", KREMEN, 2, 2, "api", "backoffice.kremen.example", 2, 6, 1000, 150, 2.5, 5.0, 0.0004);
        svc("kremen-callcenter", KREMEN, 2, 2, "web", "callcenter.kremen.example", 2, 6, 1000, 150, 2.5, 5.0, 0.0004);
        svc("kremen-analytics", KREMEN, 1, 3, "worker", null, 2, 8, 2000, 50, 3.0, 8.0, 0.0010);
        String s = "svartalfheim.example", sa = "api.svartalfheim.example";
        svc("svart-web", SVARTALFHEIM, 5, 1, "web", s, 4, 24, 800, 110, 3.2, 6.5, 0.0006);
        svc("svart-api-gateway", SVARTALFHEIM, 5, 1, "api", sa, 4, 30, 500, 8, 3.0, 6.0, 0.0001);
        svc("svart-catalog", SVARTALFHEIM, 5, 1, "api", null, 4, 24, 300, 40, 3.0, 6.0, 0.0004);
        svc("svart-search", SVARTALFHEIM, 5, 2, "api", null, 2, 16, 600, 85, 3.4, 7.5, 0.0006);
        svc("svart-recommendations", SVARTALFHEIM, 5, 2, "api", null, 4, 24, 500, 90, 3.2, 7.0, 0.0008);
        svc("svart-playback", SVARTALFHEIM, 4, 1, "api", null, 4, 30, 800, 120, 2.8, 5.5, 0.0004);
        svc("svart-license", SVARTALFHEIM, 4, 1, "api", null, 4, 24, 600, 60, 2.8, 5.5, 0.0004);
        svc("svart-accounts", SVARTALFHEIM, 5, 1, "api", null, 2, 16, 400, 50, 2.8, 5.5, 0.0004);
        svc("svart-billing", SVARTALFHEIM, 5, 2, "api", null, 2, 12, 1000, 120, 2.6, 5.0, 0.0005);
        svc("svart-ratings", SVARTALFHEIM, 5, 3, "api", null, 2, 8, 400, 40, 3.0, 6.0, 0.0005);
        svc("svart-media-origin", SVARTALFHEIM, 4, 1, "data", null, 4, 16, 1500, 80, 3.5, 9.0, 0.0003);
        svc("svart-transcoder", SVARTALFHEIM, 4, 3, "worker", null, 2, 12, 60000, 5000, 2.0, 3.5, 0.0020);
        String d = "draupnir.example", da = "api.draupnir.example";
        svc("draupnir-web", DRAUPNIR, 6, 1, "web", d, 4, 16, 800, 130, 3.0, 6.0, 0.0005);
        svc("draupnir-api-gateway", DRAUPNIR, 6, 1, "api", da, 4, 20, 500, 10, 3.0, 6.0, 0.0001);
        svc("draupnir-auth", DRAUPNIR, 6, 1, "api", null, 4, 16, 1000, 220, 2.4, 4.5, 0.0004);
        svc("draupnir-accounts", DRAUPNIR, 6, 1, "api", null, 4, 16, 500, 70, 2.8, 5.5, 0.0004);
        svc("draupnir-history", DRAUPNIR, 6, 1, "api", null, 4, 16, 800, 140, 3.0, 6.5, 0.0005);
        svc("draupnir-cards", DRAUPNIR, 6, 2, "api", null, 2, 12, 500, 60, 2.8, 5.5, 0.0004);
        svc("draupnir-transfers", DRAUPNIR, 6, 1, "api", null, 2, 12, 1000, 150, 2.6, 5.0, 0.0005);
        svc("draupnir-notifications", DRAUPNIR, 6, 3, "worker", null, 2, 8, 2000, 100, 2.5, 5.0, 0.0010);
        svc("edge-gateway", HVERGELMIR, 7, 1, "edge", null, 12, 48, 300, 3, 3.0, 7.0, 0.00005);
        svc("edge-waf", HVERGELMIR, 8, 1, "edge", null, 6, 24, 100, 1, 3.0, 7.0, 0.00002);
        svc("cdn-edge", HVERGELMIR, 7, 1, "edge", "video.svartalfheim.example", 30, 200, 200, 4, 3.5, 9.0, 0.0001);
        svc("dns", HVERGELMIR, 9, 1, "infra", null, 4, 8, 50, 2, 2.5, 5.0, 0.00005);
        svc("logs-pipeline", HVERGELMIR, 12, 2, "data", null, 4, 16, 5000, 30, 3.0, 8.0, 0.0002);
        svc("metrics-store", HVERGELMIR, 12, 2, "data", null, 4, 12, 2000, 25, 3.0, 8.0, 0.0002);
        svc("alerting", HVERGELMIR, 12, 2, "infra", null, 2, 4, 1000, 15, 2.5, 5.0, 0.0001);
        svc("ci-runner", HVERGELMIR, 13, 3, "worker", null, 4, 32, 600000, 90000, 2.0, 3.5, 0.0050);
        svc("image-registry", HVERGELMIR, 13, 2, "infra", null, 2, 6, 2000, 80, 3.0, 7.0, 0.0003);
        svc("managed-db", HVERGELMIR, 11, 1, "data", null, 6, 18, 100, 4, 3.0, 8.0, 0.00005);
        svc("managed-cache", HVERGELMIR, 11, 1, "data", null, 6, 18, 20, 1, 2.5, 6.0, 0.00002);
        svc("queue", HVERGELMIR, 11, 1, "data", null, 3, 9, 200, 5, 3.0, 7.0, 0.00005);
        svc("object-storage", HVERGELMIR, 11, 2, "data", null, 4, 12, 1000, 40, 3.0, 8.0, 0.0002);
        svc("k8s-control", HVERGELMIR, 10, 1, "infra", null, 3, 5, 1000, 30, 3.0, 7.0, 0.0001);
        svc("bastion", HVERGELMIR, 14, 2, "infra", "bastion.hvergelmir.example", 2, 4, 1000, 50, 2.5, 5.0, 0.0001);
    }

    public static final List<Service> SERVICES = List.copyOf(S);
    private static final Map<String, Service> BY_CODE = new HashMap<>();

    static {
        for (Service x : SERVICES) BY_CODE.put(x.code(), x);
    }

    public static Service service(String code) {
        Service x = BY_CODE.get(code);
        if (x == null) throw new IllegalArgumentException("нет сервиса " + code);
        return x;
    }

    // ---------------------------------------------------------------- граф вызовов

    public record Dep(int caller, int callee, String mode, boolean critical) {
    }

    private static final List<Dep> D = new ArrayList<>();

    private static void dep(String caller, String mode, boolean critical, String... callees) {
        for (String c : callees) D.add(new Dep(service(caller).id(), service(c).id(), mode, critical));
    }

    static {
        // край: вход → защита; шлюзы клиентов — за краем
        dep("edge-gateway", "sync", true, "edge-waf", "dns");
        dep("cdn-edge", "sync", true, "svart-media-origin", "dns");
        dep("cdn-edge", "async", false, "logs-pipeline");
        dep("edge-gateway", "async", false, "logs-pipeline");
        dep("edge-waf", "async", false, "logs-pipeline");
        // «Кременъ»
        dep("kremen-web", "sync", true, "kremen-api-gateway");
        dep("kremen-web", "sync", false, "managed-cache");
        dep("kremen-api-gateway", "sync", true, "kremen-catalog", "kremen-search", "kremen-prices", "kremen-stock",
                "kremen-cart", "kremen-orders", "kremen-payments", "kremen-accounts");
        dep("kremen-api-gateway", "sync", false, "kremen-promo", "kremen-recommendations", "kremen-reviews", "kremen-delivery");
        dep("kremen-catalog", "sync", true, "managed-db");
        dep("kremen-catalog", "sync", false, "managed-cache", "kremen-prices", "kremen-stock");
        dep("kremen-search", "sync", true, "kremen-catalog");
        dep("kremen-search", "sync", false, "managed-cache");
        dep("kremen-prices", "sync", true, "managed-db");
        dep("kremen-prices", "sync", false, "managed-cache", "kremen-promo");
        dep("kremen-stock", "sync", true, "managed-db");
        dep("kremen-stock", "sync", false, "managed-cache");
        dep("kremen-cart", "sync", true, "managed-db", "kremen-prices");
        dep("kremen-cart", "sync", false, "kremen-stock", "kremen-promo");
        dep("kremen-orders", "sync", true, "managed-db", "kremen-cart", "kremen-stock", "kremen-prices", "kremen-accounts");
        dep("kremen-orders", "sync", false, "kremen-delivery", "kremen-promo");
        dep("kremen-orders", "async", false, "queue", "kremen-notifications", "kremen-analytics");
        dep("kremen-payments", "sync", true, "managed-db", "kremen-orders");
        dep("kremen-payments", "async", false, "queue", "kremen-notifications");
        dep("kremen-promo", "sync", true, "managed-db");
        dep("kremen-recommendations", "sync", false, "managed-cache", "kremen-catalog", "object-storage");
        dep("kremen-reviews", "sync", true, "managed-db");
        dep("kremen-accounts", "sync", true, "managed-db");
        dep("kremen-accounts", "sync", false, "managed-cache");
        dep("kremen-delivery", "sync", true, "managed-db");
        dep("kremen-notifications", "async", true, "queue");
        dep("kremen-backoffice", "sync", true, "kremen-orders", "kremen-payments", "managed-db");
        dep("kremen-callcenter", "sync", true, "kremen-api-gateway");
        dep("kremen-images", "sync", true, "object-storage");
        dep("kremen-static", "sync", true, "object-storage");
        dep("kremen-analytics", "async", true, "queue", "object-storage");
        // «Свартальвхейм»
        dep("svart-web", "sync", true, "svart-api-gateway");
        dep("svart-api-gateway", "sync", true, "svart-catalog", "svart-playback", "svart-license", "svart-accounts");
        dep("svart-api-gateway", "sync", false, "svart-search", "svart-recommendations", "svart-billing", "svart-ratings");
        dep("svart-catalog", "sync", true, "managed-db");
        dep("svart-catalog", "sync", false, "managed-cache");
        dep("svart-search", "sync", true, "svart-catalog");
        dep("svart-recommendations", "sync", false, "managed-cache", "svart-catalog", "object-storage");
        dep("svart-playback", "sync", true, "managed-db", "svart-accounts", "svart-license", "svart-catalog");
        dep("svart-playback", "async", false, "queue");
        dep("svart-license", "sync", true, "managed-db", "svart-accounts");
        dep("svart-accounts", "sync", true, "managed-db");
        dep("svart-accounts", "sync", false, "managed-cache", "svart-billing");
        dep("svart-billing", "sync", true, "managed-db");
        dep("svart-billing", "async", false, "queue");
        dep("svart-ratings", "sync", true, "managed-db");
        dep("svart-media-origin", "sync", true, "object-storage");
        dep("svart-transcoder", "sync", true, "object-storage");
        dep("svart-transcoder", "async", true, "queue");
        // «Драупнир»
        dep("draupnir-web", "sync", true, "draupnir-api-gateway");
        dep("draupnir-api-gateway", "sync", true, "draupnir-auth", "draupnir-accounts", "draupnir-history");
        dep("draupnir-api-gateway", "sync", false, "draupnir-cards", "draupnir-transfers");
        dep("draupnir-auth", "sync", true, "managed-db");
        dep("draupnir-auth", "sync", false, "managed-cache");
        dep("draupnir-auth", "async", false, "draupnir-notifications");
        dep("draupnir-accounts", "sync", true, "managed-db");
        dep("draupnir-accounts", "sync", false, "managed-cache");
        dep("draupnir-history", "sync", true, "managed-db");
        dep("draupnir-cards", "sync", true, "managed-db");
        dep("draupnir-transfers", "sync", true, "managed-db", "draupnir-accounts");
        dep("draupnir-transfers", "async", false, "queue", "draupnir-notifications");
        dep("draupnir-notifications", "async", true, "queue");
        // платформа
        dep("logs-pipeline", "sync", true, "object-storage");
        dep("logs-pipeline", "async", false, "queue");
        dep("metrics-store", "sync", true, "object-storage");
        dep("alerting", "sync", true, "metrics-store");
        dep("alerting", "sync", false, "logs-pipeline");
        dep("ci-runner", "sync", true, "image-registry", "object-storage", "k8s-control");
        dep("image-registry", "sync", true, "object-storage");
        dep("k8s-control", "sync", false, "image-registry");
        dep("k8s-control", "async", false, "metrics-store");
        dep("managed-db", "async", false, "object-storage", "metrics-store");
        dep("managed-cache", "async", false, "metrics-store");
        dep("queue", "async", false, "metrics-store");
        dep("bastion", "async", false, "logs-pipeline");
        dep("dns", "async", false, "metrics-store");
    }

    public static final List<Dep> DEPS = List.copyOf(D);

    // ---------------------------------------------------------------- маршруты

    /**
     * Маршрут: сервис, хост, метод, шаблон пути, что в {@code {id}}, вид, пишется ли выборкой, медиана ответа.
     *
     * @param bytes типичный размер ответа, байт
     */
    public record Route(int id, int service, String host, String method, String path, String refKind, String kind,
                        boolean sampled, int baseMs, int bytes) {
        public String key() {
            return method + " " + host + path;
        }

        /** Путь с подставленным номером. */
        public String path(long ref) {
            int i = path.indexOf("{id}");
            return i < 0 ? path : path.substring(0, i) + ref + path.substring(i + 4);
        }
    }

    private static final List<Route> R = new ArrayList<>();

    private static void route(String svc, String host, String method, String path, String ref, String kind, int ms,
                              int bytes) {
        // целиком пишутся деловые записи, которые есть у соседа (заказ, оплата, возврат, просмотр, вход «Драупнира»);
        // чтения, файлы и прочие записи (корзина, лицензия) — выборкой по посетителю
        boolean business = kind.equals("write") && (ref != null && !ref.equals("product") || path.equals("/api/orders")
                || path.equals("/api/playback"));
        boolean sampled = (kind.equals("read") || kind.equals("static") || kind.equals("write")) && !business;
        Service x = service(svc);
        R.add(new Route(R.size() + 1, x.id(), host, method, path, ref, kind, sampled, ms, bytes));
    }

    static {
        String k = "kremen.example", ka = "api.kremen.example";
        route("kremen-web", k, "GET", "/", null, "read", 110, 48_000);
        route("kremen-web", k, "GET", "/catalog/{id}", "category", "read", 130, 62_000);
        route("kremen-web", k, "GET", "/product/{id}", "product", "read", 140, 71_000);
        route("kremen-web", k, "GET", "/search", null, "read", 150, 58_000);
        route("kremen-web", k, "GET", "/cart", null, "read", 100, 31_000);
        route("kremen-web", k, "GET", "/checkout", null, "read", 120, 29_000);
        route("kremen-web", k, "GET", "/account/orders", null, "read", 120, 27_000);
        route("kremen-static", "static.kremen.example", "GET", "/assets/{id}", null, "static", 6, 38_000);
        route("kremen-images", "img.kremen.example", "GET", "/products/{id}", "product", "static", 20, 54_000);
        route("kremen-catalog", ka, "GET", "/api/products/{id}", "product", "read", 45, 6_200);
        route("kremen-catalog", ka, "GET", "/api/categories/{id}/products", "category", "read", 70, 21_000);
        route("kremen-search", ka, "GET", "/api/search", null, "read", 90, 18_500);
        route("kremen-search", ka, "GET", "/api/search/suggest", null, "read", 25, 1_400);
        route("kremen-prices", ka, "GET", "/api/products/{id}/price", "product", "read", 18, 600);
        route("kremen-stock", ka, "GET", "/api/products/{id}/stock", "product", "read", 22, 900);
        route("kremen-reviews", ka, "GET", "/api/products/{id}/reviews", "product", "read", 50, 9_800);
        route("kremen-recommendations", ka, "GET", "/api/recommendations", null, "read", 70, 7_400);
        route("kremen-promo", ka, "GET", "/api/promo/active", null, "read", 28, 2_300);
        route("kremen-delivery", ka, "GET", "/api/delivery/options", null, "read", 80, 3_100);
        route("kremen-cart", ka, "GET", "/api/cart", null, "read", 35, 2_700);
        route("kremen-cart", ka, "POST", "/api/cart/items", null, "write", 45, 1_100);
        route("kremen-cart", ka, "DELETE", "/api/cart/items/{id}", "product", "write", 40, 300);
        route("kremen-accounts", ka, "GET", "/api/me", null, "read", 40, 1_600);
        route("kremen-accounts", ka, "POST", "/api/auth/login", null, "write", 160, 800);
        route("kremen-orders", ka, "POST", "/api/orders", "order", "write", 180, 2_200);
        route("kremen-orders", ka, "GET", "/api/orders/{id}", "order", "read", 50, 3_400);
        route("kremen-payments", ka, "POST", "/api/orders/{id}/pay", "order", "write", 450, 900);
        route("kremen-backoffice", "backoffice.kremen.example", "POST", "/internal/orders/{id}/refund", "order", "write", 160, 400);
        route("kremen-backoffice", "backoffice.kremen.example", "POST", "/internal/orders/{id}/cancel-payment", "order", "write", 140, 400);
        String s = "svartalfheim.example", sa = "api.svartalfheim.example";
        route("svart-web", s, "GET", "/", null, "read", 100, 44_000);
        route("svart-web", s, "GET", "/title/{id}", "title", "read", 120, 52_000);
        route("svart-catalog", sa, "GET", "/api/home", null, "read", 60, 24_000);
        route("svart-catalog", sa, "GET", "/api/titles/{id}", "title", "read", 40, 5_400);
        route("svart-catalog", sa, "GET", "/api/titles/{id}/episodes", "title", "read", 45, 7_900);
        route("svart-catalog", sa, "GET", "/api/titles/{id}/preview", "title", "read", 35, 1_800);
        route("svart-catalog", sa, "GET", "/api/originals/{id}", "original", "read", 40, 6_100);
        route("svart-search", sa, "GET", "/api/search", null, "read", 85, 12_000);
        route("svart-recommendations", sa, "GET", "/api/recommendations", null, "read", 90, 9_600);
        route("svart-accounts", sa, "GET", "/api/me", null, "read", 45, 1_500);
        route("svart-billing", sa, "GET", "/api/subscription", null, "read", 70, 1_200);
        route("svart-ratings", sa, "GET", "/api/titles/{id}/rating", "title", "read", 35, 400);
        route("svart-license", sa, "POST", "/api/license", null, "write", 60, 2_400);
        route("svart-playback", sa, "POST", "/api/playback", "view", "write", 120, 3_100);
        route("svart-playback", sa, "POST", "/api/playback/{id}/stop", "view", "write", 50, 200);
        String d = "draupnir.example", da = "api.draupnir.example";
        route("draupnir-web", d, "GET", "/", null, "read", 120, 39_000);
        route("draupnir-auth", da, "POST", "/api/auth/login", "login", "write", 220, 1_300);
        route("draupnir-auth", da, "POST", "/api/auth/logout", null, "write", 40, 200);
        route("draupnir-accounts", da, "GET", "/api/accounts", null, "read", 70, 3_800);
        route("draupnir-history", da, "GET", "/api/history", null, "read", 140, 14_000);
        route("draupnir-cards", da, "GET", "/api/cards", null, "read", 60, 2_600);
        route("draupnir-transfers", da, "GET", "/api/transfers/templates", null, "read", 80, 3_300);
        route("draupnir-notifications", da, "GET", "/api/notifications", null, "read", 50, 2_200);
        // проверочные адреса внешнего опроса
        route("kremen-web", k, "GET", "/healthz", null, "probe", 8, 120);
        route("kremen-api-gateway", ka, "GET", "/healthz", null, "probe", 6, 120);
        route("kremen-images", "img.kremen.example", "GET", "/healthz", null, "probe", 5, 120);
        route("svart-web", s, "GET", "/healthz", null, "probe", 8, 120);
        route("svart-api-gateway", sa, "GET", "/healthz", null, "probe", 6, 120);
        route("cdn-edge", "video.svartalfheim.example", "GET", "/healthz", null, "probe", 4, 120);
        route("draupnir-web", d, "GET", "/healthz", null, "probe", 8, 120);
        route("draupnir-api-gateway", da, "GET", "/healthz", null, "probe", 6, 120);
        route("edge-gateway", "status.hvergelmir.example", "GET", "/healthz", null, "probe", 5, 120);
        route("bastion", "bastion.hvergelmir.example", "GET", "/healthz", null, "probe", 5, 120);
        // служебные маршруты всех сервисов (внутри, не на краю)
        for (Service x : SERVICES) {
            String host = x.code() + ".svc.hvergelmir.example";
            route(x.code(), host, "GET", "/healthz", null, "internal", 2, 60);
            route(x.code(), host, "GET", "/metrics", null, "internal", 4, 9_000);
            route(x.code(), host, "GET", "/readyz", null, "internal", 2, 60);
        }
        route("ci-runner", "ci.hvergelmir.example", "POST", "/api/pipelines", null, "internal", 300, 900);
        route("ci-runner", "ci.hvergelmir.example", "GET", "/api/pipelines/{id}", null, "internal", 60, 4_000);
        route("image-registry", "registry.hvergelmir.example", "GET", "/v2/{id}/manifests", null, "internal", 40, 2_000);
        route("image-registry", "registry.hvergelmir.example", "PUT", "/v2/{id}/manifests", null, "internal", 120, 300);
        route("alerting", "alerts.hvergelmir.example", "POST", "/api/alerts", null, "internal", 15, 200);
        route("logs-pipeline", "logs.hvergelmir.example", "POST", "/ingest", null, "internal", 25, 100);
        route("metrics-store", "metrics.hvergelmir.example", "POST", "/write", null, "internal", 20, 100);
        route("metrics-store", "metrics.hvergelmir.example", "GET", "/query", null, "internal", 60, 8_000);
        route("object-storage", "objects.hvergelmir.example", "GET", "/{id}", null, "internal", 35, 250_000);
        route("object-storage", "objects.hvergelmir.example", "PUT", "/{id}", null, "internal", 60, 200);
        route("k8s-control", "k8s.hvergelmir.example", "GET", "/api/v1/pods", null, "internal", 30, 40_000);
    }

    public static final List<Route> ROUTES = List.copyOf(R);
    private static final Map<String, Route> ROUTE_BY_KEY = new HashMap<>();

    static {
        for (Route r : ROUTES) {
            if (ROUTE_BY_KEY.put(r.key(), r) != null) throw new IllegalStateException("маршрут дважды: " + r.key());
        }
    }

    /** Маршрут по ключу «МЕТОД хост/путь». */
    public static Route route(String key) {
        Route r = ROUTE_BY_KEY.get(key);
        if (r == null) throw new IllegalArgumentException("нет маршрута " + key);
        return r;
    }
}
