package com.vestyy.backend.entity.user;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.store.Store;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    /** Cognito user pool subject (sub), also used by every user foreign key. */
    @Id
    private UUID id;

    @Column(nullable = false)
    private String firstName;

    @Column(nullable = false)
    private String lastName;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false, unique = true, length = 128, updatable = false)
    private String slug;

    @JsonIgnore
    @OneToMany(mappedBy = "owner")
    @Builder.Default
    private List<Store> stores = new ArrayList<>();

    @Column(nullable = false)
    private boolean emailVerified;

    private Instant passwordChangedAt;

    @JsonIgnore
    private Instant regularTourCompletedAt;

    @JsonIgnore
    private Instant proTourCompletedAt;

    private Integer age;
    private String gender;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private AccountType accountType = AccountType.REGULAR;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "city_id")
    private City city;

    private String bio;
    private String phoneNumber;

    @Column(length = 512)
    private String profileImageKey;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;
}
