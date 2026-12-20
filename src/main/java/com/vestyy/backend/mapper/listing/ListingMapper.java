package com.vestyy.backend.mapper.listing;

import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.dto.listing.SellerDto;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.catalog.Size;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import java.time.Instant;
import org.mapstruct.*;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface ListingMapper {

    @Mapping(source = "category.id", target = "categoryId")
    @Mapping(source = "category.code", target = "categoryCode")
    @Mapping(source = "category.slug", target = "categorySlug")
    @Mapping(source = "user.id", target = "userId")
    @Mapping(source = "store.id", target = "storeId")
    @Mapping(source = "user.slug", target = "sellerSlug")
    @Mapping(source = "user.firstName", target = "sellerFirstName")
    @Mapping(source = "user.lastName", target = "sellerLastName")
    @Mapping(source = "user.profileImageKey", target = "sellerProfileImageKey")
    @Mapping(target = "cityIds", ignore = true)
    @Mapping(target = "sizeIds", ignore = true)
    ListingDto toDto(Listing listing);

    @AfterMapping
    default void mapCollections(Listing listing, @MappingTarget ListingDto dto) {
        Store store = listing.getStore();
        User user = listing.getUser();
        boolean pro = store != null;
        String name = pro ? store.getShopName() : (user.getFirstName() + " " + user.getLastName()).trim();
        Instant joined = pro ? store.getCreatedAt() : user.getCreatedAt();
        String location = pro && store.isIncludeLocation() ? store.getAddress() : null;
        dto.setSellerSlug(pro ? store.getSlug() : user.getSlug());
        dto.setSellerName(name);
        dto.setSellerJoinedDate(joined);
        dto.setSellerLocation(location);
        dto.setSeller(new SellerDto(
                pro ? store.getId() : user.getId(),
                pro ? AccountType.PRO : AccountType.REGULAR,
                dto.getSellerSlug(),
                name,
                joined,
                location,
                pro ? store.getProfileImageKey() : user.getProfileImageKey()));
        if (pro) {
            dto.setSellerFirstName(name);
            dto.setSellerLastName(null);
            dto.setSellerProfileImageKey(store.getProfileImageKey());
        }
        if (listing.getCities() != null) {
            dto.setCityIds(listing.getCities().stream().map(City::getId).toList());
            dto.setCityNames(listing.getCities().stream().map(City::getName).toList());
        }
        if (listing.getSizes() != null) {
            dto.setSizeIds(listing.getSizes().stream().map(Size::getId).toList());
            dto.setSizeNames(listing.getSizes().stream().map(Size::getName).toList());
        }
    }

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "user", ignore = true)
    @Mapping(target = "store", ignore = true)
    @Mapping(target = "cities", ignore = true)
    @Mapping(target = "category", ignore = true)
    @Mapping(target = "sizes", ignore = true)
    @Mapping(target = "assetKeys", ignore = true)
    Listing toEntity(ListingDto dto);

    @BeanMapping(
            ignoreByDefault = true,
            nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.SET_TO_NULL)
    @Mapping(target = "title")
    @Mapping(target = "description")
    @Mapping(target = "price")
    @Mapping(target = "gender")
    @Mapping(target = "brandId")
    @Mapping(target = "colors")
    @Mapping(target = "contactTypes")
    @Mapping(target = "condition")
    @Mapping(target = "quantity")
    void updateListingFromDto(ListingDto dto, @MappingTarget Listing listing);
}
