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
import java.util.List;
import java.util.Map;

final class NetDataset implements Dataset {
    static final String CODE = "net";
    static final String VERSION = "net-data-v1";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Сеть и серверы"; }
    @Override public String version() { return VERSION; }
    @Override public String generatorVersion() { return "net-gen 0.1.0"; }
    @Override public long defaultSeed() { return 20261123L; }

    @Override
    public Period period() {
        return new Period(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29),
                Instant.parse("2026-11-29T23:59:59Z"), ZoneOffset.UTC);
    }

    @Override public Schema schema() { return NetSchema.build(); }
    @Override public List<Module> modules() { return List.of(new NetworkModule()); }
    @Override public List<Input> inputs() { return List.of(); }
    @Override public List<Map<String, Object>> readInputs(Config config, boolean strict) { return List.of(); }

    @Override
    public Release.Docs docs() {
        return new NetDocs(Cli.dataDir(this));
    }

    private record NetDocs(Path directory) implements Release.Docs {
        @Override
        public String sourceMd(Schema schema, Map<String, Object> manifest) {
            return """
                    # Сеть и серверы

                    Синтетические журналы и результаты опросов сервисов. Внешних входов нет.
                    Профиль `%s`. Характеристики набора, число строк и суммы — в `manifest.json`.

                    Опрос каждые пять минут. Инцидент действует с начала включительно до
                    восстановления исключительно. Задержка при тайм-ауте представлена как NULL.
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
