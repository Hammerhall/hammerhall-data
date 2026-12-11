package io.hammerhall.data.hld;

import io.hammerhall.data.core.gen.Cli;

/**
 * Командная строка набора: {@code generate}, {@code schema}, {@code verify}, {@code freeze}, {@code check}, {@code names};
 * у {@code generate} — ещё {@code --slice ПАПКА}, режим «срез» ({@link HldSlice}).
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] a) throws Exception {
        Cli.main(new HldDataset(), HldSlice.takeArg(a));
    }
}
