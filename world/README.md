# Общая база мира — `world-db-v1`

Двенадцать наборов этого репозитория в одной базе Postgres 16: **схема на набор** (`wld`, `air`, `sto`, `auc`, `mov`,
`gam`, `spt`, `bnk`, `crp`, `net`, `sup`, `hld`) — таблицы, ключи, проверки и комментарии ровно как в выпуске набора;
сверху — то, что связывает наборы: внешние ключи между схемами, мосты полиморфных ссылок (`bridge`), единый клиент
(`mdm`), люди среза (`slice`) и каталог с отчётом связей (`meta`). Строки — **срез мира**: вырезка из `full` двенадцати
выпусков по одним и тем же людям, поэтому ключи между наборами сходятся так же, как в `full`.

* `small` — 0,5 % людей (люди нескольких брендов — ×4), `medium` — 2 % (×4); `medium` содержит `small`.
* `full` — без дампа (≈ 2 млрд строк, сотни гигабайт): только загрузчиком у себя (ниже, «Загрузить самому»).
* Паспорт базы — `world/world.properties`: двенадцать выпусков (sha256 их `manifest.json` и `sha256_tsv` каждой
  таблицы `full`), снимок среза (sha256 его `slice.json`), опись связей (sha256 `world/links.csv`), версия инструмента.
  Тождество базы — паспорт; байты дампа от сборки к сборке разные.

## Файлы выпуска `world-db-v1`

| файл | что |
|---|---|
| `world-db-v1-small.dump`, `world-db-v1-medium.dump` | готовая база: `pg_dump` 16, формат custom, gzip, `--no-owner --no-privileges` |
| `world-db-v1-links.sql` | SQL базы поверх двенадцати схем: ключи между схемами, мосты, `mdm`, `meta` (из описи; его же выполняет загрузчик) |
| `world-db-v1-links.csv` | опись связей и по каждому профилю — статус ключа, строк «откуда», найдено, сирот |
| `load-world.sh` | загрузчик (bash, curl, tar, gzip, psql; Linux, macOS, Git Bash) |
| `world.properties` | паспорт базы |
| `manifest.json` | двенадцать выпусков и sha256 их манифестов, снимок среза, по профилю — дамп, таблицы и строки по схемам, связи по статусам |
| `README.md` | этот файл |
| `SHA256SUMS` | суммы всех файлов выпуска (проверка скачивания: `sha256sum -c SHA256SUMS`) |

Файл больше 1900 МиБ лежит частями `<файл>.001`, `<файл>.002`, … (предел GitHub — 2 ГиБ на файл выпуска). Склейте их
по порядку — получится ровно файл из `SHA256SUMS`:

```bash
cat world-db-v1-medium.dump.??? > world-db-v1-medium.dump
```

Windows: `copy /b world-db-v1-medium.dump.001 + world-db-v1-medium.dump.002 world-db-v1-medium.dump` (частей больше —
все через `+`) или 7-Zip, «Объединить файлы» на `.001`.

## Восстановить готовую базу

Через Docker — одинаково на Linux, macOS и в Git Bash (дамп — через stdin: путь в аргументах `docker exec` Git Bash
портит, stdin — нет; поэтому без `-j`):

```bash
curl -fLO https://github.com/Hammerhall/hammerhall-data/releases/download/world-db-v1/world-db-v1-small.dump
docker run -d --name hh-world -p 5432:5432 -e POSTGRES_PASSWORD=hh -e POSTGRES_DB=world -e POSTGRES_INITDB_ARGS=--locale=C.UTF-8 postgres:16
until docker exec hh-world pg_isready -qh 127.0.0.1; do sleep 1; done; docker exec -i hh-world pg_restore -U postgres -d world --no-owner --exit-on-error < world-db-v1-small.dump && docker exec hh-world psql -U postgres -d world -c ANALYZE
```

Свой Postgres 16 и новее (Windows, Git Bash — `PATH="/c/Program Files/PostgreSQL/<версия>/bin:$PATH"` и `-U postgres`
у команд):

```bash
createdb world
pg_restore -d world --no-owner --exit-on-error -j 4 world-db-v1-small.dump && psql -d world -c ANALYZE
```

