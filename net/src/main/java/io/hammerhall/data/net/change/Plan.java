package io.hammerhall.data.net.change;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.net.world.Catalog;

import java.util.ArrayList;
import java.util.List;

/**
 * План отказов и изменений — мировой (от seed и дня), один на все профили: выкатки, прочие изменения, отказы (будущие
 * инциденты) и их действие на сервисы, площадки и узлы; заложенные события журналов и атак. Профили отличаются числом
 * людей и запросов, а не тем, что и когда ломалось.
 */
public final class Plan {
    public static final Key<Plan> KEY = Key.of("net.plan");

    public record Deploy(int id, int service, String version, String commit, int author, long firstCommit, long started,
                         long finished, String strategy, String result, Integer rollbackOf, boolean hotfix) {
    }

    public record Change(int id, String kind, Integer service, Integer site, int author, Long planned, Long started,
                         Long finished, String status, String summary) {
    }

    /** Действие отказа на сервис: доля 5xx и 429 сверху, множитель задержки; вид ущерба для incident_services. */
    public record Impact(int service, String impact, double err, double lat, double thr) {
    }

    /**
     * Отказ — будущий инцидент. Моменты: начало ущерба, смягчение (ущерб остановлен), решение. {@code detect} —
     * как его найдут: {@code auto} — по тревогам и опросу (что раньше), {@code customer} — тихий отказ (заложено),
     * {@code engineer} — заметил инженер при выкатке.
     */
    public record Fault(int no, int severity, int tenant, int service, long start, long mitigated, long resolved,
                        String cause, Integer deploy, Integer change, List<Impact> impacts, String detect, String title,
                        int flags) {
        public boolean has(int flag) {
            return (flags & flag) != 0;
        }
    }

    /** Флаги отказа. */
    public static final int FULL_OUTAGE = 1, SILENT = 2, REOPENED = 4, FREEZE = 8, CERT = 16, DNS = 32, CAPACITY_1111 = 64,
            LOG_HOLE = 128, POP_DARK = 256, BRUTE = 512, SCRAPER = 1024, DDOS = 2048, HOST_CRASH = 4096, LEAK = 8192;

    /** Кратковременное возмущение без инцидента (тревога может загореться, инцидента нет). */
    public record Blip(int service, long start, long end, double err, double lat) {
    }

    /** Событие узла: {@code crash} — упал, {@code gap} — пропал из сбора, жив; {@code ntp} — часы убежали на {@code value} с. */
    public record HostEvent(int host, String kind, long start, long end, double value) {
    }

    /** Событие площадки: {@code dark} — точка без связи с хранилищем журналов (строки приходят пачкой), {@code degraded}. */
    public record SiteEvent(int site, String kind, long start, long end, double value) {
    }

    /** Атака или фон для следов: перебор паролей, скрейпер, DDoS, перебор SSH. */
    public record Attack(int no, String kind, long start, long end, int sources, long requests, double blocked, int fault) {
    }

    public final Load load;
    public final List<Deploy> deploys = new ArrayList<>();
    public final List<Change> changes = new ArrayList<>();
    public final List<Fault> faults = new ArrayList<>();
    public final List<Blip> blips = new ArrayList<>();
    public final List<HostEvent> hostEvents = new ArrayList<>();
    public final List<SiteEvent> siteEvents = new ArrayList<>();
    public final List<Attack> attacks = new ArrayList<>();
    /** Окна полного отказа клиента: tenant, начало, конец. */
    public final List<long[]> outages = new ArrayList<>();
    /** Дыра конвейера журналов: [начало, конец). */
    public long logHoleFrom, logHoleTo;
    /** Утечка памяти: сервис, выкатка с утечкой, выкатка-исправление. */
    public int leakService, leakDeploy, leakFix;
    /** База, у которой диск кончится после «сейчас»: узел (полного парка). */
    public int diskHost;
    /** Истёкший сертификат: сервис, начало, конец (запросы к нему не доходят до HTTP). */
    public long[] certOutage;
    /** Правка DNS, после которой — NXDOMAIN (заложено); точка без связи (заложено). */
    public int dnsChange, darkSite;
    /** Экземпляры сервиса по часам. */
    public final short[][] instances;
    public final Effects effects;

    Plan(Load load, int hours) {
        this.load = load;
        this.instances = new short[Catalog.SERVICES.size() + 1][hours + 1];
        this.effects = new Effects();
    }

    public Deploy deploy(int id) {
        return deploys.get(id - 1);
    }

    public int instances(int service, int hour) {
        short[] a = instances[service];
        return a[Math.max(0, Math.min(a.length - 1, hour))];
    }

    /** Окно полного отказа клиента, покрывающее момент; {@code null} — нет. */
    public long[] outage(int tenant, long t) {
        for (long[] o : outages) if (o[0] == tenant && t >= o[1] && t < o[2]) return o;
        return null;
    }
}
