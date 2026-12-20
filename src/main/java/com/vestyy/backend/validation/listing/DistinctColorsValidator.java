package com.vestyy.backend.validation.listing;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.List;

public class DistinctColorsValidator implements ConstraintValidator<DistinctColors, List<String>> {
    @Override
    public boolean isValid(List<String> colors, ConstraintValidatorContext context) {
        return ListingColors.isValid(colors);
    }
}
