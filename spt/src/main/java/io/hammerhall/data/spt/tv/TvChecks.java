package io.hammerhall.data.spt.tv;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Самопроверки эфиров: просмотр — в окне эфира или повтора; подписка «Кино» действует весь просмотр (не бесплатный
 * тариф), качество — не выше тарифа; устройство — пользователя и уже видевшееся в «Кино» (кроме заложенного шва);
 * потоков одновременно — не больше тарифа вместе с просмотрами кино (кроме заложенного «общего пароля»); ничего после
 * «сейчас».
 */
final class TvChecks {
    private TvChecks() {
    }

    static void run(TvWorld w, SptInputs.Loaded in, Period p, CheckReport r) {
        long now = p.nowEpoch();
        List<String> bad = new ArrayList<>();
        Map<Integer, List<TvWorld.View>> byUser = new HashMap<>();
        int seam = 0, over = 0, replay = 0;
        for (TvWorld.View v : w.views) {
            byUser.computeIfAbsent(v.user, k -> new ArrayList<>()).add(v);
            TvWorld.Broadcast b = v.b;
            if (v.end <= v.start || v.end >= now) bad.add("просмотр " + v.id + ": время");
            if (v.live ? v.start < b.starts || v.end > b.ends : v.start < b.ends || v.end > b.replayUntil) bad.add("просмотр " + v.id + ": вне эфира или повтора");
            SptInputs.Sub s = w.subAt(in.subs.get(v.user), v.start);
            if (s == null || v.end >= s.endsAt()) bad.add("просмотр " + v.id + ": нет подписки");
            else {
                String q = in.plans.get(s.planId()).maxQuality();
                if (v.quality > Arrays.asList(TvWorld.QUALITY).indexOf(q)) bad.add("просмотр " + v.id + ": качество выше тарифа");
            }
            SptInputs.Device d = null;
            for (SptInputs.Device x : in.devices.getOrDefault(v.user, List.of())) if (x.id() == v.device) d = x;
            if (d == null) bad.add("просмотр " + v.id + ": устройство не пользователя");
            else if (d.firstSeen() > v.start) {
                if (v.deviceSeam) seam++;
                else bad.add("просмотр " + v.id + ": устройство раньше первого появления");
            }
            if (!v.live) replay++;
        }
        r.expectNone("эфир: просмотр — в окне эфира или повтора, подписка «Кино» действует, качество не выше тарифа, "
                + "устройство — пользователя (кроме заложенного шва)", bad, String.format(Locale.ROOT,
                "%d эфиров, %d просмотров мира, повторов %.1f %%", w.broadcasts.size(), w.views.size(),
                100.0 * replay / StrictMath.max(1, w.views.size())));
        r.expect("заложено: просмотр на устройстве раньше его первого появления в «Кино» — малой долей", seam > 0 && seam == w.planDeviceSeam,
                "случаев " + seam);
        // потоки: эфир + кино ≤ тарифа
        bad = new ArrayList<>();
        for (Map.Entry<Integer, List<TvWorld.View>> e : byUser.entrySet()) {
            List<long[]> iv = new ArrayList<>();
            for (SptInputs.MovView mv : in.views.getOrDefault(e.getKey(), List.of())) iv.add(new long[]{mv.start(), mv.end(), 0});
            for (TvWorld.View v : e.getValue()) iv.add(new long[]{v.start, v.end, v.overStreams ? 1 : 0});
            for (TvWorld.View v : e.getValue()) {
                int n = 0;
                boolean anyPlanted = false;
                for (long[] x : iv) {
                    if (x[0] <= v.start && v.start < x[1]) {
                        n++;
                        if (x[2] == 1) anyPlanted = true;
                    }
                }
                SptInputs.Sub s = w.subAt(in.subs.get(v.user), v.start);
                int limit = s == null ? 0 : in.plans.get(s.planId()).maxStreams();
                if (n > limit) {
                    if (anyPlanted) over++;
                    else bad.add("пользователь " + v.user + ": потоков " + n + " > " + limit);
                }
            }
        }
        r.expectNone("эфир: одновременных потоков не больше тарифа — вместе с просмотрами кино (кроме заложенного «общего "
                + "пароля»)", bad, "зрителей мира " + byUser.size());
        r.expect("заложено: потоков больше тарифа («общий пароль») — малой долей", over > 0, "моментов " + over);
    }
}
