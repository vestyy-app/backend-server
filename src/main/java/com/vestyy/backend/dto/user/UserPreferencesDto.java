package com.vestyy.backend.dto.user;

import com.vestyy.backend.dto.catalog.CategoryDto;
import java.util.List;
import java.util.UUID;
import lombok.Data;

@Data
public class UserPreferencesDto {
    private List<UUID> categoryIds;
    private List<CategoryDto> categories;
    private String gender;
}
