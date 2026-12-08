package com.vestyy.backend.service.listing;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class ListingNormalizationServiceTest {
    private final ListingNormalizationService normalization = new ListingNormalizationService();

    @ParameterizedTest
    @CsvSource({
            "ÉCHARPE BLÊUE, echarpe bleue",
            "Straße ﬂeur ＴＥＥ, strasse fleur tshirt",
            "ＷＨＩＴＥ Ｔ－ＳＨＩＲＴ, white tshirt",
            "قَـمِيص أَزْرَق, قميص ازرق",
            "ﻗﻤﻴﺺ, قميص",
            "iPhone 15 Pro + 128GB, iphone 15 pro 128gb",
            "çœur en cuir, coeur en cuir"
    })
    void normalizesMultilingualTextAndIsIdempotent(String input, String expected) {
        assertEquals(expected, normalization.normalize(input));
        assertEquals(expected, normalization.normalize(expected));
    }

    @Test
    void handlesEmptyTextAndUnicodeWhitespace() {
        assertEquals("", normalization.normalize(null));
        assertEquals("", normalization.normalize(" \t\n"));
        assertEquals("", normalization.normalize("%_!"));
        assertEquals("robe bleue", normalization.normalize("  Robe\u00a0\u2003BLEUE  "));
    }

    @Test
    void concurrentCallsKeepIndependentTransliterators() {
        IntStream.range(0, 200).parallel().forEach(i -> {
            assertEquals("echarpe قميص tshirt", normalization.normalize("ÉCHARPE قَـمِيص T-SHIRT"));
        });
    }
}
