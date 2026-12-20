package com.vestyy.backend.validation.listing;

import com.vestio.common.error.BadRequestException;
import com.vestyy.backend.http.common.ApiErrorCode;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Duplicate detection is per listing; different listings may share the same colors. */
public final class ListingColors {
    public static final String MESSAGE = "Colors must be supported by Vestyy and unique";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final List<String> SUPPORTED = List.of(
            "Black",
            "White",
            "Gray",
            "Brown",
            "Beige",
            "Red",
            "Orange",
            "Yellow",
            "Green",
            "Neon Green",
            "Blue",
            "Purple",
            "Pink");
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("noir", "black"),
            Map.entry("أسود", "black"),
            Map.entry("كحل", "black"),
            Map.entry("blanc", "white"),
            Map.entry("أبيض", "white"),
            Map.entry("gris", "gray"),
            Map.entry("grey", "gray"),
            Map.entry("رمادي", "gray"),
            Map.entry("bleu", "blue"),
            Map.entry("أزرق", "blue"),
            Map.entry("rouge", "red"),
            Map.entry("أحمر", "red"),
            Map.entry("vert", "green"),
            Map.entry("أخضر", "green"),
            Map.entry("vert fluo", "neon green"),
            Map.entry("أخضر فاقع", "neon green"),
            Map.entry("jaune", "yellow"),
            Map.entry("أصفر", "yellow"),
            Map.entry("marron", "brown"),
            Map.entry("بني", "brown"),
            Map.entry("violet", "purple"),
            Map.entry("بنفسجي", "purple"),
            Map.entry("rose", "pink"),
            Map.entry("وردي", "pink"),
            Map.entry("بيج", "beige"),
            Map.entry("برتقالي", "orange"));

    private ListingColors() {}

    public static List<String> supportedColors() {
        return SUPPORTED;
    }

    public static String canonicalColor(String value) {
        if (value == null) {
            return null;
        }
        String key = WHITESPACE
                .matcher(Normalizer.normalize(value, Normalizer.Form.NFKC))
                .replaceAll(" ")
                .strip()
                .toLowerCase(Locale.ROOT);
        String canonicalKey = ALIASES.getOrDefault(key, key);
        return SUPPORTED.stream()
                .filter(color -> color.toLowerCase(Locale.ROOT).equals(canonicalKey))
                .findFirst()
                .orElse(null);
    }

    public static boolean isValid(List<String> colors) {
        if (colors == null) {
            return true;
        }
        Set<String> seen = new HashSet<>();
        for (String color : colors) {
            String canonical = canonicalColor(color);
            if (canonical == null || !seen.add(canonical)) {
                return false;
            }
        }
        return true;
    }

    public static List<String> normalize(List<String> colors) {
        requireValid(colors);
        return colors == null
                ? null
                : colors.stream().map(ListingColors::canonicalColor).toList();
    }

    public static void requireValid(List<String> colors) {
        if (!isValid(colors)) {
            throw new BadRequestException(ApiErrorCode.ERR_INVALID_LISTING_COLORS, MESSAGE);
        }
    }
}
