package com.vestyy.backend.dto.catalog;

import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SizeGroupDto {
    private UUID id;
    private String name;
    private List<SizeDto> sizes;
}