* `pg_restore` — той же версии, что сервер, 16 и новее; после восстановления — `ANALYZE` (статистик в дампе нет).
* Место: `small` — ≈ 8 ГБ на диске, `medium` — ≈ 17–19 ГБ; восстановление `medium` с `-j 4` — десятки минут.
* Сортировка текста зависит от локали базы; в CI и в рецепте с Docker — `C.UTF-8`.

## Как устроена база

### Схемы наборов и `search_path`

Схема набора — его выпуск как есть: те же таблицы, столбцы, ограничения, индексы и комментарии, что в
`schema-tables.sql` и `schema-constraints.sql` выпуска; база только добавляет. Поэтому контрольные запросы набора
(`<код>/pg-check.sql`) работают в общей базе так же, как в отдельной: `PGOPTIONS=-csearch_path=bnk psql -d world -f
bnk/pg-check.sql`. «Мир» (`wld`) — всегда `full`: он справочник всех наборов. Схема `public` пуста.

```sql
SET search_path = bnk, wld;          -- запросы набора без префиксов, справочник «Мира» — рядом
SELECT count(*) FROM card_operations;
SELECT * FROM sto.payments LIMIT 5;  -- одноимённые таблицы (payments у sto, mov, auc; cities, sessions, reviews) — только через схему
```

Курсов валют в «Мире» нет: курсы банка — `bnk.fx_rates`, курсы группы — `hld.fx_rates`.

### Ключи между схемами

Где ключ соседа хранится столбцом того же типа (`*.city_id` → `wld.cities`, `gam.account_links.movie_user_id` →
`mov.users`, …), стоит обычный внешний ключ между схемами: `x_<схема>_<таблица>_<столбцы>__<схема>_<таблица>` (длиннее
63 байт — с хешем в хвосте), `ON DELETE NO ACTION` (база для чтения: удалить заказ, на который ссылается банк, нельзя);
под столбцом без своего индекса — индекс `xi_…`. Сначала отчёт, потом ключ: по каждой связи считается, сколько строк
«откуда», сколько нашлось, сколько сирот; сирот нет — ключ проверенный; сирот ровно столько, сколько висит в `full`
(заложенные швы наборов), — ключ `NOT VALID`: старые строки не проверены, новые — проверяются. Больше — сборка падает.

### `bridge` — мосты полиморфных ссылок

Где цель ссылки зависит от строки (номер в назначении платежа банка — заказ магазина, оплата кино, бронь, покупка в
игре, заказ билетов — по виду точки; `net.http_requests.ref` — по виду маршрута; тройка «набор, таблица, ключ» у
поддержки и холдинга), мост держит её «исключающей дугой»: строка на строку-источник (её первичный ключ и внешний ключ
на неё), по столбцу на каждую цель со своим внешним ключом, заполнен ровно один (`CHECK (num_nonnulls(…) = 1)`),
частичный индекс на каждый столбец. Строки моста — только там, где цель нашлась; не найденные — числом в
`meta.link_report`, ключами — в `meta.link_orphans` (если их меньше 10 000). Мост — только из ключа, который лежит в
данных; что находится сопоставлением (по сумме и моменту, по имени и городу), — задача, а не мост.

### `mdm` — единый клиент

Истина «кто есть кто» из выпуска «Фенсалира» (`sup.persons`, `sup.person_records`) — картой ключей, как у реестра
MDM: `mdm.truth_<код>` (человек ↔ запись бренда в наборе `<код>`, с доказательством) и `mdm.golden_<код>` (золотая
запись ↔ запись бренда: с какого по какое время, как — авто, вручную, разделение). Готовой витрины «клиент 360» нет —
её строят запросом.

### `slice` — люди среза

`slice.slice_persons` (человек, жребий, вес, бренды, роль: зерно или касание) и `slice.slice_records` (запись истины,
набор, таблица, ключ, человек, роль). Вес — чтобы пересчитать доли: люди нескольких брендов взяты вчетверо чаще. Истина «Фенсалира» (`sup.persons`,
`sup.mdm_records`) в срезе — только у зёрен: люди-касания приходят строкой бренда без своей жизни, поэтому ключа
`slice` → `sup` нет; у каждого зерна строка `sup.persons` есть, а его записи в `slice_records` — ровно те же, что в
`sup.person_records` и `sup.mdm_records` (инварианты `world/pg-check.sql`). У записей профиля поддержки набора и таблицы
нет — `NULL`, как в `sup.mdm_records`.

