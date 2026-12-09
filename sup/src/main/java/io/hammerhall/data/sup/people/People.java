package io.hammerhall.data.sup.people;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sup.causes.Causes;
import io.hammerhall.data.sup.causes.Kinds;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;
import io.hammerhall.data.sup.world.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Люди и обращения вместе: кто написал (запись бренда или профиль поддержки), с какого ящика; ящики, которые знает
 * бренд (на день регистрации; метка бренда, опечатка, общий ящик семьи), согласия. Всё — для всего мира; профиль
 * режет по человеку.
 */
public final class People {
    public static final Key<People> KEY = Key.of("sup.people");

    /** Профиль поддержки: человек, бренд, ящик (или пусто — чат без входа), заведён, имя как подписался. */
    public record Profile(int number, int person, int brand, String mailbox, long created, String first, String last,
                          String display) {
        public long id() {
            return (Recs.SUP + 1L) * Recs.ID_BASE + number;
        }
    }

    /** Контакт записи (как знает бренд или поддержка): вид, значение, подтверждён, с — по. */
    public record Contact(String kind, String value, boolean verified, long from, long to) {
    }

    public final World world;
    public final Persons persons;
    public final Catalog catalog;
    public final Plan plan;
    public final Map<Integer, Long> anonymized;
    public final List<Profile> profiles = new ArrayList<>();
    /** Выборки ящика записи (общий ящик семьи, опечатка, метка бренда). */
    private RandomStreams.Stream boxSt;

    /** Ящик, который знает бренд записи {@code i} (с регистрации); у броней — {@code null}. */
    public String knownBox(int i) {
        return knownBox(i, null);
    }

    /**
     * Ящик записи — без хранения (≈ 7 млн строк в {@code full}): ящик человека на день регистрации, иногда — общий ящик
     * семьи, опечатка или метка бренда; у аукциона — его почта. {@code counts} — опечаток, меток, общих (или {@code null}).
     */
    private String knownBox(int i, long[] counts) {
        Recs r = world.recs;
        if (r.src[i] == Recs.AIR) return null;
        if (r.src[i] == Recs.AUC && r.handle[i] != null) return r.handle[i];
        Rng g = boxSt.at(r.id(i));
        int pi = persons.personOf[i];
        int day = (int) Math.floorDiv(r.created[i], 86_400L);
        String b = persons.boxOn(pi, day);
        String fb = persons.familyBox(pi);
        if (fb != null && g.chance(0.30)) {
            b = fb;
            if (counts != null) counts[2]++;
        }
        double u = g.nextDouble();
        if (u < 0.03) {
            b = typo(b, g);
            if (counts != null) counts[0]++;
        } else if (u < 0.13) {
            int at = b.indexOf('@');
            b = b.substring(0, at) + "+" + catalog.brands.get(Recs.BRAND[r.src[i]]).code() + b.substring(at);
            if (counts != null) counts[1]++;
        }
        return b;
    }

    /** Обновление контакта записи поддержкой: момент и новый ящик (по записи). */
    public final Map<Integer, List<long[]>> contactUpdates = new HashMap<>();
    public final Map<Integer, List<String>> contactUpdateBoxes = new HashMap<>();
    /** Согласие на обмен между брендами (cross_brand) по записи: дано, отозвано (эпоха, секунды; 0 — нет). */
    public final int[] crossGiven, crossWithdrawn;
    public final Map<String, Long> stats;

