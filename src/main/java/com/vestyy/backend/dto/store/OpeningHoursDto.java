package com.vestyy.backend.dto.store;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import java.time.LocalTime;

public record OpeningHoursDto(boolean enabled, LocalTime opensAt, LocalTime closesAt) {
    @AssertTrue(message = "Closing time must be later than opening time")
    @JsonIgnore
    public boolean isValidRange() {
        return !enabled || (opensAt != null && closesAt != null && opensAt.isBefore(closesAt));
    }
}