### `meta` — каталог и отчёт связей

`meta.settings` (режим, профиль, сумма описи, версия инструмента), `meta.releases` (двенадцать выпусков), `meta.tables`
(строка на таблицу набора: строк и `sha256_tsv` в базе и в `full`), `meta.links` (опись), `meta.link_report` (по каждой
связи: статус — `validated`, `not_valid`, `bridge`, `mdm`, `not_linked`, `check`, `task`; строк, найдено, сирот,
сколько ждали), `meta.link_orphans`, `meta.bridge_report` (по мосту: строк с заполненной ссылкой, подошли хоть одной
дуге, не подошли ни одной — ссылка не на цели моста), `meta.slice` (`slice.json` снимка целиком).

```sql
SELECT status, count(*) FROM meta.link_report GROUP BY 1 ORDER BY 2 DESC;
SELECT * FROM meta.link_report WHERE orphans > 0 ORDER BY orphans DESC LIMIT 20;
```

## Загрузить самому

Тот же загрузчик, что у CI, — из репозитория на теге выпуска (Linux, macOS, Git Bash; нужен Postgres 16+ и `psql` в
`PATH`, подключение — `PGHOST`, `PGPORT`, `PGUSER`, `PGPASSWORD`):

```bash
git clone --branch world-db-v1 https://github.com/Hammerhall/hammerhall-data.git && cd hammerhall-data
# снимок среза — строго (как дампы выпуска): архивы профиля распаковать в одну папку → world-small/
bash world/load-world.sh --slice world-small
# full всех двенадцати — строго, у себя: ≈ 35 ГБ скачать, ≈ 350–400 ГБ на диске, часы
bash world/load-world.sh --profile full
# нынешние small наборов вместе — терпимо: ключи только на справочники, люди наборов между собой не связаны
bash world/load-world.sh --profile small
```

`bash world/load-world.sh --help` — все параметры (готовые файлы вместо скачивания, кэш, имя базы, сводка). Без клона —
из файлов выпуска рядом: `bash load-world.sh --links world-db-v1-links.sql --passport world.properties --slice world-small`.

## Двенадцать баз и `postgres_fdw`

Тот же мир — двенадцатью отдельными базами, как у систем-источников, и база-витрина, которая видит их таблицы через
`postgres_fdw`. Внешних ключей между базами нет (ключ базу не пересекает) — сверки и сироты остаются запросами. Нужен
снимок среза `world-slice-<ГГГГММДД>` из паспорта (`slice.release` в `world/world.properties`): архив набора —
папка в формате выпуска, таблицы ложатся в `public` своей базы.

```bash
SLICE=world-slice-<ГГГГММДД>   # из world/world.properties
for c in wld air sto auc mov gam spt bnk crp net sup hld; do
  curl -fLO "https://github.com/Hammerhall/hammerhall-data/releases/download/$SLICE/$c-data-v1-world-small.tar"
  tar -xf "$c-data-v1-world-small.tar"
  createdb "$c"
  (cd "world-small/$c" && psql -v ON_ERROR_STOP=1 -d "$c" -f schema-tables.sql -f load-postgres.psql -f schema-constraints.sql)
done
createdb hub
```

```sql
-- в базе hub: схема на базу-источник, чужие таблицы — внешними
CREATE EXTENSION postgres_fdw;
CREATE SERVER src_sto FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host 'localhost', dbname 'sto');
CREATE USER MAPPING FOR CURRENT_USER SERVER src_sto OPTIONS (user 'postgres', password '<свой пароль>');
CREATE SCHEMA sto;
IMPORT FOREIGN SCHEMA public FROM SERVER src_sto INTO sto;
-- так же bnk, wld …; затем запрос через базы — и что из него ушло на удалённую сторону:
EXPLAIN (VERBOSE, ANALYZE)
SELECT o.id, o.total_amount, c.amount, c.operated_at - o.paid_at AS lag
  FROM sto.orders o
  JOIN bnk.card_operations c ON c.merchant_id = 1 AND c.reference = o.id::text   -- точка 1 банка — «Кременъ»
 WHERE o.created_at >= timestamptz '2027-08-01';
```

