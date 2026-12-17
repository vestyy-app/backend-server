package com.vestyy.backend.mapper.catalog;

import com.vestyy.backend.dto.catalog.CategoryDto;
import com.vestyy.backend.entity.catalog.Category;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.ReportingPolicy;

@Mapper(
        componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedTargetPolicy = ReportingPolicy.IGNORE,
        uses = {SizeGroupMapper.class})
public interface CategoryMapper {
    @Mapping(source = "parent.id", target = "parentId")
    @Mapping(source = "sizeGroup", target = "sizeGroup")
    CategoryDto toDto(Category category);

    @Mapping(target = "parent", ignore = true)
    @Mapping(target = "sizeGroup", ignore = true)
    @Mapping(target = "id", source = "id", nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
    Category toEntity(CategoryDto dto);
}
