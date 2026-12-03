package io.hammerhall.data.game;

import io.hammerhall.data.core.gen.Cli;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        Cli.main(new GameDataset(), args);
    }
}
