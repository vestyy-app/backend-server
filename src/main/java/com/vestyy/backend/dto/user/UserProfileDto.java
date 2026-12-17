package com.vestyy.backend.dto.user;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.vestyy.backend.entity.user.AccountType;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor(onConstructor_ = @JsonCreator)
@AllArgsConstructor(onConstructor_ = @JsonCreator(mode = JsonCreator.Mode.DISABLED))
public class UserProfileDto {
    private UUID id;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String slug;

    private String firstName;
    private String lastName;
    private String email;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Boolean emailVerified;

    private Integer age;
    private String gender;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private AccountType accountType;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID cityId;

    @JsonIgnore
    private boolean cityIdProvided;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String cityName;

    // Distinguish an omitted city from an explicit request to clear it.
    @JsonSetter("cityId")
    public void setCityId(UUID cityId) {
        this.cityId = cityId;
        this.cityIdProvided = true;
    }

    private String bio;
    private String phoneNumber;
    private String profileImageKey;
}
