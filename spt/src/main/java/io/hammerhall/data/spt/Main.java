package io.hammerhall.data.spt;

import io.hammerhall.data.core.gen.Cli;

/** Командная строка набора: {@code generate}, {@code schema}, {@code verify}, {@code freeze}, {@code check}, {@code names}. */
public final class Main {
    private Main() {
    }

    public static void main(String[] a) throws Exception {
        Cli.main(new SptDataset(), a);
    }
}
