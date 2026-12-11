package io.hammerhall.data.hld.payroll;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.assets.Assets;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.model.Src;
import io.hammerhall.data.hld.ops.OpsModule;
import io.hammerhall.data.hld.people.Staff;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Табель и зарплата: табель по дням (операторы — смены «Фенсалира», курьеры — доставки, дежурства — сети, прочие — по
 * календарю), начисления за месяц (оклад, часы, сдельно, ночные, праздничные, дежурства, премии, отпускные, больничные
 * за счёт работодателя, компенсация при увольнении), НДФЛ по шкале нарастающим итогом, взносы по базе года (IT — свои),
 * НС и ПЗ; аванс 20-го, расчёт 5-го; ГПХ — акты блоков съёмок и матчей; командировки — авансовые отчёты.
 */
public final class PayrollModule implements Module {
    static final LocalDate WINDOW = LocalDate.of(2025, 10, 1), NOW = LocalDate.of(2027, 8, 31);
    static final long NOW_AT = 1_819_756_800L;

    @Override
    public String name() {
        return "payroll";
    }

    @Override
    public List<String> requires() {
        return List.of("ops");
    }

    @Override
    public List<String> tables() {
        return List.of("timesheets", "absences", "payroll_lines");
    }

    private GenContext ctx;
    private Journal j;
    private Staff staff;
    private Taxes taxes;
    private Flows flows;
    private final Map<Long, List<long[]>> agentShifts = new HashMap<>();
    private final Map<Long, List<long[]>> oncall = new HashMap<>();
    private Map<Long, long[]> courierDays;
    private TableSink pl;
    private final Payouts.Check payouts = new Payouts.Check();
    private int nextLine = 1;
    private RandomStreams.Stream err;
    private final int e01 = Items.id("E01"), e02 = Items.id("E02"), e03 = Items.id("E03"), e04 = Items.id("E04"), e05 = Items.id("E05"),
            c13 = Items.id("C13");

    /** Начисления юрлица за месяц для проводок: строки по сотруднику. */
    private record Acc(int emp, int ou, String account, int asset, long base, long bonus, long other, long ndfl, long contrib, long injury,
                       long advance, boolean gph) {
    }

    private final Map<Long, List<Acc>> book = new TreeMap<>(); // юрлицо × месяц

    @Override
    public void check(GenContext ctx, CheckReport report) {
        report.expectNone("зарплата: к выплате = начислено − НДФЛ − аванс по каждому сотруднику и месяцу, аванс не отрицателен",
                payouts.violations(), "сотрудников × месяцев " + payouts.months());
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        this.ctx = ctx;
        j = ctx.get(Journal.KEY);
        staff = ctx.get(Staff.KEY);
        flows = ctx.get(Flows.KEY);
        taxes = new Taxes();
        err = ctx.stream("planted.payroll");
        courierDays = ctx.get(OpsModule.COURIER_DAYS);
        load();
        TableSink ts = ctx.streamSink("timesheets");
        pl = ctx.streamSink("payroll_lines");
        Map<Integer, Map<Integer, long[]>> gphActs = gph();
        for (Staff.Emp e : staff.all) {
            if (e.gph) gphLines(e, gphActs.getOrDefault(e.id, Map.of()));
            else employee(e, ts);
        }
        ts.close();
        pl.close();
        absences();
        post();
        trips();
        ctx.put(Taxes.KEY, taxes);
        ctx.log("зарплата: строк начислений " + (nextLine - 1));
    }

    // ---------------------------------------------------------------- входы

    private void load() throws IOException {
        if (HldInputs.hasSup(ctx.config())) {
            Tsv.Reader s = HldInputs.open(ctx.config(), "sup_shifts");
            int sid = s.col("id"), sa = s.col("agent_id"), as = s.col("actual_start"), ae = s.col("actual_end"), br = s.col("break_min"),
                    st = s.col("status"), ps = s.col("planned_start");
            s.each(r -> {
                String status = r.get(st);
                if (status.equals("planned")) return;
                long start = r.isNull(as) ? r.getLong(ps) : r.getLong(as);
                long end = r.isNull(ae) ? start : r.getLong(ae);
                agentShifts.computeIfAbsent(r.getLong(sa), k -> new ArrayList<>()).add(new long[]{r.getLong(sid), start, end,
                        r.getLongOr(br, 0), status.equals("worked") ? 1 : 0});
            });
        }
        Tsv.Reader o = HldInputs.open(ctx.config(), "net_oncall_shifts");
        int oid = o.col("id"), oe = o.col("engineer_id"), os = o.col("starts_at"), oen = o.col("ends_at");
        o.each(r -> oncall.computeIfAbsent(r.getLong(oe), k -> new ArrayList<>()).add(new long[]{r.getLong(oid), r.getLong(os), r.getLong(oen)}));
    }

