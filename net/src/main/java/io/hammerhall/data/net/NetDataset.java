package io.hammerhall.data.net;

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
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class NetDataset implements Dataset {
    static final String CODE = "net";
    static final String VERSION = "net-data-v1";
    private static final Input CITIES = new Input("cities", "cities.tsv.gz",
            "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f", null);

    private Map<Integer, String> cities = Map.of();

    @Override public String code() { return CODE; }
    @Override public String title() { return "Сеть и серверы"; }
    @Override public String version() { return VERSION; }
    @Override public String generatorVersion() { return "net-gen 0.2.0"; }
    @Override public long defaultSeed() { return 20261123L; }

    @Override
    public Period period() {
        return new Period(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29),
                Instant.parse("2026-11-29T23:59:59Z"), ZoneOffset.UTC);
    }

    @Override public Schema schema() { return NetSchema.build(); }
    @Override public List<Module> modules() { return List.of(new NetworkModule(), new TrafficModule(), new CdnModule(cities)); }
    @Override public List<Input> inputs() { return List.of(CITIES); }

    @Override
    public List<Map<String, Object>> readInputs(Config config, boolean strict) throws IOException {
        WorldCities source = WorldCities.load(config.input(CITIES.name()));
        if (!CITIES.sha256Tsv().equals(source.sha256Tsv())) {
            String mismatch = "cities.tsv.gz: sha256_tsv " + source.sha256Tsv() + ", ожидался " + CITIES.sha256Tsv();
            if (strict) throw new IOException(mismatch);
            System.err.println("предупреждение: " + mismatch);
        }
        cities = source.names();
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", CITIES.file());
        input.put("release", "wld-data-v1");
        input.put("sha256_tsv", source.sha256Tsv());
        return List.of(input);
    }

    @Override
    public Release.Docs docs() {
        return new NetDocs(Cli.dataDir(this));
    }

    private record NetDocs(Path directory) implements Release.Docs {
        @Override
        public String sourceMd(Schema schema, Map<String, Object> manifest) {
            return """
                    # Сеть и серверы

                    Синтетические журналы, опросы, метрики, IPv4-события и запросы сегментов видео.
                    Города узлов доставки взяты из `wld-data-v1` (GeoNames, CC BY 4.0).
                    Профиль `%s`. Характеристики набора, число строк и суммы — в `manifest.json`.

                    Опрос каждые пять минут. Инцидент действует с начала включительно до
                    восстановления исключительно. Задержка при тайм-ауте представлена как NULL.
                    У событий с полем `received_at` возможна задержка и перестановка по времени доставки.
                    IPv4 записан в том числе как беззнаковое 32-битное число.
                    TSV в UTF-8, время в секундах Unix (UTC).

                    ## Схема

                    """.formatted(manifest.get("profile"))
                    + SchemaDot.sourceMd(schema) + "\n## Поля\n\n" + SchemaExport.fieldsMarkdown(schema);
        }

        @Override
        public String license() {
            try {
                return Files.readString(directory.resolve("LICENSE")).replace("\r\n", "\n");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
