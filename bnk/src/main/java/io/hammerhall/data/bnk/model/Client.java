package io.hammerhall.data.bnk.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Клиент-человек одного банка. Заполняет модуль {@code people}; дальше — только чтение. Связи с другими наборами — по
 * деловым ключам: человек «Кременъ» ({@link #stoCustomerId}), зритель Movie ({@link #movUserId}), первый пассажир брони
 * авиа ({@link #airBookRef}); явной таблицы «кто есть кто» в выпуске нет.
 */
public final class Client {
    public long id;
    public int bankId;
    public String lastName;
    public String firstName;
    /** Отчество — у клиентов «Драупнира»; у иностранных — {@code null}. */
    public String middleName;
    /** {@code m} / {@code f}. */
    public String sex;
    public LocalDate birthDate;
    /** Город «Мира» ({@code cities.id} wld-data-v1). */
    public long cityId;
    /** Пояс города — для времени суток операций. */
    public String zone;
    /** Откуда пришёл: {@code office}, {@code app}, {@code web}, {@code partner}, {@code salary_project}. */
    public String channel;
    public LocalDate joined;
    /** Ушёл (все счета закрыты) — или {@code null}. */
    public LocalDate left;
    /** {@code primary} — зарплатный, основной банк; {@code secondary} — «для покупок». */
    public String role;
    /** Работодатель ({@code organizations.id}) или 0 — без зарплаты в этом банке. */
    public long employerId;
    /** Зарплата в месяц «на руки», в сотых валюты банка (0 — нет). */
    public long salary;
    /** Активность 0…1: сколько операций в месяц относительно среднего. */
    public double activity;
    /** Откуда человек: {@code store}, {@code movie}, {@code air}, {@code own}. */
    public String origin;
    public long stoCustomerId;
    public long movUserId;
    public String airBookRef;
    /** Платежи связанных наборов (по времени): их исполняет поведение {@code linked}. */
    public final List<Linked> linked = new ArrayList<>();

    public boolean activeOn(LocalDate d) {
        return !d.isBefore(joined) && (left == null || d.isBefore(left));
    }
}
