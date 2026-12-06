package io.hammerhall.data.spt;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class SptContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new SptDataset();
    }
}
