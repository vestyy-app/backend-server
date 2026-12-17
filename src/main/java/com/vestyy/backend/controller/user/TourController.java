package com.vestyy.backend.controller.user;

import com.vestyy.backend.dto.user.TourStatusDto;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.service.user.TourService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/profile/tour")
@AuthRequired(storeRequired = false)
@RequiredArgsConstructor
public class TourController {
    private final TourService tours;

    @GetMapping
    public TourStatusDto status() {
        return tours.status();
    }

    @PostMapping("/{type}/complete")
    public TourStatusDto complete(@PathVariable AccountType type) {
        return tours.complete(type);
    }
}
