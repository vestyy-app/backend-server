package com.vestyy.backend.service.listing;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ListingNormalizationServiceTest {
    private final ListingNormalizationService normalization = new ListingNormalizationService();

    @ParameterizedTest
    @CsvSource({
        "ÉCHARPE BLÊUE, scarf blue",
        "Straße ﬂeur ＴＥＥ, strasse fleur tshirt",
        "ＷＨＩＴＥ Ｔ－ＳＨＩＲＴ, white tshirt",
        "قَـمِيص أَزْرَق, shirt blue",
        "ﻗﻤﻴﺺ, shirt",
        "iPhone 15 Pro + 128GB, iphone 15 pro 128gb",
        "çœur en cuir, coeur leather"
    })
    void normalizesMultilingualTextAndIsIdempotent(String input, String expected) {
        assertEquals(expected, normalization.normalize(input));
        assertEquals(expected, normalization.normalize(expected));
    }

    @Test
    void handlesEmptyTextAndUnicodeWhitespace() {
        assertEquals("", normalization.normalize(null));
        assertEquals("", normalization.normalize(" \t\n"));
        assertEquals("", normalization.normalize("%_!"));
        assertEquals("dress blue", normalization.normalize("  Robe\u00a0\u2003BLEUE  "));
    }

    @Test
    void concurrentCallsKeepIndependentTransliterators() {
        IntStream.range(0, 200).parallel().forEach(i -> {
            assertEquals("scarf shirt tshirt", normalization.normalize("ÉCHARPE قَـمِيص T-SHIRT"));
        });
    }

    @ParameterizedTest
    @CsvSource({
        "Blue hoodie, hoodie bleu, هودي أزرق, hoodie blue",
        "Sweat à capuche, hooded sweatshirt, هودي, hoodie",
        "Chemise, shirt, قميجة, shirt",
        "Pantalons noirs, black trousers, سروال كحل, pants black",
        "Robe rouge, red dress, فستان أحمر, dress red",
        "Veste en cuir, leather jacket, جاكيطة جلد, jacket leather",
        "Djellaba bleue, blue jellaba, جلابة زرقاء, djellaba blue",
        "Caftan vert, green kaftan, قفطان أخضر, caftan green",
        "Takchita, tekchita, تكشيطة, takchita",
        "Gandoura, gandouras, قندورة, gandoura",
        "Babouches, belgha, بلغة, belgha",
        "Baskets blanches, white sneakers, سبرديلة بيضاء, sneakers white",
        "Chaussures, shoes, صباط, shoes",
        "Sac à dos, backpack, حقيبة ظهر, backpack",
        "Sac à main, handbag, حقيبة يد, handbag",
        "Écharpe, scarves, وشاح, scarf",
        "Ceinture, belt, سمطة, belt",
        "Chaussettes, socks, تقاشر, socks",
        "Lunettes de soleil, sunglasses, نظارات شمسية, sunglasses"
    })
    void recognizesFashionAliasesAcrossLanguages(String french, String english, String arabic, String expectedTokens) {
        Set<String> expected = Set.of(expectedTokens.split(" "));
        // Word order may differ by language; PostgreSQL keyword search matches the same tokens.
        for (String input : List.of(french, english, arabic)) {
            Set<String> actual =
                    new HashSet<>(List.of(normalization.normalize(input).split(" ")));
            actual.remove("en");
            assertEquals(expected, actual);
        }
    }

    @Test
    void supportsMoroccanLatinSpellingsWithoutMatchingInsideWords() {
        assertEquals("shirt blue pants black", normalization.normalize("9amija zre9 serwal k7el"));
        assertEquals(
                "dressage shirtless capsule blackberry",
                normalization.normalize("dressage shirtless capsule blackberry"));
        assertEquals("backpack handbag", normalization.normalize("sac à dos sac à main"));
    }

    @Test
    void historicalDictionaryKeepsOriginalMigrationBehavior() {
        ListingNormalizationService v1 = new ListingNormalizationService("/search/listing-search-aliases-v1.tsv");
        assertEquals("قميص ازرق echarpe bleue tshirt", v1.normalize("قَـمِيص أَزْرَق ÉCHARPE BLÊUE T-shirt"));
        assertEquals("shirt blue scarf blue tshirt", normalization.normalize("قَـمِيص أَزْرَق ÉCHARPE BLÊUE T-shirt"));
    }

    @ParameterizedTest
    @CsvSource({
        "Polo bleu marine, polo navy",
        "حقيبة سفر كحلية, suitcase navy",
        "بزطام جلد, wallet leather",
        "Robe de grossesse, maternitydress",
        "سروال كارغو, cargopants",
        "Jupe plissée, skirt plissee",
        "Coussin en velours, cushion velvet",
        "زربية حمراء, rug red",
        "طاولة وكرسي, table وكرسي",
        "طبسيل, plate",
        "Ordinateur portable, laptop",
        "شاحن, charger",
        "Livre enfant, book kids",
        "iPhone 15 Pro, iphone 15 pro"
    })
    void recognizesExpandedVocabularyAndPreservesUnknownDetails(String input, String expected) {
        assertEquals(expected, normalization.normalize(input));
        assertEquals(expected, normalization.normalize(expected));
    }

    @Test
    void currentDictionaryAndMigrationSnapshotProduceTheSameSearchValues() {
        ListingNormalizationService snapshot = new ListingNormalizationService("/search/listing-search-aliases-v3.tsv");
        for (String input :
                List.of("حقيبة سفر كحلية", "Baskets blanches", "Veste en cuir", "طبسيل", "Polo bleu marine")) {
            assertEquals(normalization.normalize(input), snapshot.normalize(input));
        }
    }
}
