package com.vestyy.backend.controller.catalog;

import com.vestyy.backend.validation.listing.ListingColors;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/colors")
public class ColorController {
    @GetMapping
    public ResponseEntity<List<String>> getColors() {
        return ResponseEntity.ok(ListingColors.supportedColors());
    }
}
