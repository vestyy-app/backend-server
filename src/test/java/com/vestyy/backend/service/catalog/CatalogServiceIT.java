package com.vestyy.backend.service.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.service.common.AbstractServiceIT;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CatalogServiceIT extends AbstractServiceIT {
    @Autowired
    private CatalogService catalogService;

    @Test
    void bulkLookupsRejectPartiallyMissingRecords() {
        assertThrows(
                ResourceNotFoundException.class,
                () -> catalogService.getCities(List.of(testCity.getId(), UUID.randomUUID())));
        assertThrows(
                ResourceNotFoundException.class,
                () -> catalogService.getSizes(List.of(testSize.getId(), UUID.randomUUID())));
    }

    @Test
    void emptySelectionsRemainValidForClearingListingFields() {
        assertThat(catalogService.getCities(List.of())).isEmpty();
        assertThat(catalogService.getSizes(List.of())).isEmpty();
    }
}
