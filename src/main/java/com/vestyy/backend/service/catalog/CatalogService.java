package com.vestyy.backend.service.catalog;

import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.catalog.CategoryDto;
import com.vestyy.backend.dto.catalog.CityDto;
import com.vestyy.backend.dto.catalog.SizeGroupDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.catalog.Size;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.catalog.CategoryMapper;
import com.vestyy.backend.mapper.catalog.CityMapper;
import com.vestyy.backend.mapper.catalog.SizeGroupMapper;
import com.vestyy.backend.repository.catalog.CategoryRepository;
import com.vestyy.backend.repository.catalog.CityRepository;
import com.vestyy.backend.repository.catalog.SizeGroupRepository;
import com.vestyy.backend.repository.catalog.SizeRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Catalog lookups, missing-record checks and category/size rules. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CatalogService {

    private final CategoryRepository categoryRepository;
    private final CityRepository cityRepository;
    private final SizeRepository sizeRepository;
    private final SizeGroupRepository sizeGroupRepository;
    private final CategoryMapper categoryMapper;
    private final CityMapper cityMapper;
    private final SizeGroupMapper sizeGroupMapper;

    public Category getCategory(UUID id) {
        return categoryRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Category not found: " + id));
    }

    public City getCity(UUID id) {
        return cityRepository
                .findById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "City not found"));
    }

    public List<City> getCities(List<UUID> ids) {
        List<City> cities = cityRepository.findAllById(ids);
        if (cities.size() != ids.size()) {
            throw new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "One or more cities not found");
        }
        return cities;
    }

    public List<Size> getSizes(List<UUID> ids) {
        List<Size> sizes = sizeRepository.findAllById(ids);
        if (sizes.size() != ids.size()) {
            throw new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "One or more sizes not found");
        }
        return sizes;
    }

    /** Unknown search categories keep producing no matches, rather than a missing-record error. */
    @Cacheable(cacheNames = "categoryDescendants", key = "#p0", condition = "#p0 != null && #p1", sync = true)
    public Set<UUID> getCategoryIds(UUID categoryId, boolean includeSubcategories) {
        Set<UUID> categoryIds = new HashSet<>();
        if (categoryId == null) {
            return Set.of();
        }
        categoryIds.add(categoryId);
        if (includeSubcategories) {
            List<UUID> parents = List.of(categoryId);
            while (!parents.isEmpty()) {
                parents = categoryRepository.findChildIds(parents).stream()
                        .filter(categoryIds::add)
                        .toList();
            }
        }
        return Set.copyOf(categoryIds);
    }

    public void validateCategorySizes(Category category, Collection<Size> sizes) {
        if (sizes.isEmpty()) {
            return;
        }
        if (category.getSizeGroup() == null
                || sizes.stream()
                        .anyMatch(size -> !size.getSizeGroup()
                                .getId()
                                .equals(category.getSizeGroup().getId()))) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_CATEGORY_SIZES, "Sizes must belong to the selected category");
        }
    }

    @Cacheable(cacheNames = "categories", sync = true)
    public List<CategoryDto> getAllCategories() {
        List<Category> allCategories = categoryRepository.findAll();
        List<CategoryDto> dtos =
                allCategories.stream().map(categoryMapper::toDto).toList();

        Map<UUID, List<CategoryDto>> childrenByParent = dtos.stream()
                .filter(dto -> dto.getParentId() != null)
                .collect(Collectors.groupingBy(CategoryDto::getParentId));

        dtos.forEach(dto -> {
            List<CategoryDto> children = childrenByParent.get(dto.getId());
            if (dto.getParentId() == null || children != null) {
                dto.setSubCategories(children == null ? List.of() : children);
            }
        });

        return dtos.stream().filter(dto -> dto.getParentId() == null).toList();
    }

    @Cacheable(cacheNames = "cities", sync = true)
    public List<CityDto> getAllCities() {
        return cityRepository.findAll().stream().map(cityMapper::toDto).collect(Collectors.toList());
    }

    @Cacheable(cacheNames = "sizes", sync = true)
    public List<SizeGroupDto> getAllSizes() {
        return sizeGroupRepository.findAll().stream()
                .map(sizeGroupMapper::toDto)
                .collect(Collectors.toList());
    }
}
