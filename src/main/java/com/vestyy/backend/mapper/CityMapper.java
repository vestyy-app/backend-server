package com.vestyy.backend.mapper;

import com.vestyy.backend.dto.CityDto;
import com.vestyy.backend.entity.City;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface CityMapper {
    CityDto toDto(City city);
    City toEntity(CityDto dto);
}
