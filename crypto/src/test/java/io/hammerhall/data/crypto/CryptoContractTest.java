package io.hammerhall.data.crypto;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class CryptoContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new CryptoDataset();
    }
}