    // ---------------------------------------------------------------- сотрудник в штате

    private boolean holiday(LocalDate d) {
        return ctx.calendar().isHoliday(d);
    }

    private boolean working(LocalDate d) {
        return ctx.calendar().isWorking(d);
    }

    private int normDays(YearMonth ym) {
        int n = 0;
        for (LocalDate d = ym.atDay(1); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) if (working(d)) n++;
        return n;
    }

    /** Ночные часы смены (22:00–06:00 местного времени). */
    private static double nightHours(long start, long end, ZoneId zone) {
        double night = 0;
        for (long t = start; t < end; t += 900) {
            int h = java.time.Instant.ofEpochSecond(t).atZone(zone).getHour();
            if (h >= 22 || h < 6) night += 0.25;
        }
        return night;
    }

    /** Источник дня курьера — отправления «Кременъ» без ключа: их много, по одному — в {@code courier_deliveries}. */
    private static final Src COURIER_DAY = Src.table("sto-data-v1", "shipments");

    private void employee(Staff.Emp e, TableSink ts) throws IOException {
        SourceRefs sources = SourceRefs.of(ctx);
        LocalDate from = e.hired.isBefore(WINDOW) ? WINDOW : e.hired, to = e.left == null || e.left.isAfter(NOW) ? NOW : e.left;
        if (to.isBefore(from)) return;
        Staff.Unit unit = staff.unit(e.hist.getFirst().unit);
        ZoneId zone = unit.city() == Group.NOVOSIBIRSK ? ZoneId.of("Asia/Novosibirsk") : Journal.MSK;
        Map<LocalDate, double[]> shiftDays = new HashMap<>(); // день → часы, ночные, источник
        Map<LocalDate, Src> shiftSrc = new HashMap<>();
        Map<LocalDate, Boolean> noShow = new HashMap<>();
        if ("agent".equals(e.role)) {
            List<long[]> sh = e.source != null ? agentShifts.getOrDefault(e.srcId, List.of()) : synthShifts(e, from, to);
            for (long[] s : sh) {
                LocalDate d = Journal.date(s[1]);
                if (s[4] == 0) {
                    noShow.put(d, true);
                    continue;
                }
                double hours = Math.max(0, (s[2] - s[1]) / 3600.0 - s[3] / 60.0);
                double[] v = shiftDays.computeIfAbsent(d, k -> new double[2]);
                v[0] += hours;
                v[1] += nightHours(s[1], s[2], zone);
                if (e.source != null) shiftSrc.put(d, Src.of("sup-data-v1", "shifts", s[0]));
            }
        }
        Map<LocalDate, double[]> oc = new HashMap<>();
        Map<LocalDate, Src> ocSrc = new HashMap<>();
        if (e.source != null && e.source.code().equals("net")) {
            for (long[] s : oncall.getOrDefault(e.srcId, List.of())) {
                for (long t = s[1]; t < s[2]; t += 3600) {
                    LocalDate d = Journal.date(t);
                    oc.computeIfAbsent(d, k -> new double[1])[0] += 1;
                    ocSrc.putIfAbsent(d, Src.of("net-data-v1", "oncall_shifts", s[0]));
                }
            }
        }
        Rng r = ctx.stream("payroll.days").at(e.id);
        // по месяцам
        long ytdYear = 0, ytdIncome = 0, ytdContrib = 0;
        long earnings12 = 0;
        double vacUsed = 0, vacAccrued = from.equals(e.hired) ? 0 : 14;
        Map<Integer, long[]> carry = new HashMap<>();
        for (YearMonth ym = YearMonth.from(from); !ym.isAfter(YearMonth.from(to)); ym = ym.plusMonths(1)) {
            if (ym.getYear() != ytdYear) {
                ytdYear = ym.getYear();
                ytdIncome = 0;
                ytdContrib = 0;
            }
            int m = Journal.month(ym.atDay(1));
            int norm = normDays(ym);
            Staff.Hist h = e.histOn(ym.atEndOfMonth().isAfter(to) ? to : ym.atEndOfMonth());
            if (h == null) h = e.hist.getLast();
            int workedDays = 0;
            double hours = 0, night = 0, hol = 0, onc = 0;
            long deliveries = 0;
            int vacDays = 0, sickPaidDays = 0;
            for (LocalDate d = ym.atDay(1); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) {
                if (d.isBefore(from) || d.isAfter(to)) continue;
                Staff.Absence a = e.absenceOn(d);
                String code = null;
                double hh = 0, nh = 0, oh = oc.containsKey(d) ? oc.get(d)[0] : 0;
                Src src = ocSrc.get(d);
                if (a != null) {
                    code = switch (a.kind) {
                        case "vacation" -> "ОТ";
                        case "sick" -> "Б";
                        case "business_trip" -> "К";
                        default -> "ДО";
                    };
                    if (a.kind.equals("vacation") && a.from.equals(d)) vacDays += (int) (a.to.toEpochDay() - a.from.toEpochDay() + 1);
                    if (a.kind.equals("sick") && d.toEpochDay() - a.from.toEpochDay() < 3) sickPaidDays++;
                    if (a.kind.equals("business_trip") && working(d)) {
                        workedDays++;
                        hh = 8;
                    }
                } else if ("agent".equals(e.role)) {
                    double[] v = shiftDays.get(d);
                    if (v != null) {
                        hh = v[0];
                        nh = v[1];
                        code = holiday(d) ? "РВ" : nh >= hh / 2 ? "Н" : "Я";
                        src = shiftSrc.get(d);
                    } else if (noShow.containsKey(d)) {
                        code = "НН";
                    }
                } else if ("courier".equals(e.role)) {
                    long[] c = courierDays.get((long) e.id * 10_000 + Journal.dayIndex(d));
                    if (c != null) {
                        deliveries += c[0];
                        hh = 10;
                        code = holiday(d) ? "РВ" : "Я";
                        src = COURIER_DAY; // отправления дня — в courier_deliveries
                    }
                } else if (h.schedule.equals("2x2")) {
                    if ((Journal.dayIndex(d) + e.shiftPhase) % 4 < 2) {
                        hh = 11;
                        code = holiday(d) ? "РВ" : "Я";
                    }
                } else if (working(d)) {
                    hh = 8 * h.fte;
                    code = "Я";
                    workedDays++;
                } else if (oh > 0) {
                    code = null;
                }
                if (code != null && !code.equals("Я") && !code.equals("Н") && !code.equals("РВ") && !code.equals("К")) hh = 0;
                if (code == null && oh > 0) code = "Я";
                if (code == null) continue;
                if (code.equals("РВ")) hol += hh;
                if (!code.equals("ОТ") && !code.equals("Б") && !code.equals("ДО") && !code.equals("НН")) {
                    hours += hh;
                    night += nh;
                }
                onc += oh;
                ts.add(e.id, d, code, BigDecimal.valueOf(Math.round(hh * 10) / 10.0), BigDecimal.valueOf(Math.round(nh * 10) / 10.0),
                        BigDecimal.valueOf(oh), src == null ? null : src.dataset(), src == null ? null : src.table(),
                        src == null ? null : src.key());
                sources.add("timesheets", src, src == COURIER_DAY);
            }
            // начисления
            List<Object[]> lines = new ArrayList<>();
            long base;
            String baseKind;
            double qty;
            long rate;
            if (h.piece > 0) {
                base = deliveries * h.piece;
                baseKind = "piece";
                qty = deliveries;
                rate = h.piece;
            } else if (h.hourly > 0) {
                base = Math.round(hours * h.hourly);
                baseKind = "hourly";
                qty = hours;
                rate = h.hourly;
            } else {
                base = norm == 0 ? 0 : Math.round(h.salary * h.fte * workedDays / (double) norm);
                baseKind = "salary";
                qty = workedDays;
                rate = h.salary;
            }
            // заложенное: ошибка начисления — исправлена в следующем месяце (часть — нет)
            double u = err.unit(e.id * 100L + m);
            int errKind = u < 0.0015 ? 1 : u < 0.003 ? 2 : u < 0.0045 ? 3 : 0;
            long[] fix = carry.remove(m);
            if (errKind == 1) {
                long over = base / 10;
                base += over;
                if (err.unit(e.id * 100L + m + 50) < 0.7) carry.put(m + 1, new long[]{-over, m});
                ctx.planted().add("payroll_error", e.id * 100L + m);
            }
            lines.add(line(baseKind, rate, qty, base, null));
            long hourlyEq = h.hourly > 0 ? h.hourly : Math.round(h.salary / 165.0);
            long nightPay = Math.round(night * hourlyEq * 0.2);
            if (errKind == 2 && nightPay > 0) {
                if (err.unit(e.id * 100L + m + 50) < 0.7) carry.put(m + 1, new long[]{nightPay, m});
                nightPay = 0;
                ctx.planted().add("payroll_error", e.id * 100L + m);
            }
            if (nightPay > 0) lines.add(line("night", hourlyEq, night, nightPay, null));
            long holPay = Math.round(hol * hourlyEq);
            if (holPay > 0) lines.add(line("holiday", hourlyEq, hol, holPay, null));
            long oncPay = Math.round(onc * hourlyEq * 0.25);
            if (oncPay > 0) lines.add(line("oncall", hourlyEq, onc, oncPay, null));
            long bonus = 0;
            String cat = staff.position(h.position).category();
            if (cat.equals("worker") || cat.equals("courier") || cat.equals("operator")) {
                bonus = base / 10;
                if (bonus > 0) lines.add(line("bonus_month", 10, 0, bonus, null));
            } else if (ym.getMonthValue() % 3 == 1 && !ym.equals(YearMonth.from(from))) {
                bonus = h.salary / 4;
                lines.add(line("bonus_quarter", 25, 0, bonus, null));
            }
            if (ym.getMonthValue() == 3 && (cat.equals("management") || cat.equals("engineer")) && e.hired.isBefore(ym.atDay(1).minusMonths(6))) {
                long y = h.salary;
                bonus += y;
                lines.add(line("bonus_year", 100, 0, y, null));
            }
            long months = Math.max(1, Math.min(12, YearMonth.from(e.hired).until(ym, java.time.temporal.ChronoUnit.MONTHS)));
            long avgDaily = earnings12 > 0 ? Math.round(earnings12 / (Math.min(12.0, months) * 29.3))
                    : Math.round(Math.max(h.salary, hourlyEq * 165) / 29.3);
            long other = 0;
            if (vacDays > 0) {
                long v = avgDaily * vacDays;
                lines.add(line("vacation_pay", avgDaily, vacDays, v, null));
                other += v;
                vacUsed += vacDays;
            }
            if (sickPaidDays > 0) {
                long v = avgDaily * sickPaidDays;
                lines.add(line("sick_pay", avgDaily, sickPaidDays, v, null));
                other += v;
            }
            vacAccrued += 28.0 / 12;
            if (e.left != null && YearMonth.from(e.left).equals(ym) && !e.left.isAfter(NOW)) {
                double rest = Math.max(0, vacAccrued - vacUsed);
                long v = Math.round(avgDaily * rest);
                if (v > 0) lines.add(line("termination_pay", avgDaily, rest, v, null));
                other += v;
            }
            if (fix != null) {
                lines.add(line(fix[0] < 0 ? baseKind : "night", null, 0, fix[0], Journal.ym((int) fix[1]).atDay(1)));
                if (fix[0] < 0) base += fix[0];
                else other += fix[0];
            }
            long gross = base + nightPay + holPay + oncPay + bonus + other;
            earnings12 = Math.round(earnings12 * 11 / 12.0) + base + nightPay + holPay + oncPay + bonus;
            long ndfl = Taxes.ndfl(ytdIncome, gross);
            if (errKind == 3 && ytdIncome > 2_400_000_00L) {
                long wrong = Taxes.ndflNonCumulative(gross);
                if (wrong != ndfl) {
                    if (err.unit(e.id * 100L + m + 50) < 0.7) carry.put(m + 1, new long[]{0, m});
                    ndfl = wrong;
                    ctx.planted().add("payroll_error", e.id * 100L + m);
                }
            }
            Group.Entity ent = Group.get(e.entity);
            long contrib = Taxes.contributions(ent.it(), ym.getYear(), ytdContrib, gross);
            boolean risky = e.entity == Group.DELIVERY || "picker".equals(e.role);
            long injury = Math.round(gross * (risky ? 0.004 : 0.002));
            ytdIncome += gross;
            ytdContrib += gross;
            lines.add(line("ndfl", 13, 0, ndfl, null, ytdIncome));
            lines.add(line("contributions", ent.it() ? 15 : 30, 0, contrib, null, ytdContrib));
            lines.add(line("injury", risky ? 0.4 : 0.2, 0, injury, null));
            long advance = Payouts.advance(base, nightPay, !ym.atDay(20).isAfter(to));
            if (advance > 0) lines.add(line("advance", null, 0, advance, null));
            lines.add(line("payout", null, 0, gross - ndfl - advance, null));
            for (Object[] l : lines) {
                l[0] = nextLine++;
                l[1] = e.id;
                l[2] = ym.atDay(1);
                pl.add(l);
                payouts.add(l);
            }
            int m2 = m;
            taxes.ndfl[e.entity][m2] += ndfl;
            taxes.gross[e.entity][m2] += gross;
            taxes.contrib[e.entity][m2] += contrib;
            taxes.injury[e.entity][m2] += injury;
            int ou = h.unit;
            book.computeIfAbsent((long) e.entity * 100 + m, k -> new ArrayList<>()).add(new Acc(e.id, ou, costAccount(e.entity, staff.unit(ou)), 0,
                    gross - bonus - other, bonus, other, ndfl, contrib, injury, advance, false));
        }
        // заложенное: «мёртвая душа» — уволенному начислили ещё месяц, табеля нет
        if (e.left != null && e.left.isBefore(NOW.minusMonths(1)) && err.unit(9_000_000L + e.id) < 0.004) {
            YearMonth ym = YearMonth.from(e.left).plusMonths(1);
            int m = Journal.month(ym.atDay(1));
            Staff.Hist h = e.hist.getLast();
            long gross = h.salary > 0 ? h.salary : h.hourly * 160;
            long ndfl = gross * 13 / 100;
            long contrib = Taxes.contributions(Group.get(e.entity).it(), ym.getYear(), 0, gross);
            Object[][] ls = {line("salary", gross, 0, gross, null), line("ndfl", 13, 0, ndfl, null), line("contributions", 30, 0, contrib, null),
                    line("payout", null, 0, gross - ndfl, null)};
            for (Object[] l : ls) {
                l[0] = nextLine++;
                l[1] = e.id;
                l[2] = ym.atDay(1);
                pl.add(l);
                payouts.add(l);
            }
            taxes.ndfl[e.entity][m] += ndfl;
            taxes.contrib[e.entity][m] += contrib;
            int ou = e.hist.getLast().unit;
            book.computeIfAbsent((long) e.entity * 100 + m, k -> new ArrayList<>()).add(new Acc(e.id, ou, costAccount(e.entity, staff.unit(ou)), 0,
                    gross, 0, 0, ndfl, contrib, 0, 0, false));
            ctx.planted().add("ghost_employee", e.id);
        }
    }

