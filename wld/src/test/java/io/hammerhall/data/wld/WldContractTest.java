package io.hammerhall.data.wld;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Общие тесты набора (паспорт, схема, small-выпуск, внутренние имена) — для «Мира». Входы — настоящие снимки
 * источников и справочника, если они есть ({@code WLD_SOURCE}, {@code WLD_NSI}, {@code -Dwld.source}, {@code -Dwld.nsi},
 * {@code wld/work/}), иначе — крошечные из {@link TinySnapshot} и {@link TinyNsi}: так тесты идут и без снимков.
 */
class WldContractTest extends DatasetContract {
    static {
        try {
            TinySnapshot.useIfNoSnapshot();
            TinyNsi.useIfNoSnapshot();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected Dataset dataset() {
        return new WldDataset();
    }
}
