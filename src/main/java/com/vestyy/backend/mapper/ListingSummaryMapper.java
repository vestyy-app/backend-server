package com.vestyy.backend.mapper;

import com.vestyy.backend.dto.ListingSummaryDto;
import com.vestyy.backend.dto.ListingSummaryValueDto;
import com.vestyy.backend.dto.PaginatedResult;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.springframework.data.domain.Page;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING)
public interface ListingSummaryMapper {
    default PaginatedResult<ListingSummaryDto> toPaginatedResult(Page<ListingSummaryDto> page,
            List<ListingSummaryValueDto> colors, List<ListingSummaryValueDto> cities, List<ListingSummaryValueDto> sizes) {
        Map<UUID, List<String>> colorValues = values(colors);
        Map<UUID, List<String>> cityValues = values(cities);
        Map<UUID, List<String>> sizeValues = values(sizes);
        page.forEach(summary -> {
            summary.getColors().addAll(colorValues.getOrDefault(summary.getId(), List.of()));
            summary.getCityNames().addAll(cityValues.getOrDefault(summary.getId(), List.of()));
            summary.getSizeNames().addAll(sizeValues.getOrDefault(summary.getId(), List.of()));
        });
        return PaginationMapper.from(page);
    }

    private static Map<UUID, List<String>> values(List<ListingSummaryValueDto> rows) {
        return rows.stream().collect(Collectors.groupingBy(ListingSummaryValueDto::listingId,
                Collectors.mapping(ListingSummaryValueDto::value, Collectors.toList())));
    }
}
