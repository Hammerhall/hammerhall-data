package io.hammerhall.data.crp;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class CrpContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new CrpDataset();
    }
}
