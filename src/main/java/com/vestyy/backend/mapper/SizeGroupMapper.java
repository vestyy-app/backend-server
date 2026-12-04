package com.vestyy.backend.mapper;

import com.vestyy.backend.dto.SizeDto;
import com.vestyy.backend.dto.SizeGroupDto;
import com.vestyy.backend.entity.Size;
import com.vestyy.backend.entity.SizeGroup;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface SizeGroupMapper {
    SizeGroupDto toDto(SizeGroup entity);
    SizeDto toDto(Size entity);
}
