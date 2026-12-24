"""Жребий ядра на Python — повтор core.random.RandomStreams и Rng.mix64 бит в бит (64-битная арифметика по модулю 2⁶⁴).

    unit(20261207, 'sup.profile', наименьший id записи человека)  — жребий человека среза (правило sup)
    unit(seed, 'air.small', fnv64(book_ref))                       — поток по текстовому ключу

Java: new RandomStreams(seed).stream(name).unit(key) — то же число (сверка — test_testworld.py и SeedCheck)."""

M64 = (1 << 64) - 1


def mix64(z):
    z &= M64
    z = ((z ^ (z >> 30)) * 0xbf58476d1ce4e5b9) & M64
    z = ((z ^ (z >> 27)) * 0x94d049bb133111eb) & M64
    return z ^ (z >> 31)


def fnv64(s):
    """FNV-1a, 64 бита, по байтам UTF-8 (RandomStreams.fnv64)."""
    h = 0xcbf29ce484222325
    for b in s.encode('utf-8'):
        h ^= b
        h = (h * 0x100000001b3) & M64
    return h


def stream_base(seed, name):
    return mix64(mix64(seed) ^ fnv64(name))


def step(h, k):
    return mix64((h + 0x9e3779b97f4a7c15 + mix64((k & M64) ^ 0x5851f42d4c957f2d)) & M64)


def hash_key(seed, name, *keys):
    """Stream.hash(key) для одного ключа; для нескольких — база Rng у Stream.at(k1, k2, …)."""
    h = stream_base(seed, name)
    for k in keys:
        h = step(h, k)
    return h


def unit(seed, name, key):
    """Stream.unit(key): доля в [0, 1) — (hash >>> 11) · 2⁻⁵³."""
    return (hash_key(seed, name, key) >> 11) * (2.0 ** -53)


def unit_text(seed, name, text):
    return unit(seed, name, fnv64(text))


SUP_SEED = 20261207
RECORD_BASE = 100_000_000
# источник записи sup (Recs.SOURCE) → номер; id записи = (номер + 1) · 10⁸ + ключ
SOURCES = ['kremen', 'draupnir', 'grotti', 'vigrid', 'odin', 'nine', 'svartalfheim', 'draupnir', 'support']
SRC_STO, SRC_BNK, SRC_CRP, SRC_GAM, SRC_AUC, SRC_SPT, SRC_MOV, SRC_AIR, SRC_SUP = range(9)
# бренд записи (Recs.BRAND): брони «Драупнира» — тот же бренд, что банк; профиль поддержки — не бренд
BRAND = [0, 1, 2, 3, 4, 5, 6, 1, -1]


def record_id(src, key):
    return (src + 1) * RECORD_BASE + key


def person_draw(min_record_id):
    return unit(SUP_SEED, 'sup.profile', min_record_id)


def is_seed(draw, s, w):
    return s >= 1.0 or draw < s * w