    People(World w, Persons ps, Catalog cat, Causes.Result cr, long seed) {
        this.world = w;
        this.persons = ps;
        this.catalog = cat;
        this.plan = cr.plan();
        this.anonymized = cr.anonymized();
        this.stats = new java.util.TreeMap<>(cr.stats());
        Recs r = w.recs;
        RandomStreams rs = new RandomStreams(seed);
        crossGiven = new int[r.n];
        crossWithdrawn = new int[r.n];
        RandomStreams.Stream consSt = rs.stream("sup.people.consent");
        boxSt = rs.stream("sup.people.known");
        long[] counts = new long[3];
        for (int i = 0; i < r.n; i++) {
            if (r.src[i] == Recs.AIR) continue;
            int pi = ps.personOf[i];
            knownBox(i, counts);
            Rng c = consSt.at(r.id(i));
            // согласие — склонность человека (≈ 70 % дают у всех своих брендов), с небольшим разбросом по записи
            boolean inclined = consSt.at(ps.id(pi), 1).chance(0.70);
            if (c.chance(inclined ? 0.96 : 0.06)) {
                crossGiven[i] = (int) (Math.max(r.created[i], w.from() - 400 * 86_400L) + (long) (c.nextDouble() * 20 * 86_400));
                if (c.chance(0.02)) {
                    long wd = crossGiven[i] + (long) (c.exponential(200) * 86_400);
                    crossWithdrawn[i] = wd >= w.now() ? 0 : (int) wd;
                }
            }
        }
        stats.put("contacts.typo", counts[0]);
        stats.put("contacts.brand_tag", counts[1]);
        stats.put("contacts.family_box", counts[2]);
        requesters(seed);
    }

    static String typo(String box, Rng r) {
        int at = box.indexOf('@');
        String local = box.substring(0, at);
        if (local.length() < 3) return box;
        int i = 1 + r.nextInt(local.length() - 2);
        char[] c = local.toCharArray();
        char t = c[i];
        c[i] = c[i + 1];
        c[i + 1] = t;
        String s = new String(c);
        return s.equals(local) ? local + local.charAt(local.length() - 1) + box.substring(at) : s + box.substring(at);
    }

    /**
     * Кто написал: почта и форма — с ящика человека на день обращения (иногда — общего ящика семьи); бренд узнаёт запись по
     * знакомому ящику, иначе — профиль поддержки (письмо с незнакомого адреса); чат без входа — тоже профиль; звонок —
     * опознан по ФИО и рождению (иначе профиль); приложение — всегда вход.
     */
    private void requesters(long seed) {
        Recs r = world.recs;
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.people.requester");
        Map<String, Integer> profileByKey = new HashMap<>();
        long unknown = 0, anon = 0, familyBox = 0;
        for (int i = 0; i < plan.n; i++) {
            int pi = plan.person[i];
            if (pi < 0) {
                plan.rec[i] = -1;
                continue;
            }
            int b = plan.brand[i];
            int rec = recordAt(pi, b, plan.rec[i], plan.at[i]);
            plan.rec[i] = rec;
            Rng g = st.at(i, plan.at[i]);
            int ch = plan.channel[i];
            int day = (int) Math.floorDiv(plan.at[i], 86_400L);
            String box = null;
            boolean profile = false;
            if (ch == 2 || ch == 5) {
                box = persons.boxOn(pi, day);
                String fb = persons.familyBox(pi);
                if (fb != null && g.chance(0.2)) {
                    box = fb;
                    plan.flags[i] |= Plan.F_FAMILY_BOX;
                    familyBox++;
                }
                if (rec < 0 || (!known(rec, box, plan.at[i]) && g.chance(0.6))) {
                    profile = true;
                    plan.flags[i] |= Plan.F_UNKNOWN_BOX;
                    unknown++;
                }
                if (rec >= 0 && plan.kind[i] == Kinds.BG && catalog.categories.get(plan.cat[i] - 1).leaf().equals("contacts")) {
                    contactUpdates.computeIfAbsent(rec, x -> new ArrayList<>()).add(new long[]{plan.at[i]});
                    contactUpdateBoxes.computeIfAbsent(rec, x -> new ArrayList<>()).add(persons.boxOn(pi, day));
                }
            } else if (ch == 1 || ch == 4) {
                if (rec < 0 || g.chance(0.15)) {
                    profile = true;
                    plan.flags[i] |= Plan.F_ANON;
                    anon++;
                }
            } else if (ch == 0) {
                if (rec < 0 || g.chance(0.10)) profile = true;
            } else if (rec < 0) {
                profile = true;
            }
            if (profile) {
                String key = pi + "|" + b + "|" + (box == null ? "anon:" + ch : box);
                Integer num = profileByKey.get(key);
                if (num == null) {
                    num = profiles.size() + 1;
                    profileByKey.put(key, num);
                    Rng nr = st.at(num, 77);
                    String f = persons.names.get(persons.first[pi]), l = persons.names.get(persons.last[pi]);
                    String fn = f, ln = nr.chance(0.6) ? l : null, dn = null;
                    if (box == null && nr.chance(0.5)) {
                        fn = null;
                        ln = null;
                        dn = nr.chance(0.5) ? f : Persons.translit(f) + " " + (l == null ? "" : Persons.translit(l).substring(0, 1));
                    }
                    profiles.add(new Profile(num, pi, b, box, plan.at[i], fn, ln, dn == null ? null : dn.trim()));
                }
                plan.support[i] = num - 1;
            }
        }
        stats.put("requesters.unknown_box", unknown);
        stats.put("requesters.anonymous_chat", anon);
        stats.put("requesters.family_box", familyBox);
        stats.put("support_profiles", (long) profiles.size());
    }

