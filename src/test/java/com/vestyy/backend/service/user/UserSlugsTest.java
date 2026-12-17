package com.vestyy.backend.service.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UserSlugsTest {
    @Test
    void normalizesNamesWithoutLosingNonLatinLetters() {
        assertThat(UserSlugs.base("  Élodie ", "O’Connor ")).isEqualTo("elodie-o-connor");
        assertThat(UserSlugs.base("نورة", "بن علي")).isEqualTo("نورة-بن-علي");
        assertThat(UserSlugs.base("---", null)).isEqualTo("seller");
        assertThat(UserSlugs.base("a".repeat(150), "Smith")).hasSize(100);
    }
}
