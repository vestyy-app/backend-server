package com.vestyy.backend.service.listing;

import com.ibm.icu.text.Normalizer2;
import com.ibm.icu.text.Transliterator;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Provides one ICU4J normalization pipeline for listing writes, query processing and backfills.
 *
 * <p>The returned text is persisted separately from display text and consumed directly by
 * PostgreSQL search functions. Arabic remains in Arabic; normalization neither translates
 * meaning nor creates URL slugs. Compatibility characters, accents and t-shirt aliases
 * are folded consistently on both sides of a search.
 *
 * <p>The ICU normalizer is shared; mutable transliterators are isolated per thread.
 * Changing the ICU version or these rules requires a new backfill so previously saved
 * listings and new queries continue using the same representation.
 */
@Service
public class ListingNormalizationService {
    private static final Normalizer2 CASE_FOLD = Normalizer2.getNFKCCasefoldInstance();
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern T_SHIRT = Pattern.compile("(?U)\\b(t ?shirts?|tees?)\\b");
    /** Per-thread accent folding avoids sharing ICU's mutable transliterator between requests. */
    private final ThreadLocal<Transliterator> accents = ThreadLocal.withInitial(() ->
            Transliterator.getInstance("NFD; [:M:] Remove; NFC; Latin-ASCII"));

    /**
     * Normalizes search text without changing its script or translating its meaning.
     * Applies Unicode compatibility case folding, strips diacritics and Arabic tatweel,
     * folds Latin accents, collapses punctuation/spacing and canonicalizes t-shirt aliases.
     * The transformation is idempotent and never mutates the supplied display text.
     *
     * @param text original listing text or query; may be null
     * @return canonical text, or an empty string for null or punctuation-only input
     */
    public String normalize(String text) {
        if (text == null || text.isBlank()) return "";
        String folded = CASE_FOLD.normalize(text);
        String unaccented = accents.get().transliterate(folded).replace("\u0640", "");
        String words = SEPARATORS.matcher(unaccented).replaceAll(" ").strip();
        return T_SHIRT.matcher(words).replaceAll("tshirt");
    }
}
