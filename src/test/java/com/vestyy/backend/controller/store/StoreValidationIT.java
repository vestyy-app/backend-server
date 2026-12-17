package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.user.AccountType;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

class StoreValidationIT extends AbstractControllerTest {
    @Autowired
    JdbcTemplate jdbc;

    private UUID storeId;
    private String original;

    @BeforeEach
    void createStoreWithOpeningHours() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        original = mockMvc.perform(post("/api/account/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shopName":"Original store","includeOpeningHours":true,
                                 "openingHours":{"MONDAY":{"enabled":true,"opensAt":"09:00","closesAt":"17:00"}}}
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        storeId = UUID.fromString(objectMapper.readTree(original).get("id").asText());
    }

    static Stream<Arguments> invalidSchedules() {
        String open = "{\"enabled\":true,\"opensAt\":\"09:00\",\"closesAt\":\"17:00\"}";
        return Stream.of(
                Arguments.of("unknown weekday", "{\"FUNDAY\":" + open + "}"),
                Arguments.of("blank weekday", "{\"\":" + open + "}"),
                Arguments.of("case-insensitive duplicate weekday", "{\"MONDAY\":" + open + ",\"monday\":" + open + "}"),
                Arguments.of("missing opening time", "{\"MONDAY\":{\"enabled\":true,\"closesAt\":\"17:00\"}}"),
                Arguments.of("missing closing time", "{\"MONDAY\":{\"enabled\":true,\"opensAt\":\"09:00\"}}"),
                Arguments.of(
                        "equal opening and closing times",
                        "{\"MONDAY\":{\"enabled\":true,\"opensAt\":\"09:00\",\"closesAt\":\"09:00\"}}"),
                Arguments.of(
                        "closing before opening",
                        "{\"MONDAY\":{\"enabled\":true,\"opensAt\":\"17:00\",\"closesAt\":\"09:00\"}}"),
                Arguments.of(
                        "invalid time of day",
                        "{\"MONDAY\":{\"enabled\":true,\"opensAt\":\"25:00\",\"closesAt\":\"17:00\"}}"),
                Arguments.of("null day hours", "{\"MONDAY\":null}"),
                Arguments.of("no open days", "{\"MONDAY\":{\"enabled\":false}}"),
                Arguments.of("empty schedule", "{}"),
                Arguments.of("null schedule", "null"));
    }

    @ParameterizedTest(name = "rejects {0} on create and update without side effects")
    @MethodSource("invalidSchedules")
    void invalidOpeningHoursCannotCreateOrPartiallyUpdateAStore(String reason, String schedule) throws Exception {
        Map<String, Integer> before = rowCounts();
        String payload =
                "{\"shopName\":\"Rejected change\",\"includeOpeningHours\":true,\"openingHours\":" + schedule + "}";
        mockMvc.perform(post("/api/account/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
        assertThat(rowCounts()).as(reason + " must not create store data").isEqualTo(before);
        mockMvc.perform(put("/api/account/stores/{id}", storeId)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
        String persisted = mockMvc.perform(
                        get("/api/account/stores/{id}", storeId).with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(persisted))
                .as(reason + " must preserve the entire original store")
                .isEqualTo(objectMapper.readTree(original));
        assertThat(rowCounts())
                .as(reason + " must not alter permissions, hours, or audit history")
                .isEqualTo(before);
    }

    @Test
    void validMixedCaseWeekdaysAreNormalizedAndClosedDayTimesAreCleared() throws Exception {
        mockMvc.perform(put("/api/account/stores/{id}", storeId)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shopName":"Valid hours","includeOpeningHours":true,"openingHours":{
                                  "mOnDaY":{"enabled":true,"opensAt":"00:00","closesAt":"23:59"},
                                  "THURSDAY":{"enabled":false,"opensAt":"17:00","closesAt":"09:00"}}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openingHours.monday.enabled").value(true))
                .andExpect(jsonPath("$.openingHours.thursday.enabled").value(false))
                .andExpect(jsonPath("$.openingHours.thursday.opensAt").doesNotExist())
                .andExpect(jsonPath("$.openingHours.thursday.closesAt").doesNotExist());
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM store_opening_hours WHERE store_id=? AND day_of_week='MONDAY' AND enabled=true",
                        Integer.class,
                        storeId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM store_opening_hours WHERE store_id=? AND day_of_week='THURSDAY' AND enabled=false AND opens_at IS NULL AND closes_at IS NULL",
                        Integer.class,
                        storeId))
                .isEqualTo(1);
    }

    @Test
    void disablingOpeningHoursClearsTheScheduleAndIgnoresHiddenWeekdayDrafts() throws Exception {
        mockMvc.perform(put("/api/account/stores/{id}", storeId)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shopName":"No hours","includeOpeningHours":false,"openingHours":{
                                  "FUNDAY":{"enabled":true,"opensAt":"09:00","closesAt":"17:00"}}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.includeOpeningHours").value(false))
                .andExpect(jsonPath("$.openingHours").isEmpty());
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM store_opening_hours WHERE store_id=?", Integer.class, storeId))
                .isZero();
    }

    private Map<String, Integer> rowCounts() {
        return Map.of(
                "stores",
                jdbc.queryForObject("SELECT COUNT(*) FROM stores", Integer.class),
                "hours",
                jdbc.queryForObject("SELECT COUNT(*) FROM store_opening_hours", Integer.class),
                "permissions",
                jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class),
                "activity",
                jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Integer.class));
    }
}
