package com.vestyy.backend.mapper.catalog;

import com.vestyy.backend.dto.catalog.CityDto;
import com.vestyy.backend.entity.catalog.City;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface CityMapper {
    CityDto toDto(City city);

    @Mapping(target = "id", source = "id", nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
    City toEntity(CityDto dto);
}
