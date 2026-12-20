package com.vestyy.backend.validation.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vestyy.backend.dto.listing.ListingDto;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class DistinctColorsTest {
    @Test
    void rejectsExactCaseWhitespaceAndUnicodeDuplicatesAtDtoBoundary() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            for (List<String> colors : List.of(
                    List.of("Noir", "Noir"),
                    List.of("Noir", " noir "),
                    List.of("Noir", "Black"),
                    List.of("Gray", "Grey", "Gris"),
                    List.of("أزرق", "Bleu"),
                    List.of("Neon Green", "NEON  GREEN"),
                    List.of("Neon Green", "neon\u00a0green"),
                    List.of("Bleu", "Ｂｌｅｕ"),
                    List.of("أحمر", "ا\u0654حمر"))) {
                assertFalse(validator
                        .validateProperty(ListingDto.builder().colors(colors).build(), "colors")
                        .isEmpty());
            }
        }
    }

    @Test
    void allowsOptionalSupportedColorsAndSameColorsAcrossListings() {
        assertTrue(ListingColors.isValid(null));
        assertTrue(ListingColors.isValid(List.of()));
        assertTrue(ListingColors.isValid(List.of("Blue", "White", "Noir")));
        assertTrue(ListingColors.isValid(List.of("Noir")));
        assertTrue(ListingColors.isValid(List.of("Noir")));
    }

    @Test
    void rejectsUnsupportedValuesAndNormalizesOnlyKnownColors() {
        assertFalse(ListingColors.isValid(List.of("Ultraviolet")));
        assertFalse(ListingColors.isValid(List.of("Blue", "not-a-color")));
        assertFalse(ListingColors.isValid(List.of("Bleu marine")));
        assertEquals(
                List.of("Black", "Blue", "Neon Green"),
                ListingColors.normalize(List.of(" noir ", "BLEU", "أخضر فاقع")));
    }

    @Test
    void rejectsNullOrBlankEntries() {
        assertFalse(ListingColors.isValid(Arrays.asList("Noir", null)));
        assertFalse(ListingColors.isValid(List.of("\u00a0")));
        assertFalse(ListingColors.isValid(List.of("")));
    }
}
