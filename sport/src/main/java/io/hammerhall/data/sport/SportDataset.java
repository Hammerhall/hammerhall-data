package io.hammerhall.data.sport;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SportDataset implements Dataset {
    static final String CODE = "sport";
    static final String VERSION = "sport-data-v1";
    static final Period PERIOD = new Period(LocalDate.of(2027, 3, 6), LocalDate.of(2027, 7, 31),
            Instant.parse("2027-07-31T23:59:59Z"), ZoneOffset.UTC);
    private static final Input SUBSCRIPTIONS = new Input("subscriptions", "subscriptions.tsv.gz",
            "388b6eb71f2411b992380d66b788f98f3721ff7454d66e8a02f41bd949d96c4d", null);

    private List<Subscriptions.Entitlement> viewers = List.of();

    @Override public String code() { return CODE; }
    @Override public String title() { return "Футбол и трансляции"; }
    @Override public String version() { return VERSION; }
    @Override public String generatorVersion() { return "sport-gen 0.1.0"; }
    @Override public long defaultSeed() { return 20270306L; }
    @Override public Period period() { return PERIOD; }
    @Override public Schema schema() { return SportSchema.build(); }
    @Override public List<Module> modules() { return List.of(new FootballModule(), new BroadcastModule(viewers)); }
    @Override public List<Input> inputs() { return List.of(SUBSCRIPTIONS); }

    @Override
    public List<Map<String, Object>> readInputs(Config config, boolean strict) throws IOException {
        Subscriptions source = Subscriptions.load(config.input(SUBSCRIPTIONS.name()));
        if (!SUBSCRIPTIONS.sha256Tsv().equals(source.sha256Tsv())) {
            String message = "subscriptions.tsv.gz: sha256_tsv " + source.sha256Tsv()
                    + ", ожидался " + SUBSCRIPTIONS.sha256Tsv();
            if (strict) throw new IOException(message);
            System.err.println("предупреждение: " + message);
        }
        viewers = source.viewers();
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", SUBSCRIPTIONS.file());
        input.put("release", "mov-data-v1");
        input.put("sha256_tsv", source.sha256Tsv());
        return List.of(input);
    }

    @Override
    public Release.Docs docs() {
        return new Release.Docs() {
            @Override
            public String sourceMd(Schema schema, Map<String, Object> manifest) {
                return """
                        # Футбол и трансляции

                        Синтетический сезон с передачами, ударами и голами. xG задан в тысячных долях.
                        Время события и время получения хранятся отдельно. Счёт матча выведен из его событий.
                        Подписчики трансляций взяты из `subscriptions` выпуска `mov-data-v1` (CC0 1.0).

                        Профиль `%s`. Контрольные суммы, фактическое число строк и входы — в `manifest.json`.

                        ## Схема

                        """.formatted(manifest.get("profile"))
                        + SchemaDot.sourceMd(schema) + "\n## Поля\n\n" + SchemaExport.fieldsMarkdown(schema);
            }

            @Override
            public String license() {
                try {
                    return Files.readString(Cli.dataDir(SportDataset.this).resolve("LICENSE")).replace("\r\n", "\n");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }
}
