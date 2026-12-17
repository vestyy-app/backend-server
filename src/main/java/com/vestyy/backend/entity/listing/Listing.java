package com.vestyy.backend.entity.listing;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.catalog.Size;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.persistence.listing.ListingNormalizationListener;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.UpdateTimestamp;

/** Collections load eagerly through batched secondary selects, preserving SQL pagination. */
@Entity
@EntityListeners(ListingNormalizationListener.class)
@Table(
        name = "listings",
        indexes = {
            @Index(name = "idx_listing_category", columnList = "category_id"),
            @Index(name = "idx_listing_user_created_id", columnList = "user_id, createdAt DESC, id DESC"),
            @Index(name = "idx_listing_status_created_id", columnList = "status, createdAt DESC, id DESC")
        })
@NamedEntityGraph(
        name = "listing-with-associations",
        attributeNodes = {
            @NamedAttributeNode("user"),
            @NamedAttributeNode("category"),
            @NamedAttributeNode("store"),
        })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Listing {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "CLOB")
    private String description;

    /**
     * ICU-derived title used by database matching and vector generation; excluded from JSON and
     * public getters.
     */
    @JsonIgnore
    @Getter(AccessLevel.NONE)
    @Column(name = "normalized_title", nullable = false, columnDefinition = "CLOB")
    private String normalizedTitle;

    /**
     * ICU-derived description; absent descriptions are stored as empty search text without altering
     * display text.
     */
    @JsonIgnore
    @Getter(AccessLevel.NONE)
    @Column(name = "normalized_description", nullable = false, columnDefinition = "CLOB")
    private String normalizedDescription;

    @Column(nullable = false)
    private BigDecimal price;

    private String gender;

    @Column(name = "brand_id")
    private UUID brandId;

    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "listing_colors", joinColumns = @JoinColumn(name = "listing_id"))
    @Column(name = "color")
    private List<String> colors;

    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "listing_asset_keys", joinColumns = @JoinColumn(name = "listing_id"))
    @OrderColumn(name = "position")
    @Column(name = "asset_key", nullable = false)
    private List<UUID> assetKeys;

    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "listing_contact_types", joinColumns = @JoinColumn(name = "listing_id"))
    @Column(name = "contact_type")
    @Enumerated(EnumType.STRING)
    private List<ContactType> contactTypes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Condition condition;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ListingStatus status;

    @Column(nullable = false)
    private Integer quantity;

    /** Creator for a store listing; personal seller when store is absent. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "store_id")
    private Store store;

    /** Actual recipient for offers, notifications and account deletion; not the public seller. */
    @JsonIgnore
    @Transient
    public User getOwner() {
        return store != null ? store.getOwner() : user;
    }

    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 100)
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "listing_cities",
            joinColumns = @JoinColumn(name = "listing_id"),
            inverseJoinColumns = @JoinColumn(name = "city_id"))
    private Set<City> cities;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 100)
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "listing_sizes",
            joinColumns = @JoinColumn(name = "listing_id"),
            inverseJoinColumns = @JoinColumn(name = "size_id"))
    private Set<Size> sizes;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    private void validatePublisher() {
        if (user == null && store == null) {
            throw new IllegalStateException("A listing requires a personal user or a store");
        }
    }
}
