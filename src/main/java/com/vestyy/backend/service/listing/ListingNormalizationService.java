package com.vestyy.backend.service.listing;

import com.ibm.icu.text.Normalizer2;
import com.ibm.icu.text.Transliterator;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Shared ICU normalization and dictionary matching for listing writes, queries and backfills. */
@Service
public class ListingNormalizationService {

    private static final String DEFAULT_ALIASES_RESOURCE = "/search/listing-search-aliases.tsv";
    private static final Normalizer2 CASE_FOLD = Normalizer2.getNFKCCasefoldInstance();
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private final ThreadLocal<Transliterator> accents =
            ThreadLocal.withInitial(() -> Transliterator.getInstance("NFD; [:M:] Remove; NFC; Latin-ASCII"));
    private final Map<String, String> aliases;
    private final Pattern aliasPattern;

    public ListingNormalizationService() {
        this(DEFAULT_ALIASES_RESOURCE);
    }

    /** Migration callers select a dictionary snapshot; the matching algorithm stays shared. */
    public ListingNormalizationService(String aliasesResource) {
        Map<String, String> terms = new HashMap<>();
        try (InputStream stream = ListingNormalizationService.class.getResourceAsStream(aliasesResource)) {
            if (stream == null) {
                throw new IllegalStateException("Missing listing search aliases: " + aliasesResource);
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank() || line.startsWith("#")) {
                        continue;
                    }
                    String[] fields = line.split("\t", -1);
                    if (fields.length != 2 || !fields[0].matches("[a-z][a-z0-9]*")) {
                        throw new IllegalStateException("Invalid listing search alias row: " + line);
                    }
                    String canonical = fields[0];
                    for (String term : (canonical + "|" + fields[1]).split("\\|")) {
                        String normalized = fold(term);
                        if (normalized.isBlank()) {
                            throw new IllegalStateException("Empty alias for " + canonical);
                        }
                        String previous = terms.putIfAbsent(normalized, canonical);
                        if (previous != null && !previous.equals(canonical)) {
                            throw new IllegalStateException("Conflicting listing search alias: " + term);
                        }
                    }
                }
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not load listing search aliases", exception);
        }
        if (terms.isEmpty()) {
            throw new IllegalStateException("Listing search aliases must not be empty");
        }
        aliases = Map.copyOf(terms);
        String alternatives = aliases.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                .map(Pattern::quote)
                .collect(Collectors.joining("|"));
        aliasPattern = Pattern.compile("(?U)\\b(?:" + alternatives + ")\\b");
    }

    /**
     * Folds known English, French, Arabic and Moroccan aliases to shared search tokens. Longest
     * phrases win; unknown words and the original display text stay untouched.
     */
    public String normalize(String text) {
        String normalized = fold(text);
        return aliasPattern.matcher(normalized).replaceAll(match -> aliases.get(match.group()));
    }

    /**
     * Normalizes a text to a canonical form for search indexing and queries. This includes case
     * folding, accent removal, and alias folding.
     */
    private String fold(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String folded = CASE_FOLD.normalize(text);
        String unaccented = accents.get().transliterate(folded).replace("\u0640", "");
        return SEPARATORS.matcher(unaccented).replaceAll(" ").strip();
    }
}
