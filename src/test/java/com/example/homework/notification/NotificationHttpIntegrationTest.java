package com.example.homework.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:notification_http_test;MODE=PostgreSQL")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class NotificationHttpIntegrationTest {

    private static final String BASE_PATH = "/api/notifications";
    private static final String RECIPIENT = "buyer@example.com";
    private static final String LISTED_RECIPIENT = "listed@example.com";
    private static final String PAYLOAD = "hello";
    private static final String EMAIL_COUNTER_NAME = "NOTIFICATION_EMAIL";
    private static final String SMS_COUNTER_NAME = "NOTIFICATION_SMS";
    private static final String PUSH_COUNTER_NAME = "NOTIFICATION_PUSH";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingTypeIsRejectedBeforeOpeningDispatch(String type) throws Exception {
        HttpResponse<String> response = send(type, RECIPIENT, PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        JsonNode problem = jsonMapper.readTree(response.body());
        assertThat(problem.path("detail").asString()).isEqualTo("Notification type is required.");

        List<NotificationResponse> records = history();
        assertThat(records).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingRecipientIsRejectedBeforeOpeningDispatch(String recipient) throws Exception {
        HttpResponse<String> response = send("EMAIL", recipient, PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        JsonNode problem = jsonMapper.readTree(response.body());
        assertThat(problem.path("detail").asString()).isEqualTo("Recipient is mandatory.");

        List<NotificationResponse> records = history();
        assertThat(records).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void missingPayloadIsSavedAsAnEmptyString(String payload) throws Exception {
        HttpResponse<String> response = send("EMAIL", RECIPIENT, payload);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());

        NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
        assertThat(sent.getPayload()).isEmpty();

        List<NotificationResponse> records = history();

        assertThat(records).singleElement().satisfies(saved -> {
            assertThat(saved.getId()).isEqualTo(sent.getId());
            assertThat(saved.getPayload()).isEmpty();
            assertThat(saved.getStatus()).isEqualTo(NotificationStatus.SENT);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL", "SMS", "PUSH"})
    void listedRecipientIsRejectedBeforeRecordingAnAttempt(String channel) throws Exception {
        jdbcTemplate.update(
                "insert into blocked_recipients (recipient, channel) values (?, ?)", LISTED_RECIPIENT, channel);

        HttpResponse<String> response = send(channel, " " + LISTED_RECIPIENT + " ", PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.FORBIDDEN.value());
        JsonNode problem = jsonMapper.readTree(response.body());
        assertThat(problem.path("detail").asString()).isEqualTo("Recipient is blocked.");

        List<NotificationResponse> records = history();
        assertThat(records).isEmpty();
    }

    @Test
    void recipientCanBeBlockedOnMultipleChannelsWithoutBlockingOthers() throws Exception {
        jdbcTemplate.update(
                "insert into blocked_recipients (recipient, channel) values (?, 'EMAIL'), (?, 'PUSH')",
                LISTED_RECIPIENT,
                LISTED_RECIPIENT);

        HttpResponse<String> email = send("EMAIL", LISTED_RECIPIENT, PAYLOAD);
        assertThat(email.statusCode()).isEqualTo(HttpStatus.FORBIDDEN.value());
        HttpResponse<String> push = send("PUSH", LISTED_RECIPIENT, PAYLOAD);
        assertThat(push.statusCode()).isEqualTo(HttpStatus.FORBIDDEN.value());
        HttpResponse<String> sms = send("SMS", LISTED_RECIPIENT, PAYLOAD);
        assertThat(sms.statusCode()).isEqualTo(HttpStatus.OK.value());

        List<NotificationResponse> records = history();
        assertThat(records).singleElement().satisfies(saved -> {
            assertThat(saved.getRecipient()).isEqualTo(LISTED_RECIPIENT);
            assertThat(saved.getType()).isEqualTo("SMS");
            assertThat(saved.getStatus()).isEqualTo(NotificationStatus.SENT);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"unlisted@example.com", "LISTED@example.com", "blocked-user@example.com"})
    void recipientWithoutAnExactBlacklistMatchCanDispatch(String recipient) throws Exception {
        jdbcTemplate.update("insert into blocked_recipients (recipient, channel) values (?, 'EMAIL')", LISTED_RECIPIENT);

        HttpResponse<String> response = send("EMAIL", recipient, PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
        assertThat(sent.getRecipient()).isEqualTo(recipient);
        assertThat(sent.getStatus()).isEqualTo(NotificationStatus.SENT);
    }

    @Test
    void fourthRecentAttemptIsRateLimitedOnlyForTheSameRecipientAndChannel() throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpResponse<String> response = send("EMAIL", RECIPIENT, PAYLOAD);
            assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        }

        HttpResponse<String> rejectedResponse = send("EMAIL", RECIPIENT, PAYLOAD);
        assertThat(rejectedResponse.statusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        JsonNode problem = jsonMapper.readTree(rejectedResponse.body());
        assertThat(problem.path("detail").asString()).isEqualTo("Recipient is rate-limited.");

        List<NotificationResponse> records = history();
        assertThat(records).hasSize(3).allSatisfy(saved -> {
            assertThat(saved.getRecipient()).isEqualTo(RECIPIENT);
            assertThat(saved.getStatus()).isEqualTo(NotificationStatus.SENT);
        });

        HttpResponse<String> sms = send("SMS", RECIPIENT, PAYLOAD);
        assertThat(sms.statusCode()).isEqualTo(HttpStatus.OK.value());
        HttpResponse<String> push = send("PUSH", RECIPIENT, PAYLOAD);
        assertThat(push.statusCode()).isEqualTo(HttpStatus.OK.value());
        HttpResponse<String> anotherRecipient = send("EMAIL", "another@example.com", PAYLOAD);
        assertThat(anotherRecipient.statusCode()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    void attemptOutsideTheRateLimitWindowStopsCountingButRemainsInHistory() throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpResponse<String> response = send("EMAIL", RECIPIENT, PAYLOAD);
            assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        }

        HttpResponse<String> rejectedResponse = send("EMAIL", RECIPIENT, PAYLOAD);
        assertThat(rejectedResponse.statusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());

        List<NotificationResponse> recordsBeforeRetry = history();
        long oldestAttemptId = recordsBeforeRetry.getLast().getId();
        int updatedRows = jdbcTemplate.update(
                "update notification_attempts set created_at = dateadd('minute', -2, current_timestamp) where id = ?",
                oldestAttemptId);
        assertThat(updatedRows).isEqualTo(1);

        HttpResponse<String> retry = send("EMAIL", RECIPIENT, PAYLOAD);

        assertThat(retry.statusCode()).isEqualTo(HttpStatus.OK.value());
        NotificationResponse sent = jsonMapper.readValue(retry.body(), NotificationResponse.class);
        assertThat(sent.getStatus()).isEqualTo(NotificationStatus.SENT);
        List<NotificationResponse> records = history();
        assertThat(records).hasSize(4)
                .extracting(NotificationResponse::getId)
                .contains(sent.getId(), oldestAttemptId);
    }

    @Test
    void successfulEmailDispatchResetsItsFailureCountBeforeTheCircuitOpens() throws Exception {
        for (int failure = 0; failure < 2; failure++) {
            HttpResponse<String> failedResponse = send("EMAIL", "error-user@example.com", "boom");
            assertThat(failedResponse.statusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        }

        List<NotificationResponse> recordsBeforeSuccess = history();
        NotificationResponse lastFailure = recordsBeforeSuccess.getFirst();
        assertThat(lastFailure.getFailureCount()).isEqualTo(2);
        Integer liveCountBeforeSuccess = readFailureCount(EMAIL_COUNTER_NAME);
        assertThat(liveCountBeforeSuccess).isEqualTo(2);

        HttpResponse<String> response = send("EMAIL", RECIPIENT, PAYLOAD);
        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
        assertThat(sent.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(sent.getFailureCount()).isZero();
        Integer liveCountAfterSuccess = readFailureCount(EMAIL_COUNTER_NAME);
        assertThat(liveCountAfterSuccess).isZero();

        HttpResponse<String> failedResponse = send("EMAIL", "error-user@example.com", "boom");
        assertThat(failedResponse.statusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());

        List<NotificationResponse> recordsAfterFailure = history();
        NotificationResponse latest = recordsAfterFailure.getFirst();
        assertThat(latest.getStatus()).isEqualTo(NotificationStatus.FAILED);
        assertThat(latest.getMessage()).isEqualTo("SMTP Timeout");
        assertThat(latest.getFailureCount()).isEqualTo(1);
        Integer liveCountAfterFailure = readFailureCount(EMAIL_COUNTER_NAME);
        assertThat(liveCountAfterFailure).isEqualTo(1);
    }

    @Test
    void attemptHistoryDoesNotControlWhetherTheCircuitBreakerOpens() throws Exception {
        HttpResponse<String> failure = send("EMAIL", "error-user@example.com", PAYLOAD);
        assertThat(failure.statusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        JsonNode problem = jsonMapper.readTree(failure.body());
        assertThat(problem.path("detail").asString()).isEqualTo("SMTP Timeout");

        List<NotificationResponse> previousAttempts = history();
        NotificationResponse previousFailure = previousAttempts.getFirst();
        assertThat(previousFailure.getFailureCount()).isEqualTo(1);
        int updatedRows = jdbcTemplate.update(
                "update notification_attempts set failure_count_snapshot = 3 where id = ?",
                previousFailure.getId());
        assertThat(updatedRows).isEqualTo(1);

        HttpResponse<String> response = send("EMAIL", RECIPIENT, PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
        assertThat(sent.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(sent.getFailureCount()).isZero();
    }

    @Test
    void notificationDeliveryUpdatesOnlyItsOwnFailureCounter() throws Exception {
        String otherCounter = "OTHER";
        int otherFailureCount = 3;
        jdbcTemplate.update(
                "insert into failure_counter (counter_name, consecutive_failure_count) values (?, ?)",
                otherCounter,
                otherFailureCount);

        HttpResponse<String> failure = send("EMAIL", "error-user@example.com", PAYLOAD);
        assertThat(failure.statusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());

        HttpResponse<String> success = send("SMS", RECIPIENT, PAYLOAD);
        assertThat(success.statusCode()).isEqualTo(HttpStatus.OK.value());

        Integer savedEmailFailureCount = readFailureCount(EMAIL_COUNTER_NAME);
        assertThat(savedEmailFailureCount).isEqualTo(1);
        Integer savedOtherFailureCount = readFailureCount(otherCounter);
        assertThat(savedOtherFailureCount).isEqualTo(otherFailureCount);
    }

    @Test
    void failureCounterRollsBackWhenAttemptOutcomeCannotBeSaved() throws Exception {
        jdbcTemplate.execute(
                "alter table notification_attempts add constraint reject_failed_attempt check (status <> 'FAILED')");

        HttpResponse<String> response = send("EMAIL", "error-user@example.com", PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        Integer failureCount = readFailureCount(EMAIL_COUNTER_NAME);
        assertThat(failureCount).isZero();

        List<NotificationResponse> records = history();
        assertThat(records).singleElement().satisfies(saved -> {
            assertThat(saved.getStatus()).isEqualTo(NotificationStatus.PENDING);
            assertThat(saved.getFailureCount()).isZero();
        });
    }

    @Test
    void databaseFailureAfterSuccessfulDispatchDoesNotIncrementTheCircuitBreakerCount() throws Exception {
        int existingFailureCount = 1;
        jdbcTemplate.update(
                "update failure_counter set consecutive_failure_count = ? where counter_name = ?",
                existingFailureCount,
                SMS_COUNTER_NAME);
        jdbcTemplate.execute(
                "alter table notification_attempts add constraint reject_sent_attempt check (status <> 'SENT')");

        HttpResponse<String> response = send("SMS", RECIPIENT, PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        Integer failureCount = readFailureCount(SMS_COUNTER_NAME);
        assertThat(failureCount).isEqualTo(existingFailureCount);

        List<NotificationResponse> records = history();
        assertThat(records).singleElement().satisfies(saved -> {
            assertThat(saved.getStatus()).isEqualTo(NotificationStatus.PENDING);
            assertThat(saved.getFailureCount()).isEqualTo(existingFailureCount);
        });
    }

    @Test
    void openEmailCircuitSkipsEmailButAllowsSmsAndPush() throws Exception {
        for (int failure = 0; failure < 3; failure++) {
            HttpResponse<String> failedResponse = send("EMAIL", "error-user@example.com", PAYLOAD);
            assertThat(failedResponse.statusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        }

        HttpResponse<String> invalidResponse = send("FAX", RECIPIENT, PAYLOAD);
        assertThat(invalidResponse.statusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());

        for (int skipped = 0; skipped < 4; skipped++) {
            HttpResponse<String> rejectedResponse = send("EMAIL", RECIPIENT, PAYLOAD);
            assertThat(rejectedResponse.statusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
            JsonNode problem = jsonMapper.readTree(rejectedResponse.body());
            assertThat(problem.path("detail").asString()).isEqualTo("Circuit breaker is open.");
        }

        HttpResponse<String> smsResponse = send("SMS", RECIPIENT, PAYLOAD);
        assertThat(smsResponse.statusCode()).isEqualTo(HttpStatus.OK.value());
        HttpResponse<String> pushResponse = send("PUSH", RECIPIENT, PAYLOAD);
        assertThat(pushResponse.statusCode()).isEqualTo(HttpStatus.OK.value());

        HttpResponse<String> rateLimitedResponse = send("EMAIL", "error-user@example.com", PAYLOAD);
        assertThat(rateLimitedResponse.statusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());

        List<NotificationResponse> records = history();
        assertThat(records).extracting(NotificationResponse::getStatus)
                .containsExactly(
                        NotificationStatus.SENT, NotificationStatus.SENT,
                        NotificationStatus.SKIPPED, NotificationStatus.SKIPPED,
                        NotificationStatus.SKIPPED, NotificationStatus.SKIPPED,
                        NotificationStatus.FAILED, NotificationStatus.FAILED, NotificationStatus.FAILED);
        assertThat(records).extracting(NotificationResponse::getType)
                .containsExactly("PUSH", "SMS", "EMAIL", "EMAIL", "EMAIL", "EMAIL", "EMAIL", "EMAIL", "EMAIL");

        List<NotificationResponse> skippedAttempts = records.subList(2, 6);
        assertThat(skippedAttempts).allSatisfy(skipped -> {
            assertThat(skipped.getRecipient()).isEqualTo(RECIPIENT);
            assertThat(skipped.getFailureCount()).isEqualTo(3);
            assertThat(skipped.getMessage()).isEqualTo("Circuit breaker OPEN via database state.");
        });

        List<NotificationResponse> failedAttempts = records.subList(6, records.size());
        assertThat(failedAttempts).extracting(NotificationResponse::getMessage)
                .containsOnly("SMTP Timeout");

        Integer emailFailureCount = readFailureCount(EMAIL_COUNTER_NAME);
        Integer smsFailureCount = readFailureCount(SMS_COUNTER_NAME);
        Integer pushFailureCount = readFailureCount(PUSH_COUNTER_NAME);
        assertThat(emailFailureCount).isEqualTo(3);
        assertThat(smsFailureCount).isZero();
        assertThat(pushFailureCount).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL", "SMS", "PUSH"})
    void validRequestIsRecordedAsSent(String type) throws Exception {
        HttpResponse<String> response = send(type, RECIPIENT, PAYLOAD);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
        JsonNode body = jsonMapper.readTree(response.body());
        assertThat(body.has("recipient")).isTrue();
        assertThat(body.has("target")).isFalse();
        assertThat(body.has("blocked")).isFalse();
        assertThat(body.has("dispatchCount")).isFalse();
        assertThat(body.path("status").asString()).isEqualTo("SENT");
        assertThat(sent.getRecipient()).isEqualTo(RECIPIENT);
        assertThat(sent.getId()).isPositive();
        assertThat(sent.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(sent.getFailureCount()).isZero();
        List<NotificationResponse> records = history();
        assertThat(records).singleElement().satisfies(saved -> {
            assertThat(saved.getId()).isEqualTo(sent.getId());
            assertThat(saved.getType()).isEqualTo(type);
            assertThat(saved.getRecipient()).isEqualTo(RECIPIENT);
            assertThat(saved.getPayload()).isEqualTo(PAYLOAD);
            assertThat(saved.getStatus()).isEqualTo(NotificationStatus.SENT);
        });
    }

    @Test
    @ResourceLock(Resources.LOCALE)
    void lowercaseEmailWorksWithATurkishDefaultLocale() throws Exception {
        Locale previousLocale = Locale.getDefault();
        Locale previousDisplayLocale = Locale.getDefault(Locale.Category.DISPLAY);
        Locale previousFormatLocale = Locale.getDefault(Locale.Category.FORMAT);

        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));

            HttpResponse<String> response = send("email", RECIPIENT, PAYLOAD);

            assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
            NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
            assertThat(sent.getType()).isEqualTo("EMAIL");
            assertThat(sent.getStatus()).isEqualTo(NotificationStatus.SENT);
        } finally {
            Locale.setDefault(previousLocale);
            Locale.setDefault(Locale.Category.DISPLAY, previousDisplayLocale);
            Locale.setDefault(Locale.Category.FORMAT, previousFormatLocale);
        }
    }

    @Test
    void historyReturnsAnEmptyArrayBeforeAnyDispatch() throws Exception {
        List<NotificationResponse> records = history();
        assertThat(records).isEmpty();
    }

    @Test
    void historyReturnsOnlyTheNewestTwentyDispatchesInDescendingOrder() throws Exception {
        List<Long> sentIds = new ArrayList<>();
        for (int attempt = 1; attempt <= 21; attempt++) {
            HttpResponse<String> response = send("EMAIL", "buyer-" + attempt + "@example.com", PAYLOAD);
            assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
            NotificationResponse sent = jsonMapper.readValue(response.body(), NotificationResponse.class);
            sentIds.add(sent.getId());
        }

        List<Long> expectedIds = sentIds.subList(1, sentIds.size()).reversed();
        List<NotificationResponse> records = history();

        assertThat(records).extracting(NotificationResponse::getId)
                .containsExactlyElementsOf(expectedIds);
    }

    @Test
    void latestReturnsAnEmptyBodyBeforeAnyDispatch() throws Exception {
        HttpResponse<String> response = get("/latest");

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.body()).isEmpty();
    }

    @Test
    void unsupportedTypeLeavesLatestAttemptAndHistoryUnchanged() throws Exception {
        HttpResponse<String> sentResponse = send("EMAIL", RECIPIENT, PAYLOAD);
        assertThat(sentResponse.statusCode()).isEqualTo(HttpStatus.OK.value());

        HttpResponse<String> unsupportedResponse = send("FAX", RECIPIENT, PAYLOAD);
        assertThat(unsupportedResponse.statusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        JsonNode problem = jsonMapper.readTree(unsupportedResponse.body());
        assertThat(problem.path("detail").asString()).isEqualTo("Unsupported type: FAX");

        HttpResponse<String> response = get("/latest");

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        NotificationResponse latest = jsonMapper.readValue(response.body(), NotificationResponse.class);
        NotificationResponse sent = jsonMapper.readValue(sentResponse.body(), NotificationResponse.class);
        assertThat(latest).usingRecursiveComparison().isEqualTo(sent);

        List<NotificationResponse> records = history();
        assertThat(records).singleElement().satisfies(saved ->
                assertThat(saved).usingRecursiveComparison().isEqualTo(sent));
        Integer failureCount = readFailureCount(EMAIL_COUNTER_NAME);
        assertThat(failureCount).isZero();
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = request(path).GET().build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(String type, String recipient, String payload) throws Exception {
        String body = jsonMapper.createObjectNode()
                .put("type", type)
                .put("recipient", recipient)
                .put("payload", payload)
                .toString();
        HttpRequest request = request("/send")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private List<NotificationResponse> history() throws Exception {
        HttpResponse<String> response = get("/history");
        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        return jsonMapper.readValue(response.body(), new TypeReference<>() {
        });
    }

    private Integer readFailureCount(String counterName) {
        return jdbcTemplate.queryForObject(
                "select consecutive_failure_count from failure_counter where counter_name = ?",
                Integer.class,
                counterName);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + BASE_PATH + path))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json");
    }
}
