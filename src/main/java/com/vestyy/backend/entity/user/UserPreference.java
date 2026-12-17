package com.vestyy.backend.entity.user;

import com.vestyy.backend.entity.catalog.Category;
import jakarta.persistence.*;
import java.util.UUID;
import lombok.*;

@Entity
@Table(
        name = "user_preferences",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_user_preferences_user_category",
                        columnNames = {"user_id", "category_id"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserPreference {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @ManyToOne
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne
    @JoinColumn(name = "category_id", nullable = true)
    private Category category;

    private String gender;
}
