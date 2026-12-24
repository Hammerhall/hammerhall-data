package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.world.WorldSlice;

import java.util.List;

/**
 * Что решает строку, когда правило роли к ней не применилось (все звенья владельца пусты, ключ корня вне истины):
 * {@code none} — не своя; {@code all} — своя; {@code draw:<поток>[@<seed>](<поля>)} — жребий по своему ключу
 * ({@link WorldSlice#drawOwn}, порог — доля среза; seed по умолчанию {@link WorldSlice#SEED}); {@code window:<окно>} —
 * окном ({@link Window}).
 */
public sealed interface Fallback {
    record None() implements Fallback {
        @Override
        public String toString() {
            return "none";
        }
    }

    record All() implements Fallback {
        @Override
        public String toString() {
            return "all";
        }
    }

    record Draw(String stream, long seed, List<String> columns) implements Fallback {
        public Draw {
            columns = List.copyOf(columns);
            if (columns.isEmpty()) throw new IllegalArgumentException("жребий без полей ключа: " + stream);
        }

        @Override
        public String toString() {
            return "draw:" + stream + "@" + seed + "(" + String.join(",", columns) + ")";
        }
    }

    record InWindow(Window window) implements Fallback {
        @Override
        public String toString() {
            return "window:" + window;
        }
    }

    Fallback NONE = new None();

    static Fallback parse(String s) {
        if (s == null || s.isEmpty() || s.equals("none")) return NONE;
        if (s.equals("all")) return new All();
        if (s.startsWith("window:")) return new InWindow(Window.parse(s.substring(7)));
        if (s.startsWith("draw:") && s.endsWith(")") && s.indexOf('(') > 5) {
            int p = s.indexOf('(');
            String head = s.substring(5, p);
            long seed = WorldSlice.SEED;
            int at = head.indexOf('@');
            if (at >= 0) {
                seed = Long.parseLong(head.substring(at + 1));
                head = head.substring(0, at);
            }
            if (!head.matches("[a-z][a-z0-9_.]*")) throw new IllegalArgumentException("жребий: имя потока «" + head + "»");
            List<String> cols = RoleFile.splitTop(s.substring(p + 1, s.length() - 1));
            return new Draw(head, seed, cols);
        }
        throw new IllegalArgumentException("запасное правило: none | all | draw:<поток>[@seed](<поля>) | window:<поле>: <окно>, а не «" + s + "»");
    }
}
