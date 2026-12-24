package io.hammerhall.data.core.slice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Опись связей {@code world/links.csv} (CSV RFC 4180: {@code ,}, кавычки, заголовок): столбцы по имени — {@code id},
 * {@code from_dataset}, {@code from_table}, {@code from_columns}, {@code to_dataset}, {@code to_table},
 * {@code to_columns}, {@code kind}, {@code key_rule}, {@code when}, {@code slice}; прочие не разбираются. Наборы —
 * кодом ({@code sto}) или версией ({@code sto-data-v1}); поля — через запятую или пробел. Без столбца {@code slice}
 * — по виду: {@code fk_input}, {@code future_wld} — {@code touch}, прочие — {@code none}.
 */
public final class LinkFile {
    private LinkFile() {
    }

    public static List<Link> read(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    public static List<Link> parse(String text, String source) {
        List<List<String>> rows = csv(text);
        if (rows.isEmpty()) throw new IllegalArgumentException(source + ": пустая опись");
        Map<String, Integer> col = new HashMap<>();
        List<String> head = rows.getFirst();
        for (int i = 0; i < head.size(); i++) col.put(head.get(i).replace("\uFEFF", "").strip(), i);
        for (String need : List.of("from_dataset", "from_table", "from_columns", "to_dataset", "to_table", "to_columns", "kind")) {
            if (!col.containsKey(need)) throw new IllegalArgumentException(source + ": нет столбца " + need);
        }
        List<Link> out = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (int n = 1; n < rows.size(); n++) {
            List<String> r = rows.get(n);
            if (r.size() == 1 && r.getFirst().isBlank()) continue;
            java.util.function.Function<String, String> get = k -> {
                Integer i = col.get(k);
                return i == null || i >= r.size() ? "" : r.get(i).strip();
            };
            try {
                String kind = get.apply("kind");
                String use = get.apply("slice");
                Link.Use u = col.containsKey("slice") ? Link.Use.parse(use)
                        : kind.equals("fk_input") || kind.equals("future_wld") ? Link.Use.TOUCH : Link.Use.NONE;
                String id = get.apply("id");
                out.add(new Link(id.isEmpty() ? "L" + n : id, code(get.apply("from_dataset")), get.apply("from_table"),
                        cols(get.apply("from_columns")), code(get.apply("to_dataset")), get.apply("to_table"),
                        cols(get.apply("to_columns")), kind, KeyRule.parse(get.apply("key_rule")),
                        Link.When.parse(get.apply("when")), u));
            } catch (RuntimeException e) {
                errors.add(source + ":" + (n + 1) + ": " + e.getMessage());
            }
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
        return out;
    }

    /** {@code sto-data-v1} → {@code sto}. */
    static String code(String s) {
        int dash = s.indexOf('-');
        return dash > 0 ? s.substring(0, dash) : s;
    }

    static List<String> cols(String s) {
        List<String> out = new ArrayList<>();
        for (String p : s.split("[,\\s]+")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    /** CSV RFC 4180: поля через запятую, кавычки удваиваются, перевод строки внутри кавычек — часть поля. */
    static List<List<String>> csv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        f.append('"');
                        i++;
                    } else {
                        q = false;
                    }
                } else {
                    f.append(c);
                }
            } else if (c == '"') {
                q = true;
            } else if (c == ',') {
                row.add(f.toString());
                f.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(f.toString());
                f.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                f.append(c);
            }
        }
        if (!f.isEmpty() || !row.isEmpty()) {
            row.add(f.toString());
            rows.add(row);
        }
        return rows;
    }
}
