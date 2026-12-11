package io.hammerhall.data.hld.people;

import io.hammerhall.data.hld.model.Group;

import java.util.List;

/** Должности и типовые отделы юрлиц. */
final class Catalog {
    private Catalog() {
    }

    // код | название | категория | грейд | оплата | от (2025) | до (2025) — у почасовых за час, у сдельных — за доставку
    static final String POSITIONS = """
            ceo|Генеральный директор|management|10|salary|900000|1500000
            cfo|Финансовый директор|management|9|salary|600000|900000
            director|Директор по направлению|management|8|salary|400000|650000
            head|Руководитель отдела|management|7|salary|250000|400000
            chief_accountant|Главный бухгалтер|specialist|7|salary|250000|380000
            accountant|Бухгалтер|specialist|4|salary|80000|130000
            payroll|Расчётчик|specialist|4|salary|85000|125000
            economist|Экономист|specialist|5|salary|110000|170000
            treasurer|Казначей|specialist|5|salary|120000|180000
            lawyer|Юрист|specialist|5|salary|120000|190000
            hr|Специалист по персоналу|specialist|4|salary|80000|120000
            analyst|Аналитик|specialist|5|salary|130000|210000
            manager|Менеджер|specialist|4|salary|90000|150000
            marketer|Маркетолог|specialist|5|salary|110000|180000
            developer|Разработчик|engineer|6|salary|220000|380000
            engineer|Инженер|engineer|6|salary|200000|330000
            senior_engineer|Ведущий инженер|engineer|7|salary|300000|450000
            lead_engineer|Руководитель команды|engineer|8|salary|380000|550000
            storekeeper|Кладовщик|worker|3|hourly|330|420
            picker|Комплектовщик|worker|2|hourly|290|360
            courier|Курьер|courier|2|piece|180|240
            dispatcher|Диспетчер|specialist|3|salary|70000|95000
            operator|Оператор поддержки|operator|3|hourly|330|430
            senior_operator|Старший оператор|operator|4|hourly|400|500
            team_lead|Руководитель группы|operator|5|salary|110000|150000
            qa|Специалист контроля качества|operator|4|salary|85000|115000
            moderator|Модератор|operator|3|salary|70000|95000
            teller|Операционист отделения|specialist|3|salary|65000|90000
            credit_officer|Кредитный специалист|specialist|4|salary|85000|120000
            risk|Риск-менеджер|specialist|6|salary|180000|280000
            compliance|Специалист по комплаенсу|specialist|5|salary|130000|200000
            producer|Продюсер|specialist|7|salary|250000|400000
            auctioneer|Аукционист|specialist|6|salary|180000|260000
            expert|Эксперт отдела|specialist|5|salary|120000|200000
            clerk|Сотрудник по работе с клиентами|specialist|3|salary|70000|100000
            admin|Администратор|specialist|3|salary|65000|90000
            gph|Исполнитель по договору ГПХ|contractor|0|contract|0|0
            """;

    /**
     * Отдел юрлица: код, название, вид, вид ЦФО, родитель (код), средний штат (порождённых), должность рядового,
     * годовая текучесть, роль для учёта.
     */
    record Dept(String code, String name, String kind, String cfo, String parent, int staff, String position, double turnover,
                String role) {
    }

