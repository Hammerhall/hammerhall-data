package io.hammerhall.data.sport;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class SportContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new SportDataset();
    }
}
