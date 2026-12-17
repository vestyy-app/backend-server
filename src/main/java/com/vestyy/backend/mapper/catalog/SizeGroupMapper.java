package com.vestyy.backend.mapper.catalog;

import com.vestyy.backend.dto.catalog.SizeDto;
import com.vestyy.backend.dto.catalog.SizeGroupDto;
import com.vestyy.backend.entity.catalog.Size;
import com.vestyy.backend.entity.catalog.SizeGroup;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface SizeGroupMapper {
    SizeGroupDto toDto(SizeGroup entity);

    SizeDto toDto(Size entity);
}
