package com.vestyy.backend.dto.store;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.*;
import java.util.Map;
import lombok.Data;

@Data
public class StoreRequestDto {
    @NotBlank
    @Size(max = 100)
    private String shopName;

    @Size(max = 500)
    private String description;

    @Size(max = 30)
    private String phone;

    private boolean includeLocation;

    @Size(max = 100)
    private String city;

    @Size(max = 250)
    private String address;

    @Size(max = 20)
    private String postalCode;

    private boolean includeOpeningHours;

    @Size(max = 7)
    private Map<String, OpeningHoursDto> openingHours;

    @Size(max = 500)
    @Pattern(regexp = "^$|https?://[^\\s]+")
    private String instagram;

    @Size(max = 500)
    @Pattern(regexp = "^$|https?://[^\\s]+")
    private String facebook;

    @Size(max = 500)
    @Pattern(regexp = "^$|https?://[^\\s]+")
    private String tiktok;

    @Size(max = 500)
    @Pattern(regexp = "^$|https?://[^\\s]+")
    private String website;

    @AssertTrue(message = "City is required when a location is selected")
    @JsonIgnore
    public boolean isLocationValid() {
        return !includeLocation || (city != null && !city.isBlank());
    }

    @AssertTrue(message = "Choose valid opening hours for at least one open day")
    @JsonIgnore
    public boolean isOpeningHoursValid() {
        return !includeOpeningHours
                || (openingHours != null
                        && openingHours.values().stream().allMatch(hours -> hours != null && hours.isValidRange())
                        && openingHours.values().stream().anyMatch(OpeningHoursDto::enabled));
    }
}
