package io.hammerhall.data.bnk;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class BankContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new BankDataset();
    }
}
