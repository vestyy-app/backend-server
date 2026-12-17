package com.vestyy.backend.entity.store;

import com.vestyy.backend.entity.user.User;
import jakarta.persistence.*;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "stores")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Store {
    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, unique = true, length = 128, updatable = false)
    private String slug;

    @Column(nullable = false, length = 100)
    private String shopName;

    @Column(length = 500)
    private String description;

    @Column(length = 30)
    private String phone;

    @Column(length = 255)
    private String profileImageKey;

    @Column(length = 255)
    private String coverImageKey;

    @Column(nullable = false)
    private boolean includeLocation;

    @Column(length = 100)
    private String city;

    @Column(length = 250)
    private String address;

    @Column(length = 20)
    private String postalCode;

    @Column(nullable = false)
    private boolean includeOpeningHours;

    @ElementCollection
    @CollectionTable(name = "store_opening_hours", joinColumns = @JoinColumn(name = "store_id"))
    @MapKeyColumn(name = "day_of_week")
    @MapKeyEnumerated(EnumType.STRING)
    @Builder.Default
    private Map<DayOfWeek, OpeningHours> openingHours = new HashMap<>();

    @Column(length = 500)
    private String instagram;

    @Column(length = 500)
    private String facebook;

    @Column(length = 500)
    private String tiktok;

    @Column(length = 500)
    private String website;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;
}
