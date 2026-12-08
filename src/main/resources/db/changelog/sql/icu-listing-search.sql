CREATE EXTENSION IF NOT EXISTS fuzzystrmatch;

-- ICU4J has already normalized these columns and every incoming search query.
-- SQL scoring consumes them directly, without repeating Unicode normalization of listing text.
/*
 * Builds distinct, sorted primary and alternate Double Metaphone codes.
 * Input must already be ICU4J-normalized, with lowercase words separated by spaces.
 * Only ASCII Latin words of at least three letters qualify; empty codes are removed.
 * Arabic and other unsupported scripts yield no codes. No qualifying words returns
 * an empty array; NULL input returns NULL. This helper does not normalize its input.
 */
CREATE FUNCTION listing_normalized_phonetic_codes(text) RETURNS text[]
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
AS $$
    SELECT coalesce(array_agg(DISTINCT code ORDER BY code) FILTER (WHERE code <> ''), ARRAY[]::text[])
    FROM regexp_split_to_table($1, ' +') token
    CROSS JOIN LATERAL (VALUES (dmetaphone(token)), (dmetaphone_alt(token))) codes(code)
    WHERE token ~ '^[a-z]{3,}$'
$$;
COMMENT ON FUNCTION listing_normalized_phonetic_codes(text) IS 'Builds distinct, sorted primary and alternate Double Metaphone codes. Input must already be ICU4J-normalized, with lowercase words separated by spaces. Only ASCII Latin words of at least three letters qualify; empty codes are removed. Arabic and other unsupported scripts yield no codes. No qualifying words returns an empty array; NULL input returns NULL. This helper does not normalize its input.';

/*
 * Computes phonetic query coverage without repeating Unicode normalization.
 * Arguments: document is persisted normalized listing text; term is the normalized query.
 * Score [0, 1]: fraction of distinct query words (length >= 3) whose primary or alternate
 * Double Metaphone codes overlap any document code. Unsupported-script words contribute
 * zero; shorter words are excluded from the denominator. No eligible words returns 0.
 * Either argument NULL returns NULL. Title weighting and candidate thresholds are applied
 * by ListingSearchRanking, not by this function.
 */
CREATE FUNCTION listing_normalized_phonetic_score(document text, term text) RETURNS double precision
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
AS $$
    WITH words AS (
        SELECT DISTINCT token FROM regexp_split_to_table(term, ' +') token WHERE length(token) >= 3
    ), codes AS (
        SELECT CASE WHEN token ~ '^[a-z]+$' THEN listing_normalized_phonetic_codes(token)
                    ELSE ARRAY[]::text[] END AS query_codes,
               listing_normalized_phonetic_codes(document) AS document_codes
        FROM words
    )
    SELECT coalesce(avg(CASE WHEN query_codes && document_codes THEN 1.0 ELSE 0.0 END), 0)::double precision
    FROM codes
$$;
COMMENT ON FUNCTION listing_normalized_phonetic_score(text, text) IS 'Computes phonetic query coverage without repeating Unicode normalization. Arguments: document is persisted normalized listing text; term is the normalized query. Score [0, 1]: fraction of distinct query words (length >= 3) whose primary or alternate Double Metaphone codes overlap any document code. Unsupported-script words contribute zero; shorter words are excluded from the denominator. No eligible words returns 0. Either argument NULL returns NULL. Title weighting and candidate thresholds are applied by ListingSearchRanking, not by this function.';

/*
 * Computes fuzzy query coverage without repeating Unicode normalization.
 * Arguments: document is persisted normalized listing text; term is the normalized query.
 * Returns the minimum pg_trgm word_similarity across non-empty query words, in [0, 1].
 * A missing or weak word lowers the entire score so one good match cannot hide it.
 * An empty query returns 0; either argument NULL returns NULL. Title weighting and
 * candidate thresholds are applied by ListingSearchRanking, not by this function.
 */
CREATE FUNCTION listing_normalized_fuzzy_score(document text, term text) RETURNS double precision
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
AS $$
    SELECT coalesce(min(word_similarity(token, document)), 0)::double precision
    FROM regexp_split_to_table(term, ' +') token WHERE token <> ''
$$;
COMMENT ON FUNCTION listing_normalized_fuzzy_score(text, text) IS 'Computes fuzzy query coverage without repeating Unicode normalization. Arguments: document is persisted normalized listing text; term is the normalized query. Returns the minimum pg_trgm word_similarity across non-empty query words, in [0, 1]. A missing or weak word lowers the entire score so one good match cannot hide it. An empty query returns 0; either argument NULL returns NULL. Title weighting and candidate thresholds are applied by ListingSearchRanking, not by this function.';
