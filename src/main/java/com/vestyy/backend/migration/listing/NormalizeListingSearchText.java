package com.vestyy.backend.migration.listing;

/** Keeps the class reference in the applied original changeset; all backfill logic is shared. */
public class NormalizeListingSearchText extends BackfillListingSearchText {
    public NormalizeListingSearchText() {
        setAliasesResource("/search/listing-search-aliases-v1.tsv");
    }
}
