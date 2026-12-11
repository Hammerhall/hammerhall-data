package io.hammerhall.data.hld;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class HldContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new HldDataset();
    }
}