    /** Смены оператора без входа «Фенсалира» (режим разработки): 2/2 по 12 часов. */
    private List<long[]> synthShifts(Staff.Emp e, LocalDate from, LocalDate to) {
        List<long[]> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if ((Journal.dayIndex(d) + e.shiftPhase) % 4 >= 2) continue;
            long s = Journal.at(d, e.shiftPhase % 2 == 0 ? 8 : 20, 0);
            out.add(new long[]{0, s, s + 12 * 3600, 60, 1});
        }
        return out;
    }

    static Object[] line(String kind, Number rate, double qty, long amount, LocalDate corrects) {
        return line(kind, rate, qty, amount, corrects, null);
    }

    static Object[] line(String kind, Number rate, double qty, long amount, LocalDate corrects, Long ytd) {
        BigDecimal r = rate == null ? null : rate instanceof Long l ? BigDecimal.valueOf(l, 2) : BigDecimal.valueOf(rate.doubleValue());
        return new Object[]{null, null, null, kind, null, r, qty == 0 ? null : BigDecimal.valueOf(Math.round(qty * 100) / 100.0), amount, ytd,
                corrects};
    }

    static String costAccount(int entity, Staff.Unit u) {
        return switch (entity) {
            case Group.KREMEN, Group.DELIVERY, Group.ODIN, Group.NINE -> "44.01";
            case Group.HVERGELMIR, Group.PROD -> "20.01";
            case Group.FENSALIR -> u.kind().equals("contact_site") ? "20.01" : "26";
            case Group.VIGRID -> u.code().equals("dev") || u.code().equals("mod") ? "20.01" : "26";
            default -> "26";
        };
    }

    // ---------------------------------------------------------------- ГПХ

    /** Акты ГПХ: группа кино — по блокам съёмок, судьи — по матчам; исполнитель → месяц → [вознаграждение, объект НМА]. */
    private Map<Integer, Map<Integer, long[]>> gph() throws IOException {
        Map<Integer, Map<Integer, long[]>> out = new HashMap<>();
        Assets as = ctx.get(Assets.KEY);
        Map<Long, long[]> blocks = new TreeMap<>();
        Tsv.Reader b = HldInputs.open(ctx.config(), "mov_shoot_blocks");
        int bid = b.col("id"), bo = b.col("original_id"), be = b.col("ends_on"), bd = b.col("shoot_days");
        b.each(r -> blocks.put(r.getLong(bid), new long[]{r.getLong(bo), r.getDate(be).toEpochDay(), r.getLong(bd)}));
        Map<Long, List<Staff.Emp>> crewByOriginal = new HashMap<>();
        Tsv.Reader c = HldInputs.open(ctx.config(), "mov_crew");
        int cid = c.col("id"), co = c.col("original_id"), crole = c.col("role");
        Map<Long, String> role = new HashMap<>();
        c.each(r -> {
            Staff.Emp e = staff.crew.get(r.getLong(cid));
            if (e == null) return;
            crewByOriginal.computeIfAbsent(r.getLong(co), k -> new ArrayList<>()).add(e);
            role.put(r.getLong(cid), r.get(crole));
        });
        for (long[] blk : blocks.values()) {
            LocalDate end = LocalDate.ofEpochDay(blk[1]);
            if (end.isBefore(WINDOW) || end.isAfter(NOW)) continue;
            Assets.Film f = as.films.get((int) blk[0]);
            for (Staff.Emp e : crewByOriginal.getOrDefault(blk[0], List.of())) {
                long day = switch (role.get(e.srcId)) {
                    case "lead_actor" -> 150_000_00L;
                    case "director" -> 100_000_00L;
                    case "actor", "producer", "cinematographer" -> 50_000_00L;
                    case "crew" -> 12_000_00L;
                    default -> 18_000_00L;
                };
                long[] v = out.computeIfAbsent(e.id, k -> new HashMap<>()).computeIfAbsent(Journal.month(end), k -> new long[2]);
                v[0] += day * blk[2];
                v[1] = f == null ? 0 : f.asset;
            }
        }
        Tsv.Reader m = HldInputs.open(ctx.config(), "spt_matches");
        int mref = m.col("referee_id"), mst = m.col("started_at"), mstatus = m.col("status");
        m.each(r -> {
            if (r.isNull(mref) || r.isNull(mst)) return;
            long t = r.getLong(mst);
            if (t >= NOW_AT || t < Journal.at(WINDOW, 0, 0)) return;
            Staff.Emp e = staff.referee.get(r.getLong(mref));
            if (e == null) return;
            out.computeIfAbsent(e.id, k -> new HashMap<>()).computeIfAbsent(Journal.month(Journal.date(t)), k -> new long[2])[0] += 50_000_00L;
            if (r.get(mstatus).isEmpty()) return;
        });
        return out;
    }

    private void gphLines(Staff.Emp e, Map<Integer, long[]> acts) throws IOException {
        long ytd = 0, ytdC = 0;
        int year = 0;
        for (Map.Entry<Integer, long[]> a : new TreeMap<>(acts).entrySet()) {
            int m = a.getKey();
            LocalDate month = Journal.ym(m).atDay(1);
            if (month.getYear() != year) {
                year = month.getYear();
                ytd = 0;
                ytdC = 0;
            }
            long gross = a.getValue()[0];
            long ndfl = Taxes.ndfl(ytd, gross);
            long contrib = Taxes.contributions(false, year, ytdC, gross);
            ytd += gross;
            ytdC += gross;
            Object[][] ls = {line("gph", null, 0, gross, null), line("ndfl", 13, 0, ndfl, null, ytd), line("contributions", 30, 0, contrib, null, ytdC),
                    line("payout", null, 0, gross - ndfl, null)};
            for (Object[] l : ls) {
                l[0] = nextLine++;
                l[1] = e.id;
                l[2] = month;
                pl.add(l);
                payouts.add(l);
            }
            taxes.ndfl[e.entity][m] += ndfl;
            taxes.gross[e.entity][m] += gross;
            taxes.contrib[e.entity][m] += contrib;
            String acc = e.entity == Group.PROD ? "08.05" : "44.01";
            book.computeIfAbsent((long) e.entity * 100 + m, k -> new ArrayList<>()).add(new Acc(e.id, e.hist.getFirst().unit, acc,
                    (int) a.getValue()[1], gross, 0, 0, ndfl, contrib, 0, 0, true));
        }
    }

    // ---------------------------------------------------------------- отсутствия

    private void absences() throws IOException {
        List<Object[]> rows = new ArrayList<>();
        for (Staff.Emp e : staff.all) {
            Staff.Hist h0 = e.hist.getFirst();
            long avg = Math.round(Math.max(h0.salary, h0.hourly * 165) / 29.3);
            for (Staff.Absence a : e.absences) {
                long days = a.to.toEpochDay() - a.from.toEpochDay() + 1;
                Long avgDaily = null, paid = null;
                if (a.kind.equals("vacation")) {
                    avgDaily = avg;
                    paid = a.from.isAfter(NOW) ? null : avg * days;
                } else if (a.kind.equals("sick")) {
                    avgDaily = avg;
                    paid = avg * Math.min(3, days);
                } else if (a.kind.equals("business_trip")) {
                    paid = days * 700_00L;
                }
                rows.add(new Object[]{a, e, days, avgDaily, paid});
            }
        }
        rows.sort((x, y) -> {
            int c = ((Staff.Absence) x[0]).from.compareTo(((Staff.Absence) y[0]).from);
            return c != 0 ? c : Integer.compare(((Staff.Emp) x[1]).id, ((Staff.Emp) y[1]).id);
        });
        TableSink t = ctx.sink("absences");
        int id = 1;
        for (Object[] x : rows) {
            Staff.Absence a = (Staff.Absence) x[0];
            Staff.Emp e = (Staff.Emp) x[1];
            a.id = id++;
            a.avgDaily = x[3] == null ? 0 : (Long) x[3];
            a.paid = x[4] == null ? 0 : (Long) x[4];
            t.add(a.id, e.id, a.kind, a.from, a.to, (short) (long) (Long) x[2], x[3], x[4], a.scheduled, a.flight);
            if (a.flight != null) SourceRefs.of(ctx).add("absences.flight_id", Src.of("air-data-v1", "flights", a.flight), false);
        }
        t.close();
    }

    // ---------------------------------------------------------------- проводки

    private LocalDate workdayBefore(LocalDate d) {
        while (!working(d)) d = d.minusDays(1);
        return d;
    }

    private void post() throws IOException {
        for (Map.Entry<Long, List<Acc>> e : book.entrySet()) {
            int ent = (int) (e.getKey() / 100), m = (int) (e.getKey() % 100);
            YearMonth ym = Journal.ym(m);
            LocalDate end = ym.atEndOfMonth();
            List<Acc> list = e.getValue();
            Staff.Emp author = staff.who(Group.FENSALIR, "payroll", end, ent);
            long postedAt = Journal.at(workdayAfter(end, 3), 16, 0);
            long capped = ctx.get(io.hammerhall.data.hld.close.Periods.KEY).cap(ent, end, postedAt);
            Doc d = j.doc(ent, "payroll", end, Journal.at(end, 20, 0)).user(author.id).posted(capped).created(capped - 3600)
                    .comment("Начисление зарплаты за " + ym);
            Map<String, List<Acc>> byCost = new TreeMap<>();
            for (Acc a : list) byCost.computeIfAbsent(a.account() + "|" + a.ou() + "|" + a.asset() + "|" + a.gph(), k -> new ArrayList<>()).add(a);
            long total = 0;
            for (Map.Entry<String, List<Acc>> c : byCost.entrySet()) {
                String[] k = c.getKey().split("\\|");
                boolean gph = Boolean.parseBoolean(k[3]);
                for (int part = 0; part < 3; part++) {
                    long sum = 0;
                    for (Acc a : c.getValue()) sum += part == 0 ? a.base() : part == 1 ? a.bonus() : a.other();
                    if (sum == 0) continue;
                    int item = gph ? e05 : part == 0 ? e01 : part == 1 ? e02 : e03;
                    d.dr(k[0], sum).ou(Integer.parseInt(k[1])).asset(Integer.parseInt(k[2])).item(item);
                    for (Acc a : c.getValue()) {
                        long v = part == 0 ? a.base() : part == 1 ? a.bonus() : a.other();
                        if (v != 0) d.cr(gph ? "76.10" : "70", v).emp(a.emp()).item(item);
                    }
                    d.next();
                    total += sum;
                }
                long con = 0, inj = 0;
                for (Acc a : c.getValue()) {
                    con += a.contrib();
                    inj += a.injury();
                }
                d.dr(k[0], con + inj).ou(Integer.parseInt(k[1])).asset(Integer.parseInt(k[2])).item(e04);
                d.cr("69.30", con).item(e04);
                d.cr("69.01", inj).item(e04);
                d.next();
            }
            long ndfl = 0;
            for (Acc a : list) {
                if (a.ndfl() != 0) d.dr(a.gph() ? "76.10" : "70", a.ndfl()).emp(a.emp()).item(c13);
                ndfl += a.ndfl();
            }
            d.cr("68.01", ndfl).item(c13);
            d.amount(total);
            if (capped < NOW_AT - 60) j.post(d);
            // аванс 20-го и расчёт 5-го следующего месяца
            payout(ent, workdayBefore(ym.atDay(20)), list, true, ym);
            payout(ent, workdayBefore(ym.plusMonths(1).atDay(5)), list, false, ym);
        }
    }

    private LocalDate workdayAfter(LocalDate d, int n) {
        LocalDate x = d;
        while (n > 0) {
            x = x.plusDays(1);
            if (working(x)) n--;
        }
        return x;
    }

    private void payout(int ent, LocalDate pay, List<Acc> list, boolean advance, YearMonth ym) throws IOException {
        long t = Journal.at(pay, 14, 0);
        if (t >= NOW_AT) return;
        Doc d = j.doc(ent, "payroll_payment", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, ent).id)
                .comment((advance ? "Аванс за " : "Зарплата за ") + ym + " — реестр на карты");
        long sum = 0;
        for (Acc a : list) {
            long v = advance ? a.advance() : a.base() + a.bonus() + a.other() - a.ndfl() - a.advance();
            if (v == 0) continue;
            d.dr(a.gph() ? "76.10" : "70", v).emp(a.emp()).item(c13);
            sum += v;
        }
        if (sum == 0) return;
        d.cr(Group.get(ent).cash(), sum).item(c13);
        d.amount(sum);
        long temp = j.post(d);
        flows.stmt(ent, pay, t, false, sum, 0, (advance ? "Аванс" : "Заработная плата") + " за " + ym + " по реестру", temp).payer = "Зарплатный реестр";
    }

    /** Командировки: аванс подотчётному и авансовый отчёт (суточные 700 ₽, гостиница 3 500 ₽ за ночь, билеты). */
    private void trips() throws IOException {
        int e18 = Items.id("E18");
        for (Staff.Emp e : staff.all) {
            for (Staff.Absence a : e.absences) {
                if (!a.kind.equals("business_trip") || a.to.isAfter(NOW)) continue;
                long days = a.to.toEpochDay() - a.from.toEpochDay() + 1;
                long sum = days * 700_00L + (days - 1) * 3_500_00L + (a.flight != null ? 2 * 9_000_00L : 2 * 3_000_00L);
                Staff.Hist h = e.histOn(a.from);
                if (h == null) continue;
                LocalDate pay = a.from.minusDays(2);
                if (pay.isBefore(Journal.DAY0)) pay = Journal.DAY0;
                Doc adv = j.doc(e.entity, "payment_out", pay, Journal.at(pay, 12, 0)).user(staff.who(Group.FENSALIR, "treasury", pay, e.id).id)
                        .amount(sum).comment("Аванс на командировку");
                adv.dr("71", sum).emp(e.id).item(e18);
                adv.cr(Group.get(e.entity).cash(), sum).item(e18);
                long temp = j.post(adv);
                flows.stmt(e.entity, pay, Journal.at(pay, 12, 0), false, sum, 0, "Под отчёт на командировку: " + e.name, temp).payer = e.name;
                LocalDate rep = a.to.plusDays(3);
                if (Journal.at(rep, 15, 0) >= NOW_AT) continue;
                Doc r = j.doc(e.entity, "advance_report", rep, Journal.at(rep, 15, 0)).user(staff.who(Group.FENSALIR, "accountant", rep, e.id).id)
                        .amount(sum).comment("Авансовый отчёт по командировке " + a.from + " — " + a.to);
                r.dr(costAccount(e.entity, staff.unit(h.unit)), sum).ou(h.unit).item(e18).emp(e.id);
                r.cr("71", sum).emp(e.id).item(e18);
                j.post(r);
            }
        }
    }
}
