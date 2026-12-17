package com.vestyy.backend.service.user;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.dto.user.PublicUserProfileDto;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.repository.listing.ListingSummaryRepository;
import com.vestyy.backend.repository.user.UserRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PublicProfileService {
    private final UserRepository users;
    private final ListingSummaryRepository listings;

    /** Returns only the identity fields already exposed on public listing cards. */
    @Transactional(readOnly = true)
    public PublicUserProfileDto getProfile(String identifier) {
        User user = requireUser(identifier);
        String cityName = user.getCity() != null ? user.getCity().getName() : null;
        return new PublicUserProfileDto(
                user.getId(),
                user.getSlug(),
                user.getFirstName(),
                user.getLastName(),
                user.getProfileImageKey(),
                cityName,
                user.getCreatedAt());
    }

    /** Lists this seller's available listings, newest first with a stable ID tie-breaker. */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getListings(String identifier, int page, int size) {
        UUID id = requireUser(identifier).getId();
        return PaginationMapper.from(listings.forUser(
                id,
                List.of(ListingStatus.AVAILABLE),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"))));
    }

    private User requireUser(String identifier) {
        return users.findBySlug(identifier)
                .or(() -> {
                    try {
                        return users.findById(UUID.fromString(identifier));
                    } catch (IllegalArgumentException invalidId) {
                        return Optional.empty();
                    }
                })
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "User not found"));
    }
}
