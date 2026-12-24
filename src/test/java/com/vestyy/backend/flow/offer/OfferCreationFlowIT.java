package com.vestyy.backend.flow.offer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.vestio.common.entity.Notification;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.entity.enums.OfferStatus;
import com.vestio.common.error.ResourceAlreadyExistsException;
import com.vestyy.backend.dto.offer.CreateOfferRequest;
import com.vestyy.backend.dto.offer.OfferDto;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.repository.offer.OfferRepository;
import com.vestyy.backend.service.common.AbstractServiceIT;
import com.vestyy.backend.service.offer.OfferService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

class OfferCreationFlowIT extends AbstractServiceIT {
    @Autowired
    OfferService offers;

    @Autowired
    OfferRepository offerRepository;

    @Autowired
    NotificationRepository notifications;

    @Test
    void newOfferNotifiesOnlyTheListingOwnerDirectly() {
        Listing listing = createTestListing("Veste en jean", testUser, testCity, testCategory);
        User buyer = buyer();
        OfferDto offer = offers.createOffer(listing.getId(), request());
        Notification notification = notifications.findAll().getFirst();
        assertThat(notification.getUserId()).isEqualTo(testUser.getId());
        assertThat(notifications.countByUserIdAndReadAtIsNull(buyer.getId())).isZero();
        assertThat(notification.getType()).isEqualTo(NotificationType.OFFER_SENT);
        assertThat(notification.getListingId()).isEqualTo(listing.getId());
        assertThat(notification.getPayload())
                .containsEntry("offerId", offer.id().toString())
                .containsEntry("senderId", buyer.getId().toString())
                .containsEntry("senderName", "Sara Benali")
                .containsEntry("listingTitle", "Veste en jean");
        assertThat(new BigDecimal(notification.getPayload().get("amount").toString()))
                .isEqualByComparingTo("125.50");
        verify(publisher)
                .dispatchNotificationEvent(argThat(n ->
                        n.getId().equals(notification.getId()) && n.getUserId().equals(testUser.getId())));
        verifyNoMoreInteractions(publisher);
    }

    @Test
    void duplicateOfferDoesNotCreateOrSendAnotherNotification() {
        Listing listing = createTestListing("Shirt", testUser, testCity, testCategory);
        buyer();
        offers.createOffer(listing.getId(), request());
        assertThatThrownBy(() -> offers.createOffer(listing.getId(), request()))
                .isInstanceOf(ResourceAlreadyExistsException.class);
        assertThat(notifications.count()).isEqualTo(1);
        verify(publisher).dispatchNotificationEvent(any());
        verifyNoMoreInteractions(publisher);
    }

    @Test
    void failedRealtimeSendRollsBackOfferAndNotificationThenAllowsRetry() {
        Listing listing = createTestListing("Shirt", testUser, testCity, testCategory);
        buyer();
        when(publisher.dispatchNotificationEvent(any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("AppSync unavailable")))
                .thenReturn(CompletableFuture.completedFuture(null));
        assertThatThrownBy(() -> offers.createOffer(listing.getId(), request()))
                .isInstanceOf(CompletionException.class);
        assertThat(offerRepository.count()).isZero();
        assertThat(notifications.count()).isZero();
        offers.createOffer(listing.getId(), request());
        assertThat(offerRepository.count()).isEqualTo(1);
        assertThat(notifications.countByUserIdAndReadAtIsNull(testUser.getId())).isEqualTo(1);
        verify(publisher, times(2)).dispatchNotificationEvent(any());
    }

    @Test
    void refusalPreservesHistoryAndAllowsOneNewActiveOffer() {
        Listing listing = createTestListing("Shirt", testUser, testCity, testCategory);
        User buyer = buyer();
        OfferDto first = offers.createOffer(listing.getId(), request());
        setupSecurityContext(testUser);
        offers.refuseOffer(listing.getId(), first.id());
        setupSecurityContext(buyer);
        OfferDto second = offers.createOffer(listing.getId(), request());
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(offerRepository.findById(first.id()).orElseThrow().getStatus())
                .isEqualTo(OfferStatus.REFUSED);
        assertThat(offerRepository.findById(second.id()).orElseThrow().getStatus())
                .isEqualTo(OfferStatus.PENDING);
        assertThatThrownBy(() -> offers.createOffer(listing.getId(), request()))
                .isInstanceOf(ResourceAlreadyExistsException.class);
        assertThat(offerRepository.count()).isEqualTo(2);
    }

    @Test
    void acceptedOfferStillBlocksAnotherActiveOffer() {
        Listing listing = createTestListing("Shirt", testUser, testCity, testCategory);
        User buyer = buyer();
        OfferDto first = offers.createOffer(listing.getId(), request());
        setupSecurityContext(testUser);
        offers.acceptOffer(listing.getId(), first.id());
        setupSecurityContext(buyer);
        assertThatThrownBy(() -> offers.createOffer(listing.getId(), request()))
                .isInstanceOf(ResourceAlreadyExistsException.class);
        assertThat(offerRepository.count()).isEqualTo(1);
    }

    @Test
    void concurrentResubmissionAfterRefusalCreatesOnlyOnePendingOffer() throws Exception {
        Listing listing = createTestListing("Shirt", testUser, testCity, testCategory);
        User buyer = buyer();
        OfferDto first = offers.createOffer(listing.getId(), request());
        setupSecurityContext(testUser);
        offers.refuseOffer(listing.getId(), first.id());
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CyclicBarrier start = new CyclicBarrier(2);
            Callable<UUID> submit = () -> {
                setupSecurityContext(buyer);
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return offers.createOffer(listing.getId(), request()).id();
                } catch (ResourceAlreadyExistsException duplicate) {
                    return null;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            };
            Future<UUID> firstAttempt = executor.submit(submit);
            Future<UUID> secondAttempt = executor.submit(submit);
            assertThat((firstAttempt.get(15, TimeUnit.SECONDS) == null)
                            != (secondAttempt.get(15, TimeUnit.SECONDS) == null))
                    .isTrue();
        }
        assertThat(offerRepository.count()).isEqualTo(2);
        assertThat(offerRepository.findAll())
                .filteredOn(offer -> offer.getStatus() == OfferStatus.PENDING)
                .hasSize(1);
    }

    private User buyer() {
        User buyer = createTestUser("sara@example.com");
        buyer.setFirstName("Sara");
        buyer.setLastName("Benali");
        buyer = userRepository.saveAndFlush(buyer);
        setupSecurityContext(buyer);
        return buyer;
    }

    private CreateOfferRequest request() {
        return new CreateOfferRequest(new BigDecimal("125.50"), List.of(ContactType.MEETUP), "Can we meet?");
    }
}
