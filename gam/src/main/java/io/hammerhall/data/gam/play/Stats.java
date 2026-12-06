package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.world.World;

/**
 * Статистика участий в матче 5 × 5: убийства команды — по раундам (у выигравшей раунды — больше), распределены по роли
 * и навыку; смерти команды = убийства соперника; помощь, урон, лечение — по роли.
 */
final class Stats {
    private Stats() {
    }

    static double roleKill(String role) {
        return role.equals("strike") ? 1.6 : role.equals("shield") ? 0.8 : 0.6;
    }

    static double roleDeath(String role) {
        return role.equals("shield") ? 1.2 : role.equals("strike") ? 1.0 : 0.9;
    }

    static double roleAssist(String role) {
        return role.equals("support") ? 1.6 : role.equals("shield") ? 1.1 : 0.8;
    }

    static void team(Rng r, int n, int[] tm, double[] eff, int[] hero, World w, int s1, int s2, int[] kills, int[] deaths,
                     int[] assists, int[] damage, int[] healing) {
        int rounds = Math.max(1, s1 + s2);
        int[] teamKills = new int[3];
        teamKills[1] = r.poisson(rounds * (2.0 + 2.0 * s1 / rounds));
        teamKills[2] = r.poisson(rounds * (2.0 + 2.0 * s2 / rounds));
        for (int t = 1; t <= 2; t++) {
            double[] wk = new double[n], wd = new double[n];
            for (int k = 0; k < n; k++) {
                if (tm[k] != t) continue;
                String role = w.heroRole[hero[k] - 1];
                wk[k] = roleKill(role) * Math.exp((eff[k] - 1450) / 300);
                wd[k] = roleDeath(role) * Math.exp(-(eff[k] - 1450) / 400);
            }
            for (int x = 0; x < teamKills[t]; x++) kills[r.weighted(wk)]++;
            for (int x = 0; x < teamKills[3 - t]; x++) deaths[r.weighted(wd)]++;
        }
        for (int k = 0; k < n; k++) {
            String role = w.heroRole[hero[k] - 1];
            assists[k] = r.poisson(0.55 * teamKills[tm[k]] * roleAssist(role) / 5);
            double base = role.equals("strike") ? 180 : role.equals("shield") ? 260 : 120;
            damage[k] = (int) Math.round(kills[k] * r.uniform(90, 130) * (role.equals("strike") ? 1.15 : 1) + assists[k] * 40
                    + rounds * base * r.uniform(0.8, 1.2));
            healing[k] = role.equals("support") ? (int) Math.round(rounds * r.uniform(250, 450))
                    : role.equals("shield") ? (int) Math.round(rounds * r.uniform(0, 60)) : 0;
        }
    }
}