Сравните план с тем же запросом в общей базе: там ключи между схемами проверены и помогают оценкам соединений, а здесь
соединение собирается в `hub` из строк, пришедших по сети.

## Срез на ноутбуке

Снимок среза собирается на своей машине из `full` двенадцати выпусков (CI GitHub это не по силам: на входе ≈ 44 ГБ
сжатого) и выкладывается выпуском `world-slice-<ГГГГММДД>`; CI проверяет его файлы, загружает `small` строго и
публикует после одобрения. Инструмент среза идёт одинаково в Linux и в Git Bash на Windows и даёт те же строки:
`slice.json` профиля (строки и `sha256_tsv` каждой таблицы, жребий, доли, люди, связи; без времени, путей и имени
машины) — побайтно тот же, поэтому паспорт базы закрепляет его sha256 заранее. Байты `.tsv.gz` и архивов пишет JDK
(deflate его сборки): другая сборка JDK может дать другие байты того же содержимого — таблицы сверяются по `sha256_tsv`
разжатого, `SHA256SUMS` снимка — проверка скачивания своих файлов.

**Что нужно.** Git Bash (Git for Windows), Linux или macOS; JDK 25 (`java` и `javac`; эталон `world-slice-20261224`
собран на Temurin 25.0.4+7, сверка с ним — по `slice.json`); Python 3.12 (`py -3` на Windows) — для проверки; `curl`,
`tar`, `gzip`, `sha256sum`; `gh`, вошедший владельцем репозитория, — для выпуска. Куча — `JAVA_XMX` (по умолчанию
5 ГБ; эталон собран с 4 ГБ, пик ≈ 3,7 ГБ — на результат куча не влияет). Диск — ≈ 40 ГБ свободно (по набору за раз:
`full` самого большого — ≈ 5,7 ГБ, входы книги «Бильскирнира» — 93 таблицы `full` соседей, ≈ 7,2 ГБ разом; состояние
сборки ≈ 3,8 ГБ; срез ≈ 2,5 ГБ, снимок ≈ 2,5 ГБ и его распаковка для проверки ≈ 2,5 ГБ). Скачивание — ≈ 44 ГБ:
`full` одиннадцати наборов ≈ 34,3 ГБ, входы книги ≈ 7,2 ГБ, таблицы для прохода 2 ≈ 2,5 ГБ (книгу `hld` строит
генератор, его `full` не нужен). Время эталона — 1 ч 12 мин на 2 ядрах вместе со скачиванием (проходы 1 — 0,5–2,5 мин
на набор, сборка ≈ 10 мин, книга ≈ 2 × 9,5 мин, отчёт ≈ 2,5 мин); дома решает скорость сети.

```bash
# Git Bash: клон на коммите выпуска (main), без правок
cd /d/hammerhall-data && git status --short
java -version && javac -version                      # 25.x
W=/d/hh-slice                                        # папка сборки (Linux, macOS — свой путь)
bash world/slice/slice.sh compile                    # ядро, двенадцать наборов, инструмент среза
JAVA_XMX=16g HLD_XMX=8g bash world/slice/slice.sh run --full "$W/full/{code}" --fetch --free \
  --state "$W/state" --out "$W/out"                  # по набору: скачать full → проходы → убрать; прервали — та же строка продолжит
bash world/slice/slice.sh verify --from "$W/out" --state "$W/state"   # правила мира ядра = истине: расхождений 0
bash world/slice/slice.sh pack --from "$W/out" --out "$W/pack"   # архивы снимка и SHA256SUMS
sha256sum "$W/pack"/world-*.slice.json               # = slice.small.sha256, slice.medium.sha256 паспорта
py -3 -X utf8 -I tools/ci/world_slice.py unpack "$W/pack" --profile small --profile medium
py -3 -X utf8 -I tools/ci/world_slice.py check "$W/pack" --tag world-slice-20261224 --profile small --profile medium
```

