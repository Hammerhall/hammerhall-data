package io.hammerhall.data.sup;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class SupContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new SupDataset();
    }
}
