package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.check.CheckReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.hammerhall.data.gam.chat.Evidence.BLOCKED;
import static io.hammerhall.data.gam.chat.Evidence.BLOCKED_MUTED;
import static io.hammerhall.data.gam.chat.Evidence.K_BANTER;
import static io.hammerhall.data.gam.chat.Evidence.K_GENERIC_TOX;
import static io.hammerhall.data.gam.chat.Evidence.K_QUICK_SPAM;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX1;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX2;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX3;
import static io.hammerhall.data.gam.chat.Evidence.MASKED;

/**
 * Счёт чата на лету (то же, что записано): правила строк (автор, момент, немота, язык), улики, следы заложенного и
 * коридоры {@code full} (спецификация, §6): строк на матч 5 × 5 — 10–14, без набранного текста — 25–32 %, токсичных —
 * 5–9 %, не доставленных фильтром — не больше 0,5 %. У меньших профилей коридоры — только печать.
 */
final class ChatStats {
    long matches, duels, duelLines, fiveMatches, fiveLines, fiveNoTyped, lines, typed, quick, toxic, blocked, masked, muted;
    long outside, muteBad, nonRuBad;
    final List<String> examples = new ArrayList<>();
    // улики
    long evidence, forced, evQuickMuted, evTyped, evBanter;
    // следы
    long yule, patch, lag, farmSpam, mutedBursts, banterLines;
    // кланы
    long clanLines, clanSessions, clanBad, clanShadow, clanShadowSwitch, clanBlocked, clanMuted, clanYule;

    void line(MatchChat.Line l, long at, long start, long winEnd, boolean mutedNow) {
        lines++;
        if (l.typed) typed++;
        else quick++;
        if (l.kind == K_TOX1 || l.kind == K_TOX2 || l.kind == K_TOX3 || l.kind == K_BANTER || l.kind == K_QUICK_SPAM
                || l.kind == K_GENERIC_TOX) toxic++;
        if (l.filter == BLOCKED) blocked++;
        if (l.filter == MASKED) masked++;
        if (l.status == BLOCKED_MUTED) muted++;
        if (at < start || at >= winEnd) {
            outside++;
            example("строка вне матча или после ухода: игрок " + l.player + ", " + at);
        }
        boolean shouldMute = l.typed && mutedNow;
        if (shouldMute != (l.status == BLOCKED_MUTED)) {
            muteBad++;
            example("немота не по правилу: игрок " + l.player + ", " + at);
        }
        if (!l.ru && !Phrases.generic(l.text)) {
            nonRuBad++;
            example("не-ru — не общая фраза: «" + l.text + "»");
        }
    }

    void match(int mode, boolean fiveByFive, int n, boolean anyTyped) {
        matches++;
        if (mode == Published.DUEL) {
            duels++;
            duelLines += n;
        }
        if (fiveByFive) {
            fiveMatches++;
            fiveLines += n;
            if (!anyTyped) fiveNoTyped++;
        }
    }

    void evidence(int kind, boolean mutedNow) {
        evidence++;
        if (kind == K_QUICK_SPAM) evQuickMuted++;
        else evTyped++;
        if (kind == K_BANTER) evBanter++;
    }

    void example(String s) {
        if (examples.size() < 8) examples.add(s);
    }

    static String pct(long a, long b) {
        return String.format(Locale.ROOT, "%.2f %%", b == 0 ? 0 : 100.0 * a / b);
    }

    void report(CheckReport r, boolean full, long toxicityReports, long reportsSeen, long reports) {
        r.expectNone("chat: автор — человек матча, момент — в матче, у ушедшего — до ухода", outside, examples,
                "строк " + lines);
        r.expectNone("chat: набранное под немотой — только blocked_muted, и только под ней", muteBad, examples,
                "под немотой " + muted);
        r.expectNone("chat: не-ru — только общие фразы (gg, wp, glhf, ?, ok)", nonRuBad, examples, "");
        r.expect("chat: у каждой жалобы toxicity — видимая улика уровня ≥ 1 до конца матча", evidence == toxicityReports,
                "улик " + evidence + " из " + toxicityReports + "; дописано " + forced + ", насмешки под немотой "
                        + evQuickMuted + " (" + pct(evQuickMuted, evidence) + "), перепалка " + evBanter);
        r.expect("chat: каждая жалоба — из матча выпуска", reportsSeen == reports, "жалоб " + reportsSeen + " из " + reports);
        double perMatch = fiveMatches == 0 ? 0 : fiveLines / (double) fiveMatches;
        double noText = fiveMatches == 0 ? 0 : 100.0 * fiveNoTyped / fiveMatches;
        double tox = lines == 0 ? 0 : 100.0 * toxic / lines;
        double blk = lines == 0 ? 0 : 100.0 * blocked / lines;
        String d = String.format(Locale.ROOT, "строк на матч 5 × 5 %.2f (10–14), без набранного %.1f %% (25–32), токсичных "
                + "%.2f %% (5–9), не доставлено фильтром %.3f %% (≤ 0,5); справка: на поединок %.2f", perMatch, noText, tox, blk,
                duels == 0 ? 0 : duelLines / (double) duels);
        boolean ok = perMatch >= 10 && perMatch <= 14 && noText >= 25 && noText <= 32 && tox >= 5 && tox <= 9 && blk <= 0.5;
        if (full) r.expect("chat: коридоры full", ok, d);
        else r.ok("chat: коридоры (печать, не full)", d + (ok ? "" : " — вне коридора"));
        r.ok("chat: следы — «Йоль», патч, инцидент, спам ферм, насмешки под немотой",
                "строк «Йоля» " + yule + ", про правленых героев " + patch + ", про задержки " + lag + ", спама ферм " + farmSpam
                        + ", очередей насмешек " + mutedBursts + ", перепалок-улик " + banterLines);
        r.expectNone("chat: клан — член в момент, внутри сессии, клан не распущен", clanBad, examples,
                "сообщений " + clanLines + " в " + clanSessions + " сессиях");
        r.ok("chat: кланы — фильтр, немота, «Йоль», общая учётная запись", "не доставлено " + clanBlocked + ", под немотой "
                + clanMuted + ", «Йоля» " + clanYule + ", сообщений второго человека " + clanShadow + " (язык сменился в пределах часа — "
                + clanShadowSwitch + ")");
    }
}
