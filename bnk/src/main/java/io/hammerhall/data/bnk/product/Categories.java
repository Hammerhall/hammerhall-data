package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.world.World;

/**
 * Группа MCC для кешбэка: из мира ({@link World#mccCategory}, это {@code mcc.category}), а если мир её не знает —
 * запасная по диапазонам MCC (те же группы, что у справочника каркаса).
 */
public final class Categories {
    private Categories() {
    }

    public static String of(World w, String mcc) {
        String c = w.mccCategory(mcc);
        return c != null ? c : fallback(mcc);
    }

    static String fallback(String mcc) {
        int m;
        try {
            m = Integer.parseInt(mcc);
        } catch (NumberFormatException e) {
            return "other";
        }
        if (m == 6010 || m == 6011) return "cash";
        if (m == 5411 || m == 5422 || m == 5441 || m == 5451 || m == 5462 || m == 5499) return "groceries";
        if (m >= 5811 && m <= 5814) return "cafe";
        if (m == 5912 || m == 5122 || (m >= 8011 && m <= 8099)) return "pharmacy";
        if (m == 5541 || m == 5542 || m == 5983) return "fuel";
        if (m == 4111 || m == 4112 || m == 4121 || m == 4131 || m == 4789 || m == 7523) return "transport";
        if (m >= 5611 && m <= 5699) return "clothes";
        if (m == 5732 || m == 5734 || m == 5045 || m == 5722 || m == 5065) return "electronics";
        if (m == 4814 || m == 4899 || m == 4900 || m == 4816) return "services";
        if (m == 7832 || m == 7922 || (m >= 7991 && m <= 7999) || m == 5815 || m == 5816) return "entertainment";
        if (m == 4511 || m == 4722 || m == 7011 || m == 4411 || (m >= 3000 && m <= 3999)) return "travel";
        return "other";
    }
}
