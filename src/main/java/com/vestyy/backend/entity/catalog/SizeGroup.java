package com.vestyy.backend.entity.catalog;

import jakarta.persistence.*;
import java.util.List;
import java.util.UUID;
import lombok.*;

@Entity
@Table(name = "size_groups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SizeGroup {
    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @Column(nullable = false, unique = true)
    private String name;

    @OneToMany(mappedBy = "sizeGroup", cascade = CascadeType.ALL)
    private List<Size> sizes;
}
