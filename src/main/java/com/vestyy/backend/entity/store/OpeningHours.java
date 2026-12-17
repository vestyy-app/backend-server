package com.vestyy.backend.entity.store;

import jakarta.persistence.Embeddable;
import java.time.LocalTime;
import lombok.*;

@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class OpeningHours {
    private boolean enabled;
    private LocalTime opensAt;
    private LocalTime closesAt;
}
