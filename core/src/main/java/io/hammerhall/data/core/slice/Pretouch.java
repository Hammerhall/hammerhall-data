package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Касания от набора, который строит генератор ({@code hld}, режим {@code --slice}): его таблицы, одинаковые во всех
 * профилях (сумма {@code sha256_tsv} выпуска в папке {@code from} = ожиданиям {@code full} в репозитории), войдут в срез
 * как есть — их ссылки на соседей ставятся запросами касания до проходов соседей.
 */
public final class Pretouch {
    private Pretouch() {
    }

    @SuppressWarnings("unchecked")
    public static void run(SliceRun run, Path from, String code) throws IOException {
        Plan.DatasetPlan d = run.plan.datasets.get(code);
        if (d == null) throw new IllegalArgumentException("нет набора " + code + " в плане");
        Path exp = SliceCli.root().resolve(code).resolve("expected").resolve(code + "-data-v1-full.json");
        Map<String, Object> e = (Map<String, Object>) Json.parse(Files.readString(exp, StandardCharsets.UTF_8));
        Map<String, String> fullSha = new HashMap<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) e.get("files")) fullSha.put((String) f.get("table"), (String) f.get("sha256_tsv"));
        Map<String, Object> m = SliceCli.manifest(from);
        Map<String, Map<String, LongKeys>> req = new LinkedHashMap<>();
        for (SliceProfile p : run.profiles) req.put(p.name(), new LinkedHashMap<>());
        int same = 0;
        for (Map<String, Object> f : (List<Map<String, Object>>) m.get("files")) {
            String table = (String) f.get("table");
            if (!f.get("sha256_tsv").equals(fullSha.get(table))) continue;
            same++;
            Plan.TablePlan t = d.table(table);
            long n = 0;
            try (TsvReader r = new TsvReader(from.resolve(table + ".tsv.gz"))) {
                TsvReader.Line l = new TsvReader.Line();
                while (r.next(l)) {
                    for (Plan.RefPlan ref : t.touches) {
                        if (ref.tCode.equals(code) || ref.kind == Plan.Kind.CHECK) continue;
                        if (run.plan.datasets.get(ref.tCode).table(ref.tTable).whole()) continue;
                        long k = ref.key(l, Map.of());
                        if (k == Keys.NONE) continue;
                        for (SliceProfile p : run.profiles) req.get(p.name()).computeIfAbsent(ref.target(), x -> new LongKeys()).add(k);
                        n++;
                    }
                }
            }
            if (n > 0) SliceCli.log("  касания от " + code + "." + table + ": ссылок " + n);
        }
        for (SliceProfile p : run.profiles) {
            SliceRun.PState ps = run.new PState(p);
            for (Map.Entry<String, LongKeys> x : req.get(p.name()).entrySet()) {
                Path pf = run.pendingFile(ps, x.getKey(), "req");
                LongKeys old = SliceRun.readKeys(pf);
                if (old != null) x.getValue().addAll(old);
                SliceRun.writeKeys(pf, x.getValue());
                SliceCli.log("  запрос касания " + p.name() + " " + x.getKey() + ": ключей " + x.getValue().size());
            }
        }
        SliceCli.log(code + ": таблиц, равных full, " + same + " — касания поставлены");
    }
}