    static List<Dept> depts(int entity) {
        String gen = """
                ceo|Генеральная дирекция|directorate|profit||3|director|0.08|management
                fin|Финансовая дирекция|directorate|cost|ceo|0|head|0.1|finance
                acc|Бухгалтерия|department|cost|fin|2|accountant|0.12|accountant_local
                plan|Планово-экономический отдел|department|cost|fin|2|economist|0.12|economist
                legal|Юридический отдел|department|cost|ceo|2|lawyer|0.1|lawyer
                hr|Отдел персонала|department|cost|ceo|2|hr|0.15|hr
                """;
        String own = switch (entity) {
            case Group.BILSKIRNIR -> """
                    treas|Казначейство группы|department|cost|fin|5|treasurer|0.1|treasury
                    cons|Отдел консолидированной отчётности|department|cost|fin|7|accountant|0.1|consolidation
                    tax|Налоговый отдел|department|cost|fin|5|accountant|0.1|tax
                    strat|Стратегия и развитие|department|cost|ceo|8|analyst|0.15|analyst
                    audit|Внутренний аудит|department|cost|ceo|4|analyst|0.1|analyst
                    it|Информационные технологии|department|cost|ceo|8|developer|0.15|it
                    adm|Административный отдел|department|cost|ceo|5|admin|0.15|admin
                    """;
            case Group.KREMEN -> """
                    com|Коммерческая дирекция|directorate|revenue|ceo|0|director|0.1|commerce
                    cat|Категорийные менеджеры|department|revenue|com|110|manager|0.18|buyer
                    mp|Маркетплейс: работа с продавцами|department|revenue|com|60|manager|0.2|manager
                    mkt|Маркетинг|department|cost|com|55|marketer|0.2|marketer
                    ops|Операционная дирекция|directorate|cost|ceo|4|director|0.1|ops
                    log|Логистика и планирование|department|cost|ops|30|analyst|0.15|analyst
                    cs|Клиентский сервис|department|cost|ops|45|clerk|0.3|clerk
                    it|Продукт и разработка|department|cost|ceo|60|developer|0.15|it
                    """;
            case Group.DELIVERY -> """
                    disp|Диспетчерская|department|cost|ceo|25|dispatcher|0.35|dispatcher
                    """;
            case Group.DRAUPNIR -> """
                    ret|Розничный бизнес|directorate|revenue|ceo|4|director|0.1|retail
                    cred|Кредитование|department|revenue|ret|80|credit_officer|0.2|credit
                    br|Сеть отделений|department|revenue|ret|0|head|0.1|branches
                    risk|Риски|department|cost|ceo|60|risk|0.12|risk
                    comp|Комплаенс и финансовый мониторинг|department|cost|ceo|40|compliance|0.12|compliance
                    treas|Казначейство|department|cost|fin|20|treasurer|0.1|treasury
                    ops|Операционный департамент|department|cost|ceo|95|clerk|0.2|ops
                    it|ИТ банка|department|cost|ceo|140|developer|0.15|it
                    """;
            case Group.SVART -> """
                    cont|Контент и права|department|revenue|ceo|50|manager|0.15|content
                    mkt|Маркетинг|department|cost|ceo|40|marketer|0.2|marketer
                    prod|Продукт и разработка|department|cost|ceo|70|developer|0.15|it
                    an|Аналитика|department|cost|ceo|20|analyst|0.15|analyst
                    """;
            case Group.PROD -> """
                    studio|Студия и производство|studio|investment|ceo|22|producer|0.1|producer
                    """;
            case Group.VIGRID -> """
                    dev|Разработка игры|department|cost|ceo|100|developer|0.15|it
                    live|Живые операции|department|revenue|ceo|20|manager|0.18|live
                    mod|Модерация|department|cost|live|0|moderator|0.35|moderator
                    mkt|Маркетинг|department|cost|ceo|15|marketer|0.2|marketer
                    """;
            case Group.ODIN -> "";
            case Group.NINE -> """
                    comp|Соревнования|department|cost|ceo|20|manager|0.12|competitions
                    tv|Права и трансляции|department|revenue|ceo|10|manager|0.12|media
                    tick|Билеты и болельщики|department|revenue|ceo|25|clerk|0.2|tickets
                    ref|Судейский департамент|department|cost|comp|4|manager|0.1|referees
                    """;
            case Group.HVERGELMIR -> """
                    sales|Продажи и работа с клиентами|department|revenue|ceo|20|manager|0.15|sales
                    noc|Центр управления сетью|department|cost|ceo|40|engineer|0.18|engineer
                    dcops|Эксплуатация ЦОД|department|cost|ceo|35|engineer|0.15|engineer
                    """;
            case Group.GROTTI -> """
                    ops|Операции и расчёты|department|revenue|ceo|30|clerk|0.2|ops
                    aml|Противодействие отмыванию|department|cost|ceo|25|compliance|0.15|compliance
                    it|Разработка биржи|department|cost|ceo|40|developer|0.15|it
                    """;
            case Group.FENSALIR -> """
                    ssc|Общий центр обслуживания|directorate|profit|ceo|4|director|0.1|ssc
                    gacc|Бухгалтерия группы|department|cost|ssc|55|accountant|0.15|accountant
                    pay|Расчёт зарплаты|department|cost|ssc|15|payroll|0.15|payroll
                    ghr|Кадры группы|department|cost|ssc|15|hr|0.15|hr
                    gtr|Казначейство и платежи|department|cost|ssc|10|treasurer|0.12|treasury
                    sup|Центр поддержки|directorate|revenue|ssc|0|head|0.1|support
                    """;
            default -> "";
        };
        List<Dept> out = new java.util.ArrayList<>();
        for (String l : (gen + own).strip().split("\n")) {
            if (l.isBlank()) continue;
            String[] p = l.strip().split("\\|", -1);
            out.add(new Dept(p[0], p[1], p[2], p[3], p[4], Integer.parseInt(p[5]), p[6], Double.parseDouble(p[7]), p[8]));
        }
        if (entity == Group.ODIN) {
            // у аукциона штат — из выпуска как есть; генеральная дирекция и финансы — тоже его люди
            out.replaceAll(d -> new Dept(d.code(), d.name(), d.kind(), d.cfo(), d.parent(), 0, d.position(), d.turnover(), d.role()));
        }
        return out;
    }
}