Эталон снимка `world-slice-20261224` (тот же коммит, Linux) — то, что должен дать ноутбук:

| профиль | зёрен (ожидание ± σ) | людей в срезе | записей истины | строк | архивов | sha256 `slice.json` |
|---|---|---|---|---|---|---|
| `world-small` | 36 852 (37 069 ± 192) | 445 063 | 457 249 | 47 636 614 | 0,76 ГБ | `3e9d0483916eb397…` |
| `world-medium` | 148 074 (148 277 ± 379) | 1 124 720 | 1 182 382 | 96 674 737 | 1,72 ГБ | `b51da3bf31f6c1dd…` |

`verify` на эталоне — 9 822 проверки `world-small` и 40 432 `world-medium`, расхождений 0 (отчёт —
`$W/out/world-<p>/verify.json`, в снимок не входит). Последняя строка рецепта — та же проверка, что в CI (суммы, `slice.json` против паспорта, каждая таблица архивов
пересчитана); итог — «СНИМОК … В ПОРЯДКЕ». Выпуск: черновик выпуска с файлами из `$W/pack` (`gh release create
world-slice-<ГГГГММДД> --draft` и `gh release upload`; файл больше 1900 МиБ — частями `.001…`), затем тег
`world-slice-<ГГГГММДД>` на `main` — CI `world` проверит черновик, загрузит `small` и после одобрения в окружении
`world-db-release` опубликует снимок. Новый снимок — новые суммы в паспорт (`python3 -X utf8 -I
tools/world_passport.py --write --slice-release … --slice-small … --slice-medium …`), новые ожидания
`world/expected/<профиль>/` (артефакты `world-expected-<профиль>` ручного запуска CI) и тег `world-db-vN`.

## Проверки CI (`.github/workflows/world.yml`)

* **Входы:** тесты инструментов; граф входов без кругов (база — его лист: `tools/graph.py --after <код>` называет её);
  опись связей — на существующие столбцы, `world-links.sql` — как из описи и одинаков в двух прогонах; двенадцать
  выпусков опубликованы, их `manifest.json` = паспорту (sha256 файла и `sha256_tsv` всех таблиц `full`).
* **Снимок среза:** `SHA256SUMS`; `slice.json` профилей = паспорту (жребий, доли, усиление, входы — те же
  `sha256_tsv`), самопроверки среза пройдены; в архивах — все двенадцать наборов, каждая таблица пересчитана (строки,
  `sha256_tsv`), DDL — как схема набора в репозитории; зёрна `small` ⊂ зёрна `medium`; загрузчик в Git Bash на Windows
  скачивает и сверяет тот же снимок.
* **`small`:** загрузка строго → самопроверки (таблиц и строк — как в снимке; статусы связей — как по описи;
  `world/pg-check.sql` — «нарушений 0») → дамп → восстановление в чистую базу → сверка: описание всех схем (столбцы,
  ограничения с `NOT VALID`, индексы, комментарии, функции), отпечатки всех таблиц, контрольные запросы наборов по
  схемам и базы — тот же вывод; у тега выпуска — ещё как ожидания `world/expected/small/`.
* **`medium`:** то же; рабочая папка — на самом свободном диске раннера (`tools/ci/workdir.sh`); база больше
  `medium.single_copy_gb` ГБ (паспорт) или второй не хватает места — двух рядом не держим: описание и
  отпечатки загруженной — в файл, она удаляется, восстановленная сверяется с файлом.
* **Выпуск** — после одобрения в окружении `world-db-release` (правила тегов `world-db-v*` и `world-slice-*`): файлы
  больше 1900 МиБ — частями, заметки, `SHA256SUMS`. Ручной запуск — то же без выпуска; новые ожидания — артефакты
  `world-expected-<профиль>`.
* **Каскад:** набор переписан на месте — снимок среза и `world-db-v1` пересобираются на месте; продление наборов
  (вторые версии) — `world-db-v2`.

## Лицензия

У каждой схемы — лицензия её набора (README набора и `LICENSE` его выпуска); опись связей, SQL базы и загрузчик — MIT.
