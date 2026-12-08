package io.hammerhall.data.net.world;

import java.util.Locale;
import java.util.Set;

/**
 * Названия настоящих продуктов и компаний, которых в текстах набора быть не должно (строки журналов, сводки изменений,
 * заголовки, клиенты, имена). Ищется слово целиком, без учёта регистра. Названия ОС у устройств — из соседних наборов
 * как есть и сюда не входят.
 */
public final class Brands {
    private Brands() {
    }

    static final Set<String> WORDS = Set.of("nginx", "apache", "prometheus", "grafana", "postgres", "postgresql", "mysql",
            "mariadb", "redis", "memcached", "kafka", "rabbitmq", "elasticsearch", "opensearch", "clickhouse", "cassandra",
            "mongodb", "docker", "containerd", "systemd", "chrony", "chronyd", "haproxy", "envoy", "istio", "consul", "terraform",
            "ansible", "jenkins", "gitlab", "github", "cloudflare", "akamai", "fastly", "aws", "amazon", "google", "azure",
            "yandex", "datadog", "pagerduty", "opsgenie", "splunk", "chrome", "chromium", "firefox", "safari", "opera", "ubuntu",
            "debian", "centos", "ext4", "xfs", "openssh", "netflix", "openresty", "letsencrypt");

    /** Первое найденное название или {@code null}. */
    public static String find(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        int n = s.length(), i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                i++;
                continue;
            }
            int j = i;
            while (j < n && Character.isLetterOrDigit(s.charAt(j))) j++;
            String w = s.substring(i, j);
            if (WORDS.contains(w)) return w;
            i = j;
        }
        return null;
    }
}