    /**
     * Запись человека у бренда на момент {@code at} (заведена не позже): предпочтительно запись повода; у «Драупнира» —
     * клиент банка, не бронь; нет такой — {@code -1} (напишет профиль поддержки).
     */
    int recordAt(int pi, int brand, int hint, long at) {
        Recs r = world.recs;
        if (hint >= 0 && Recs.BRAND[r.src[hint]] == brand && r.src[hint] != Recs.AIR && r.created[hint] <= at) return hint;
        int best = -1;
        for (int q = persons.recStart[pi]; q < persons.recStart[pi + 1]; q++) {
            int rec = persons.recList[q];
            if (Recs.BRAND[r.src[rec]] != brand || r.src[rec] == Recs.AIR || r.created[rec] > at) continue;
            if (best < 0 || r.created[rec] < r.created[best]) best = rec;
        }
        return best;
    }

    /** Ящик знаком бренду на момент (с регистрации или после обновления контакта поддержкой). */
    boolean known(int rec, String box, long at) {
        String kb = knownBox(rec);
        if (box.equals(kb)) return true;
        String norm = box.replaceAll("\\+[a-z]+@", "@");
        if (norm.equals(kb.replaceAll("\\+[a-z]+@", "@"))) return true;
        List<long[]> up = contactUpdates.get(rec);
        if (up == null) return false;
        List<String> bx = contactUpdateBoxes.get(rec);
        for (int k = 0; k < up.size(); k++) if (up.get(k)[0] <= at && bx.get(k).equals(box)) return true;
        return false;
    }

    /** Контакты записи по времени: ящик бренда, обновления поддержки, логин и ник. */
    public List<Contact> contacts(int rec) {
        Recs r = world.recs;
        List<Contact> out = new ArrayList<>(3);
        if (r.src[rec] == Recs.AIR) return out;
        long end = anonymized.getOrDefault(rec, 0L);
        List<long[]> up = contactUpdates.get(rec);
        long first = r.created[rec];
        long to = up == null ? end : up.getFirst()[0];
        out.add(new Contact("email", knownBox(rec), r.src[rec] == Recs.AUC || (r.id(rec) & 7) < 6, first, to));
        if (up != null) {
            List<String> bx = contactUpdateBoxes.get(rec);
            for (int k = 0; k < up.size(); k++) {
                long f = up.get(k)[0];
                long t = k + 1 < up.size() ? up.get(k + 1)[0] : end;
                if (t != 0 && t <= f) continue;
                out.add(new Contact("email", bx.get(k), true, f, t));
            }
        }
        if (r.src[rec] == Recs.MOV && r.handle[rec] != null) out.add(new Contact("login", r.handle[rec], true, first, end));
        if (r.src[rec] == Recs.GAM && r.display[rec] != null) out.add(new Contact("nickname", r.display[rec], true, first, end));
        return out;
    }

    /** Флаги обращения для заложенного: не меньше заданного числа, по хешу. */
    static int[] pickSome(Plan p, java.util.function.IntPredicate ok, int count, RandomStreams.Stream st) {
        List<Integer> c = new ArrayList<>();
        for (int i = 0; i < p.n; i++) if (ok.test(i)) c.add(i);
        c.sort((a, b) -> Long.compare(st.hash(a), st.hash(b)));
        int[] out = new int[Math.min(count, c.size())];
        for (int i = 0; i < out.length; i++) out[i] = c.get(i);
        Arrays.sort(out);
        return out;
    }
}
