package com.vestyy.backend.entity.catalog;

import jakarta.persistence.*;
import java.util.UUID;
import lombok.*;

@Entity
@Table(name = "cities")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class City {
    @Id
    private UUID id;

    @Column(nullable = false, unique = true)
    private String name;
}
