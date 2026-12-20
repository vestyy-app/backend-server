package com.vestyy.backend.service.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.vestio.common.error.BadRequestException;
import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.listing.ListingRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.permission.PermissionService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ListingColorValidationTest {
    @Mock
    private ListingRepository repository;

    @Mock
    private UserContext userContext;

    @Mock
    private PermissionService permissions;

    @InjectMocks
    private ListingService service;

    @Test
    void directCreateRejectsDuplicateColorsBeforePersistence() {
        ListingDto dto = ListingDto.builder().colors(List.of("Noir", " noir ")).build();
        assertThrows(BadRequestException.class, () -> service.createListing(dto));
        verifyNoInteractions(repository, userContext, permissions);
    }

    @Test
    void directUpdateRejectsDuplicatesWithoutChangingTheExistingListing() {
        UUID id = UUID.randomUUID();
        User user = User.builder().id(UUID.randomUUID()).build();
        Listing listing =
                Listing.builder().id(id).user(user).colors(List.of("Rouge")).build();
        when(repository.findForUpdateById(id)).thenReturn(Optional.of(listing));
        when(userContext.getCurrentUser()).thenReturn(user);
        when(permissions.canManageListing(listing, user)).thenReturn(true);
        ListingDto dto = ListingDto.builder().colors(List.of("Blue", " bleu ")).build();
        assertThrows(BadRequestException.class, () -> service.updateListing(id, dto));
        assertEquals(List.of("Rouge"), listing.getColors());
        verify(repository, never()).save(any());
        verify(permissions, never()).record(any(), anyString(), any());
    }

    @Test
    void directCreateRejectsUnknownColorsBeforePersistence() {
        ListingDto dto =
                ListingDto.builder().colors(List.of("Black", "unknown-color")).build();
        assertThrows(BadRequestException.class, () -> service.createListing(dto));
        verifyNoInteractions(repository, userContext, permissions);
    }
}
