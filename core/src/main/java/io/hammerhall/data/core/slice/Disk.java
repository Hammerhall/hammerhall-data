package io.hammerhall.data.core.slice;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.CopyOption;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * Переименование и удаление на диске, где файл может ненадолго занять другая программа: Windows не переименовывает папку,
 * пока в ней открыт хоть один файл, и не удаляет открытый файл (антивирус, индексатор, проводник). Отказ файловой системы
 * — повтор с паузами до {@link #LIMIT_MS}, потом — ошибка с причиной. Содержимого файлов не касается.
 */
final class Disk {
    /** Сколько ждать занятый файл, мс. */
    static final long LIMIT_MS = 30_000;

    private Disk() {
    }

    /** Действие с диском. */
    @FunctionalInterface
    interface Step {
        void run() throws IOException;
    }

    static void move(Path from, Path to, CopyOption... options) throws IOException {
        retry(from + " → " + to, LIMIT_MS, () -> Files.move(from, to, options));
    }

    static void deleteIfExists(Path p) throws IOException {
        retry(p + " (удаление)", LIMIT_MS, () -> Files.deleteIfExists(p));
    }

    /** Удалить папку со всем содержимым; нет её — ничего. */
    static void deleteTree(Path dir) throws IOException {
        retry(dir + " (удаление)", LIMIT_MS, () -> {
            if (!Files.exists(dir)) return;
            List<Path> all;
            try (var s = Files.walk(dir)) {
                all = s.sorted(Comparator.reverseOrder()).toList();
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
            for (Path p : all) Files.deleteIfExists(p);
        });
    }

    /** Повторять {@code step}, пока файловая система отказывает ({@link FileSystemException}, кроме «файла нет»), до {@code limitMs}. */
    static void retry(String what, long limitMs, Step step) throws IOException {
        long t0 = System.nanoTime(), pause = 50;
        while (true) {
            try {
                step.run();
                return;
            } catch (NoSuchFileException e) {
                throw e;
            } catch (FileSystemException e) {
                if ((System.nanoTime() - t0) / 1_000_000 + pause > limitMs) {
                    throw new IOException(what + ": не вышло за " + limitMs / 1000 + " с — файл держит другая программа (антивирус, проводник, "
                            + "индексатор) или нет прав; закрой её и повтори ту же команду: " + e, e);
                }
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(what + ": прервано", e);
            }
            pause = Math.min(pause * 2, 2_000);
        }
    }
}
