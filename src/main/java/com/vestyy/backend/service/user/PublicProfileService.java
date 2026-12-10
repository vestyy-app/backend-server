package com.vestyy.backend.service.user;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.dto.user.PublicUserProfileDto;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ErrorCode;
import com.vestyy.backend.http.common.exception.ResourceNotFoundException;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.repository.listing.ListingSummaryRepository;
import com.vestyy.backend.repository.user.UserRepository;
import java.util.List;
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
    public PublicUserProfileDto getProfile(UUID id) {
        User user = requireUser(id);
        String cityName = user.getCity() != null ? user.getCity().getName() : null;
        return new PublicUserProfileDto(user.getId(), user.getFirstName(), user.getLastName(), user.getProfileImageKey(), cityName, user.getCreatedAt());
    }

    /** Lists this seller's available listings, newest first with a stable ID tie-breaker. */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getListings(UUID id, int page, int size) {
        requireUser(id);
        return PaginationMapper.from(listings.forUser(id, List.of(ListingStatus.AVAILABLE),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"))));
    }

    private User requireUser(UUID id) {
        return users.findById(id).orElseThrow(() ->
                new ResourceNotFoundException(ErrorCode.ERR_RESOURCE_NOT_FOUND, "User not found"));
    }
}
