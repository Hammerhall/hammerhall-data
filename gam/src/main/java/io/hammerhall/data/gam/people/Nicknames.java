package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.util.Locale;

/**
 * Ники и теги кланов из словаря проекта: слова и цифры латиницей. Ник уникален без учёта регистра среди всех ников,
 * когда-либо выданных в прогоне (и прежних — после смены); тег клана — среди тегов. Слово, в котором проверка
 * публичных имён находит внутреннее имя платформы, отбрасывается — берётся следующее.
 */
public final class Nicknames {
    static final String[] ADJ = {"Iron", "Frost", "Dark", "Silent", "Wild", "Red", "Grim", "Swift", "Brave", "Cold",
            "Mad", "Lucky", "Lazy", "Storm", "Night", "Old", "Young", "Grey", "Black", "White", "Golden", "Silver",
            "Burning", "Frozen", "Hidden", "Lone", "Northern", "Rusty", "Sharp", "Crazy", "Happy", "Sleepy", "Angry",
            "Tiny", "Big", "Little", "Toxic", "Salty", "Sneaky", "Royal", "Epic", "Mighty", "Brutal", "Savage", "Noble",
            "Rapid", "Ghost", "Steel", "Stone", "Thunder", "Blood", "Ash", "Ice", "Fire", "Wind", "Bold", "Calm",
            "Quick", "Quiet", "Proud", "Fierce", "Mystic", "Cosmic", "Electric", "Hungry", "Wicked", "Clever", "Rough",
            "Frosty", "Snowy", "Misty", "Smoky", "Dusty", "Rainy", "Sunny", "Stormy", "Windy", "Fuzzy", "Grumpy",
            "Jolly", "Mellow", "Nimble", "Stubborn", "Restless", "Hollow", "Crimson", "Azure", "Amber", "Jade", "Onyx"};
    static final String[] NOUN = {"Wolf", "Crane", "Bear", "Fox", "Hawk", "Eagle", "Viking", "Axe", "Shield", "Blade",
            "Spear", "Hammer", "Rune", "Saga", "Fjord", "Skull", "Bone", "Fang", "Claw", "Horn", "Ship", "Sail", "Oar",
            "Helm", "Troll", "Giant", "Dwarf", "Dragon", "Serpent", "Boar", "Elk", "Moose", "Lynx", "Owl", "Crow",
            "Hound", "Hunter", "Rider", "Walker", "Slayer", "Breaker", "Maker", "Smith", "Lord", "King", "Queen",
            "Prince", "Bard", "Monk", "Ninja", "Pirate", "Rogue", "Mage", "Wizard", "Gamer", "Player", "Sniper", "Tank",
            "Healer", "Noob", "Pro", "Legend", "Hero", "Phantom", "Shadow", "Spirit", "Comet", "Star", "Moon", "Sun",
            "Rock", "River", "Lake", "Forest", "Pine", "Oak", "Birch", "Snow", "Flame", "Ember", "Spark", "Byte", "Pixel",
            "Cat", "Dog", "Panda", "Tiger", "Lion", "Shark", "Whale", "Kraken", "Viper", "Cobra", "Falcon", "Badger",
            "Otter", "Beaver", "Goose", "Duck", "Potato", "Cookie", "Pickle", "Taco", "Toast", "Muffin", "Bagel",
            "Pepper", "Rider", "Sword", "Arrow", "Bow", "Drum", "Wave", "Tide", "Cliff", "Peak", "Valley", "Glacier",
            "Thorn", "Root", "Seed", "Leaf", "Moss", "Fern", "Antler", "Tusk", "Mammoth", "Walrus", "Seal", "Puffin",
            "Gull", "Heron", "Stork", "Squirrel", "Hedgehog", "Mole", "Rabbit", "Hare", "Ferret", "Weasel", "Marten"};
    static final String[] RU = {"Kotik", "Vanya", "Dimon", "Sanya", "Ezhik", "Medved", "Volk", "Lisa", "Zayac", "Sokol",
            "Tigr", "Barsik", "Pirozhok", "Pelmen", "Sibiryak", "Ural", "Baikal", "Volga", "Kedr", "Sever", "Morozko",
            "Shtorm", "Grom", "Veter", "Molniya", "Tayga", "Bogatyr", "Kazak", "Strelok", "Snaiper", "Tankist", "Kapitan"};

