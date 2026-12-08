package io.hammerhall.data.wld.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Снимок справочника одного прогона (вход {@code nsi}): разбирается один раз, дальше — из памяти; другой путь или другое
 * содержимое (sha256) — заново. Как {@link SnapshotSource} у входа {@code source}.
 */
public final class NsiSource {
    private Path path;
    private String sha256;
    private NsiData data;

    public synchronized NsiData load(Path p) throws IOException {
        Path abs = p.toAbsolutePath().normalize();
        if (!Files.isRegularFile(abs)) throw new IOException("нет снимка справочника: " + abs);
        String sum = Snapshot.sha256(abs);
        if (data == null || !abs.equals(path) || !sum.equals(sha256)) {
            NsiData d = NsiData.read(abs);
            path = abs;
            sha256 = sum;
            data = d;
        }
        return data;
    }

    public synchronized NsiData loaded() {
        if (data == null) throw new IllegalStateException("снимок справочника ещё не прочитан");
        return data;
    }

    public synchronized boolean isLoaded() {
        return data != null;
    }

    public synchronized String sha256() {
        loaded();
        return sha256;
    }
}
