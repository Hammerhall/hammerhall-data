package io.hammerhall.data.world.slice;

import io.hammerhall.data.air.AirDataset;
import io.hammerhall.data.auc.AucDataset;
import io.hammerhall.data.bnk.BankDataset;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.slice.SliceCli;
import io.hammerhall.data.crp.CrpDataset;
import io.hammerhall.data.gam.GameDataset;
import io.hammerhall.data.hld.HldDataset;
import io.hammerhall.data.mov.MovDataset;
import io.hammerhall.data.net.NetDataset;
import io.hammerhall.data.spt.SptDataset;
import io.hammerhall.data.sto.StoDataset;
import io.hammerhall.data.sup.SupDataset;
import io.hammerhall.data.wld.WldDataset;

import java.util.List;

/**
 * Точка входа среза мира: двенадцать наборов (их схемы) в порядке графа входов ({@code tools/graph.py}) →
 * {@link SliceCli}. Запуск — {@code world/slice/slice.sh}.
 */
public final class Main {
    private Main() {
    }

    /** Наборы в порядке графа входов: поставщики раньше читателей. */
    public static List<Dataset> datasets() {
        return List.of(new WldDataset(), new AirDataset(), new StoDataset(), new AucDataset(), new MovDataset(),
                new GameDataset(), new SptDataset(), new BankDataset(), new NetDataset(), new CrpDataset(),
                new SupDataset(), new HldDataset());
    }

    public static void main(String[] args) throws Exception {
        System.exit(SliceCli.exec(datasets(), args));
    }
}
