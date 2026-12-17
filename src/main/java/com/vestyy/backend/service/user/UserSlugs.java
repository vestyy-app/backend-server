package com.vestyy.backend.service.user;

import java.text.Normalizer;
import java.util.Locale;

public final class UserSlugs {
    private UserSlugs() {}

    public static String base(String firstName, String lastName) {
        String name = (firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName);
        String slug = Normalizer.normalize(name, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", "-")
                .replaceAll("^-|-$", "");
        if (slug.codePointCount(0, slug.length()) > 100) {
            slug = slug.substring(0, slug.offsetByCodePoints(0, 100)).replaceAll("-$", "");
        }
        return slug.isEmpty() ? "seller" : slug;
    }
}
