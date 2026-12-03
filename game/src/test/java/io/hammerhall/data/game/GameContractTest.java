package io.hammerhall.data.game;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;

class GameContractTest extends DatasetContract {
    @Override
    protected Dataset dataset() {
        return new GameDataset();
    }
}
