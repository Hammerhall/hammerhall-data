package io.hammerhall.data.net;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class NetContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new NetDataset();
    }
}
