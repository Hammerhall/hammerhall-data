package io.hammerhall.data.mov.player;

/**
 * Лестница качеств потока (по образцу HLS authoring specification): девять ступеней H.264 от 416×234 и 145 кбит/с до
 * 1080p и 7 800 кбит/с и четыре ступени HEVC — 720p, 1080p и 2160p (SDR и HDR). Ступени SD … UHD — те же, что
 * {@code views.quality}. Индекс в массивах — id ступени − 1.
 */
final class Renditions {
    private Renditions() {
    }

    static final int N = 13;
    static final byte[] QUALITY = {0, 0, 0, 0, 0, 1, 1, 2, 2, 1, 2, 3, 3};
    static final short[] WIDTH = {416, 640, 768, 768, 960, 1280, 1280, 1920, 1920, 1280, 1920, 3840, 3840};
    static final short[] HEIGHT = {234, 360, 432, 432, 540, 720, 720, 1080, 1080, 720, 1080, 2160, 2160};
    static final int[] KBPS = {145, 365, 730, 1100, 2000, 3000, 4500, 6000, 7800, 2300, 4500, 11600, 16800};
    static final boolean[] HEVC = {false, false, false, false, false, false, false, false, false, true, true, true, true};
    static final boolean[] HDR = {false, false, false, false, false, false, false, false, false, false, false, false, true};

    /** Верхняя ступень по качеству просмотра: H.264 — SD 960×540, HD 720p 4 500, FHD 1080p 7 800; HEVC — 720p, 1080p, 2160p. */
    static int top(int quality, boolean hevc, boolean hdr) {
        if (!hevc) {
            return switch (quality) {
                case 0 -> 4;
                case 1 -> 6;
                case 2 -> 8;
                default -> throw new IllegalArgumentException("UHD — только HEVC");
            };
        }
        return switch (quality) {
            case 0 -> 4;
            case 1 -> 9;
            case 2 -> 10;
            default -> hdr ? 12 : 11;
        };
    }

    /**
     * Ступени сессии по возрастанию битрейта до верхней: у H.264 — все ступени H.264 до неё; у HEVC — ступени SD H.264
     * и ступени HEVC до неё.
     */
    static int[] ladder(int top) {
        if (!HEVC[top]) {
            int[] l = new int[top + 1];
            for (int i = 0; i <= top; i++) l[i] = i;
            return l;
        }
        int[] l = new int[5 + (top - 9) + 1];
        for (int i = 0; i < 5; i++) l[i] = i;
        for (int i = 9; i <= top; i++) l[5 + i - 9] = i;
        return l;
    }
}
