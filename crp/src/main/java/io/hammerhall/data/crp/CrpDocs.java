package io.hammerhall.data.crp;

import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** SOURCE.md и LICENSE выпуска {@code crp-data-v1}. */
final class CrpDocs implements Release.Docs {

    @Override
    @SuppressWarnings("unchecked")
    public String sourceMd(Schema schema, Map<String, Object> m) {
        Map<String, Object> period = (Map<String, Object>) m.get("period");
        List<Map<String, Object>> files = (List<Map<String, Object>>) m.get("files");
        StringBuilder sb = new StringBuilder();
        sb.append("# Криптобиржа «Гротти» — набор данных `").append(m.get("version")).append("`\n\n");
        sb.append("Синтетическая криптобиржа: спот по книге заявок (12 пар, 24/7), P2P за рубли (и немного — за доллары и\n")
                .append("евро), рубли напрямую с 01.12.2026, депозиты и выводы монет, хранение, учёт остатков, AML. Всё сгенерировано\n")
                .append("генератором `crp-gen` (MIT): биржа, её пользователи, цены, сети, блоки, адреса и хеши **выдуманы**. У\n")
                .append("монет — настоящие тикеры и названия (BTC, ETH, USDT, LINK, UNI, SHIB, AAVE, MKR), но цены и всё остальное —\n")
                .append("синтетика набора, не история настоящих монет. Банки реквизитов в долларах и евро — выдуманные банки мира\n")
                .append("из `bnk-data-v1`, настоящих банков в наборе нет.\n\n");
        sb.append("**Адреса и хеши — заведомо не настоящие.** Внутри каждого адреса, хеша транзакции и хеша блока — после\n")
                .append("нескольких знаков — слово `hammerhall`, чтобы никто не принял их за настоящие и не отправил туда деньги:\n\n")
                .append("| что | формат |\n|---|---|\n")
                .append("| адрес `bitcoin` | `hh1` + 4 hex + `hammerhall` + 22 hex |\n")
                .append("| адрес `ethereum` | `0x` + 4 hex + `hammerhall` + 26 hex |\n")
                .append("| txid `bitcoin` | 4 hex + `hammerhall` + 50 hex |\n")
                .append("| хеш транзакции `ethereum` | `0x` + 4 hex + `hammerhall` + 50 hex |\n")
                .append("| хеш блока `bitcoin` | `0000` + `hammerhall` + 50 hex |\n\n")
                .append("Буквы `h`, `m`, `r`, `l` не бывают в hex — такой адрес эфира или хеш не примет ни один кошелёк; `l` и `0`\n")
                .append("нет в алфавите base58, а приставки `hh1` нет ни у одного формата биткоина (base58check — `1`, `3`; bech32 —\n")
                .append("`bc1`, `tb1`). Сборка проверяет каждый адрес и хеш выпуска: ни один не проходит проверку настоящих форматов\n")
                .append("(base58check с суммой SHA-256², bech32/bech32m с HRP биткоина, `0x` + 40 hex, 64 hex).\n\n");
        sb.append("Период — **").append(period.get("from")).append(" … ").append(period.get("to"))
                .append("**; «сейчас» выгрузки — **").append(String.valueOf(period.get("now")), 0, 10)
                .append("**: событий после него нет; заявки GTC, сделки P2P, депозиты и выводы, начатые до «сейчас», —\n")
                .append("открыты или в обработке.\n\n");
        sb.append("Профиль — `").append(m.get("profile")).append("` (доля пользователей и интенсивности маркетмейкеров ")
                .append(m.get("scale")).append(" от `full`), seed — `").append(m.get("seed")).append("`, генератор — `")
                .append(m.get("generator")).append("`. Тот же seed и версия генератора дают то же содержимое (sha256\n")
                .append("разжатых TSV — в манифесте). Активы, пары, правила, индекс, блоки — одни во всех профилях.\n\n");

        sb.append("## Формат\n\nTSV, UTF-8, разделитель — табуляция, первая строка — заголовок, NULL — пустое поле, gzip без\n")
                .append("отметки времени. Моменты — секунды Unix (UTC), где важен порядок — ещё миллисекунды (`created_ms`,\n")
                .append("`at_ms`, `seen_ms`); даты — `YYYY-MM-DD`; суммы монет — десятичная строка без хвостовых нулей (шкала\n")
                .append("актива — `assets.scale`: у монет 8 знаков, у SHIB — 2, у рубля — 2); рубли — с двумя знаками; логические —\n")
                .append("`t` / `f`. Схема — `schema-tables.sql` и `schema-constraints.sql`; ER-диаграмма — `schema.mmd`. Загрузка в\n")
                .append("Postgres: `psql -v ON_ERROR_STOP=1 -d БАЗА -f schema-tables.sql -f load-postgres.psql -f schema-constraints.sql`\n")
                .append("из папки выпуска.\n\n");

        sb.append("## Схема\n\n").append(SchemaDot.sourceMd(schema)).append('\n');

        sb.append("## Файлы\n\n| файл | строк | МБ |\n|---|---|---|\n");
        for (Map<String, Object> f : files) {
            long rows = (Long) f.get("rows"), bytes = (Long) f.get("bytes");
            sb.append("| `").append(f.get("name")).append("` | ").append(String.format(Locale.ROOT, "%,d", rows).replace(',', ' '))
                    .append(" | ").append(String.format(Locale.ROOT, "%.1f", bytes / 1e6).replace('.', ',')).append(" |\n");
        }
        StringBuilder missing = new StringBuilder();
        for (Table t : schema.tables()) {
            boolean has = false;
            for (Map<String, Object> f : files) if (t.name().equals(f.get("table"))) has = true;
            if (!has) missing.append(missing.isEmpty() ? "" : ", ").append('`').append(t.name()).append('`');
        }
        if (!missing.isEmpty()) sb.append("\nВ этом прогоне не сгенерированы: ").append(missing).append(".\n");

        sb.append("\n## Связанный мир\n\n");
        sb.append("Набор связан с соседними выпусками этого репозитория **по деловым ключам**, явной таблицы «кто есть кто»\n")
                .append("нет — сопоставление людей и денег — задача:\n\n");
        sb.append("* **Банк «Драупнир»** (`bnk-data-v1`): часть пользователей биржи — его клиенты, тот же человек (имя,\n")
                .append("  пол, дата рождения, город; швы малой долей — «ё» и «е», опечатка в фамилии, другой город, отчество не\n")
                .append("  указано), свой номер на бирже. Их сделки P2P — переводы банка людям вне набора: покупка монеты —\n")
                .append("  исходящий перевод, продажа — входящий; рубли сделки, момент оплаты (`p2p_orders.paid_at` =\n")
                .append("  `transfers.created_at`), маска счёта клиента (`bank_details.account_mask` = `accounts.number_mask`) и\n")
                .append("  сторона вне набора (банк и «Имя Ф.» мерчанта = `external_bank`, `external_name`) — ровно как в банке.\n")
                .append("  Рубли напрямую у клиентов «Драупнира» в этом выпуске нет. Курс USD к рублю — синтетический курс банка\n")
                .append("  (`fx_rates`): рублёвый индекс = доллары × курс дня по Москве. Реквизиты в долларах и евро — в банках\n")
                .append("  мира банка (`banks.name`, валюта — `banks.currency`); рублёвый эквивалент сделок P2P в долларах и евро —\n")
                .append("  по курсам USD и EUR банка (`fx_rates`) дня создания по Москве.\n");
        sb.append("* **«Мир»** (`wld-data-v1`): города пользователей и узлов биржи — `cities.id`.\n\n");

        sb.append("## Правила торгов и денег\n\n");
        sb.append("Одни для генератора, его самопроверки и задач; сборка пересчитывает их своим кодом по готовым таблицам и\n")
                .append("падает при расхождении.\n\n");
        sb.append("* **E1** цена-время: лучшая цена, затем `seq`; цена сделки — цена стоящей заявки.\n")
                .append("* **E2** рыночная — по стакану до исполнения или до защиты цены (±5 % от последней сделки пары, до первой\n")
                .append("  сделки — `markets.open_price`), остаток снимается (`price_band`, `no_liquidity`); покупка на сумму —\n")
                .append("  целыми лотами, остаток меньше лота — исполнена.\n")
                .append("* **E3** IOC — остаток снимается; FOK — целиком (без своих встречных) или отказ; post-only — отказ, если\n")
                .append("  взяла бы.\n")
                .append("* **E4** шаг цены, лот, минимальная сумма (у рыночной — по последней цене), иначе отказ; средства\n")
                .append("  блокируются при подаче (покупка — цена × кол-во, рыночная — по защите цены, на сумму — сумма; продажа —\n")
                .append("  кол-во), не хватает — отказ. Ключ клиента — уникален у пользователя среди принятых за сутки.\n")
                .append("* **E5** самосделка: стоящая своя встречная снимается (`self_trade`), сделок с собой нет.\n")
                .append("* **E6** комиссия — в получаемом активе (покупатель — в базовом, продавец — в котируемом), по уровню на\n")
                .append("  начало суток по Москве: объём сделок за 30 предыдущих суток в рублях (сумма сделки × рублёвый индекс\n")
                .append("  котируемого на точке не позже сделки, до копейки); вверх до единицы шкалы; доплата маркетмейкеру —\n")
                .append("  вниз по модулю. Уровень по суткам — `fee_tier_history` (SCD2: `[valid_from, valid_to)`, первая версия —\n")
                .append("  с суток регистрации, новая — когда уровень сменился, `is_current` — на «сейчас»).\n")
                .append("* **E7** с 01.12.2026: покупка — после теста (новым пользователям — сразу, прежним — с 01.07.2027);\n")
                .append("  неквалифицированному — только ликвидные и не больше 300 тыс. ₽ покупок в календарный год подачи (спот —\n")
                .append("  сумма по индексу на момент подачи, P2P — рублёвый эквивалент сделки `amount_rub`; открытые заявки —\n")
                .append("  полной оценкой); иначе отказ\n")
                .append("  `test_required`, `not_allowed`, `limit_year`.\n")
                .append("* **E8** депозит — после N подтверждений в основной цепи (биткоин — по узлу биржи `msk`, эфир — по\n")
                .append("  слотам); вывод на новый для пользователя адрес — не раньше чем через 24 ч; комиссия — по дате; дневной\n")
                .append("  лимит вывода — по ступени проверки.\n")
                .append("* **E9** P2P: монета продавца — в эскроу при создании; оплата — 15 минут; «оплачено» → выпуск; спор решает\n")
                .append("  поддержка; эскроу либо выпущен, либо возвращён — ровно одно; сумма = кол-во × цена до копейки или\n")
                .append("  цента. Монеты P2P — USDT, BTC, ETH; валюта — рубли, доллары или евро (пар монета/монета нет); реквизиты\n")
                .append("  сторон — в валюте сделки (доллары — банк США, евро — банки еврозоны, оба — банки мира из\n")
                .append("  `bnk-data-v1`); рублёвый эквивалент долларов и евро — по курсу банка дня создания по Москве; сделка — не\n")
                .append("  больше `p2p_order_max_rub` по рублёвому эквиваленту.\n\n");
        sb.append("Порядок событий одного момента: движения денег вне торгов (в целых секундах) — раньше событий движка; среди\n")
                .append("них — по виду и id; события движка — по паре и `seq`. Снимок стакана в начале часа — до событий этого\n")
                .append("момента. Проводки (`ledger_entries`): каждое движение вне торгов — своей строкой, сделки — итогом по\n")
                .append("пользователю и активу за сутки по Москве или до ближайшего другого движения; остаток после — нарастающая\n")
                .append("сумма по id.\n\n");

        sb.append("## Узоры и особенности\n\n");
        sb.append("Заложены нарочно — для задач на окна во времени, аномалии, сопоставление; доли не публикуются:\n\n");
        sb.append("* кольцо учёток с общим адресом вывода торгует между собой в неликвидной паре;\n");
        sb.append("* алгоритм ставит крупные заявки далеко от цены и снимает их за секунды;\n");
        sb.append("* группа скупает мем-монету за минуты и продаёт на пике;\n");
        sb.append("* один человек — несколько учёток (те же имя и дата рождения, «ё/е») ради годового лимита;\n");
        sb.append("* покупка сверх годового лимита принята на стыке года;\n");
        sb.append("* рублёвые пополнения сериями чуть ниже порога ручной проверки;\n");
        sb.append("* мерчант P2P принимает рубли на чужие реквизиты — счета, отмеченные антифродом банка;\n");
        sb.append("* перевод по P2P отклонён банком — сделка ушла в спор и отменена;\n");
        sb.append("* монета с адреса с меткой риска — сразу продажи P2P многим покупателям;\n");
        sb.append("* депозит зачислен по блоку-сироте и ещё раз — по новому, исправлен поправкой;\n");
        sb.append("* повтор заявки с тем же ключом клиента принят дважды;\n");
        sb.append("* сделка хуже лучшей встречной цены;\n");
        sb.append("* индекс «застыл» на 20 минут; стейблкоин ниже 0,97 несколько часов.\n\n");
        sb.append("Узоры: пики активности 10–13 и 19–23 по Москве, ночь тише, выходные — объём меньше, спред шире; режимы\n")
                .append("волатильности; рублёвая премия к индексу; окна банков (по реквизитам — рабочие дни); зарплата 5-го и 20-го;\n")
                .append("с 01.12.2026 — рублёвые пары, прямые рубли, тест и лимит; маркетмейкеры дают бо́льшую часть стоящего\n")
                .append("объёма; листинг и делистинг; загрузка сети (комиссия вывода ×5, подтверждения дольше); сироты в цепи.\n\n");

        sb.append(io.hammerhall.data.crp.changes.ChangesDocs.section(files));

        sb.append("## Поля\n").append(SchemaExport.fieldsMarkdown(schema));
        sb.append("\n## Происхождение\n\n");
        sb.append("Всё — генератор `crp-gen`; имена части пользователей (клиенты «Драупнира»), маски их счетов, переводы людям\n")
                .append("вне набора, отметки антифрода и курс USD — из выпуска `bnk-data-v1` (MIT), идентификаторы городов —\n")
                .append("`wld-data-v1` (GeoNames, CC BY 4.0); входы и их sha256 — в `manifest.json`. Тикеры и названия монет — их\n")
                .append("общеизвестные имена; никаких данных настоящих сетей и бирж в наборе нет.\n");
        return sb.toString();
    }

    @Override
    public String license() {
        return """
                MIT License

                Copyright (c) 2026 Hammerhall

                Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the “Software”), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

                The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

                THE SOFTWARE IS PROVIDED “AS IS”, WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

                ---

                The dataset is synthetic. Coin tickers and names (BTC, ETH, USDT, LINK, UNI, SHIB, AAVE, MKR) are used only
                as names; prices, chains, blocks, addresses and transaction hashes are invented, and every address and hash
                deliberately contains the word "hammerhall" so that it can never be a valid Bitcoin or Ethereum address or
                hash. Names of some users, their account masks and bank transfers come from the bnk-data-v1 release (MIT);
                city identifiers refer to cities.tsv.gz of the wld-data-v1 release (GeoNames, CC BY 4.0).
                """;
    }
}
