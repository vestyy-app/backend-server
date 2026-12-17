package com.vestyy.backend.mapper.user;

import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.dto.user.UserProfileDto;
import com.vestyy.backend.entity.user.User;
import java.util.UUID;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface UserMapper {
    @Mapping(source = "city.id", target = "cityId")
    @Mapping(source = "city.name", target = "cityName")
    UserProfileDto toDto(User user);

    @Mapping(target = "city", ignore = true)
    User toEntity(UserProfileDto dto);

    @Mapping(target = "slug", ignore = true)
    @Mapping(source = "userId", target = "id")
    @Mapping(target = "age", ignore = true)
    @Mapping(target = "city", ignore = true)
    @Mapping(target = "bio", ignore = true)
    @Mapping(target = "phoneNumber", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    User signupRequestToUser(SignupRequestDto dto, UUID userId);

    @BeanMapping(nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "emailVerified", ignore = true)
    @Mapping(target = "email", ignore = true)
    @Mapping(target = "profileImageKey", ignore = true)
    @Mapping(target = "city", ignore = true)
    @Mapping(target = "slug", ignore = true)
    @Mapping(target = "accountType", ignore = true)
    void updateUserFromDto(UserProfileDto dto, @MappingTarget User user);
}