    private final RandomStreams.Stream stream;
    private final LongSet used = new LongSet(1 << 20);
    private long rejected;

    public Nicknames(RandomStreams rs) {
        this.stream = rs.stream("people.nicknames");
    }

    /** Отброшено слов проверкой публичных имён (в журнал сборки). */
    public long rejected() {
        return rejected;
    }

    /** Новый уникальный ник под ключ (игрок и номер смены). */
    public String next(long key, int change) {
        Rng r = stream.at(key, change);
        for (int attempt = 0; ; attempt++) {
            String s = candidate(r, attempt);
            if (s.length() > 20) continue;
            long h = RandomStreams.fnv64(s.toLowerCase(Locale.ROOT));
            if (used.contains(h)) continue;
            if (PublicNames.isInternal(s)) {
                rejected++;
                continue;
            }
            used.add(h);
            return s;
        }
    }

    private static String candidate(Rng r, int attempt) {
        String adj = ADJ[r.nextInt(ADJ.length)], noun = NOUN[r.nextInt(NOUN.length)];
        String digits = attempt > 3 || r.chance(0.55) ? String.valueOf(digitsOf(r)) : "";
        return switch (r.nextInt(8)) {
            case 0, 1 -> adj + noun + digits;
            case 2 -> noun.toLowerCase(Locale.ROOT) + (digits.isEmpty() ? String.valueOf(digitsOf(r)) : digits);
            case 3 -> adj + "_" + noun + digits;
            case 4 -> "x" + noun + "x" + digits;
            case 5 -> RU[r.nextInt(RU.length)] + (digits.isEmpty() ? String.valueOf(digitsOf(r)) : digits);
            case 6 -> (adj + noun).toLowerCase(Locale.ROOT) + digits;
            default -> noun + NOUN[r.nextInt(NOUN.length)] + digits;
        };
    }

    private static int digitsOf(Rng r) {
        return switch (r.nextInt(4)) {
            case 0 -> 1 + r.nextInt(99);
            case 1 -> 1960 + r.nextInt(55);
            case 2 -> 100 + r.nextInt(900);
            default -> 1000 + r.nextInt(9000);
        };
    }

    /** Тег клана: 3–5 заглавных латинских букв и цифр, уникален среди тегов. */
    public static final class Tags {
        private static final String ABC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        private final RandomStreams.Stream stream;
        private final LongSet used = new LongSet(1 << 16);

        public Tags(RandomStreams rs) {
            this.stream = rs.stream("people.clan_tags");
        }

        public String next(long key) {
            Rng r = stream.at(key);
            while (true) {
                int n = 3 + r.nextInt(3);
                StringBuilder sb = new StringBuilder(n);
                for (int i = 0; i < n; i++) sb.append(ABC.charAt(r.nextInt(i == 0 ? 26 : ABC.length())));
                String s = sb.toString();
                long h = RandomStreams.fnv64(s);
                if (used.contains(h) || PublicNames.isInternal(s)) continue;
                used.add(h);
                return s;
            }
        }
    }

    /** Множество 64-битных хешей с открытой адресацией (ник — 8 байт, без строк в памяти). */
    static final class LongSet {
        private long[] keys;
        private boolean hasZero;
        private int size;

        LongSet(int cap) {
            keys = new long[cap];
        }

        boolean contains(long k) {
            if (k == 0) return hasZero;
            int m = keys.length - 1;
            for (int i = (int) (io.hammerhall.data.core.random.Rng.mix64(k) & m); ; i = (i + 1) & m) {
                if (keys[i] == 0) return false;
                if (keys[i] == k) return true;
            }
        }

        void add(long k) {
            if (k == 0) {
                hasZero = true;
                return;
            }
            if (2 * (size + 1) > keys.length) grow();
            int m = keys.length - 1;
            for (int i = (int) (io.hammerhall.data.core.random.Rng.mix64(k) & m); ; i = (i + 1) & m) {
                if (keys[i] == 0) {
                    keys[i] = k;
                    size++;
                    return;
                }
                if (keys[i] == k) return;
            }
        }

        private void grow() {
            long[] old = keys;
            keys = new long[old.length * 2];
            size = 0;
            for (long k : old) if (k != 0) add(k);
        }
    }
}
