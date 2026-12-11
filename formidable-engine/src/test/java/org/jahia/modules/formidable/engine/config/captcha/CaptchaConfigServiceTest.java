package org.jahia.modules.formidable.engine.config.captcha;

import org.jahia.modules.formidable.engine.config.TestConfigs;
import org.jahia.modules.formidable.engine.config.captcha.CaptchaConfigService.CaptchaVerificationException;
import org.jahia.modules.formidable.engine.config.common.ConfigurationValues;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CaptchaConfigServiceTest {

    private static final Map<String, Object> CONFIGURED = Map.of(
            "captchaSiteKey", "site-key",
            "captchaSecretKey", "secret-key",
            "captchaScriptUrl", "https://captcha.example/api.js",
            "captchaWidgetVar", "captchaWidget",
            "captchaTokenField", "captcha-token",
            "captchaVerifyUrl", "https://challenges.cloudflare.com/turnstile/v0/siteverify");

    private static final Map<String, Object> RECAPTCHA = Map.of(
            "captchaSiteKey", "site-key",
            "captchaSecretKey", "secret-key",
            "captchaScriptUrl", "https://www.google.com/recaptcha/api.js",
            "captchaWidgetVar", "grecaptcha",
            "captchaTokenField", "g-recaptcha-response",
            "captchaVerifyUrl", "https://www.google.com/recaptcha/api/siteverify");

    private static CaptchaConfigService activated(Map<String, Object> values) {
        CaptchaConfigService service = new CaptchaConfigService();
        service.activate(TestConfigs.of(CaptchaConfig.class, values));
        return service;
    }

    @Test
    void theShippedFileAgreesWithTheDefinitionsDefaults() throws Exception {
        TestConfigs.assertShippedFileMatchesDefaults(CaptchaConfig.class, CaptchaConfigService.PID);
    }

    @Test
    void activateFallsBackToDefaultTimeoutsWhenConfiguredValuesAreInvalid() {
        // Verifies timeout hardening: zero or negative configured values fall back to module defaults.
        CaptchaConfigService service = activated(Map.of("captchaHttpConnectTimeoutSeconds", 0L, "captchaHttpRequestTimeoutSeconds", -1L));

        assertEquals(Duration.ofSeconds(ConfigurationValues.DEFAULT_HTTP_CONNECT_TIMEOUT_SECONDS), service.getCaptchaHttpConnectTimeout());
        assertEquals(Duration.ofSeconds(ConfigurationValues.DEFAULT_HTTP_REQUEST_TIMEOUT_SECONDS), service.getCaptchaHttpRequestTimeout());
    }

    @Test
    void activateExposesConfiguredHttpTimeouts() {
        // Verifies that explicit timeout values are exposed without modification.
        CaptchaConfigService service = activated(Map.of("captchaHttpConnectTimeoutSeconds", 7L, "captchaHttpRequestTimeoutSeconds", 11L));

        assertEquals(Duration.ofSeconds(7), service.getCaptchaHttpConnectTimeout());
        assertEquals(Duration.ofSeconds(11), service.getCaptchaHttpRequestTimeout());
    }

    @Test
    void activateReportsCaptchaConfigurationStateFromCurrentSnapshot() {
        // Verifies the public CAPTCHA configuration flags exposed by the service, and what the render filter reads.
        CaptchaConfigService service = activated(CONFIGURED);

        assertTrue(service.isCaptchaVerificationConfigured());
        assertTrue(service.isCaptchaWidgetConfigured());
        assertEquals("site-key", service.getCaptchaSiteKey());
        assertEquals("https://captcha.example/api.js", service.getCaptchaScriptUrl());
        assertEquals("captchaWidget", service.getCaptchaWidgetVar());
        assertEquals("captcha-token", service.getCaptchaTokenField());
    }

    @Test
    void neitherIsConfiguredAtTheDefaults() {
        // Verifies the fail-safe default: without keys, no verification and no widget — every submission of a
        // captcha form is then refused (FMDB-005), and nothing is injected in the page.
        CaptchaConfigService service = activated(Map.of());

        assertFalse(service.isCaptchaVerificationConfigured());
        assertFalse(service.isCaptchaWidgetConfigured());
    }

    @Test
    void activateRejectsCaptchaVerificationUrlWhenSchemeIsNotHttps() {
        // Verifies the CAPTCHA verification endpoint scheme guard: a non-HTTPS endpoint disables verification,
        // and so do embedded credentials or a missing host — the widget side is untouched.
        for (String url : new String[] {"http://challenges.cloudflare.com/turnstile/v0/siteverify", "https://user:pw@verify.example/x", "https:///x", "::bad"}) {
            Map<String, Object> values = new HashMap<>(CONFIGURED);
            values.put("captchaVerifyUrl", url);
            CaptchaConfigService service = activated(values);

            assertFalse(service.isCaptchaVerificationConfigured(), url);
            assertTrue(service.isCaptchaWidgetConfigured(), url);
        }
    }

    @Test
    void verifyCaptchaAnswersFalseWithoutACallWhenNotConfiguredOrWithoutAToken() throws Exception {
        // Verifies the two short-circuits of the verification: no configuration, no token — neither reaches the provider.
        assertFalse(activated(Map.of()).verifyCaptcha("token", "203.0.113.10"));
        assertFalse(activated(CONFIGURED).verifyCaptcha(" ", "203.0.113.10"));
    }

    @Test
    void verifyCaptchaAnswersTrueWhenTheProviderAcceptsTheToken() throws Exception {
        // Verifies the happy path: one call, the form carries the secret, the token and the client IP.
        HttpClient client = clientAnswering("{\"success\":true}");
        Clients clients = new Clients(client);

        assertTrue(activated(CONFIGURED, clients).verifyCaptcha("the-token", "203.0.113.10"));

        Map<String, String> form = form(sentRequests(client, 1).get(0));
        assertEquals("secret-key", form.get("secret"));
        assertEquals("the-token", form.get("response"));
        assertEquals("203.0.113.10", form.get("remoteip"));
        assertEquals(1, clients.built());
    }

    @Test
    void verifyCaptchaAnswersFalseWhenTheProviderRejectsTheToken() throws Exception {
        // Verifies that a rejected token is an answer, not a failure: no retry, no exception.
        HttpClient client = clientAnswering("{\"success\":false,\"error-codes\":[\"invalid-input-response\"]}");

        assertFalse(activated(CONFIGURED, new Clients(client)).verifyCaptcha("the-token", null));

        assertFalse(form(sentRequests(client, 1).get(0)).containsKey("remoteip"));
    }

    @Test
    void verifyCaptchaThrowsWhenTheProviderAnswersNoJson() throws Exception {
        // Verifies that an HTML error page, as a load balancer returns, is a technical failure and not a rejected token.
        HttpClient client = clientAnswering("<html><body>502 Bad Gateway</body></html>");
        CaptchaConfigService service = activated(CONFIGURED, new Clients(client));

        assertThrows(CaptchaVerificationException.class, () -> service.verifyCaptcha("the-token", null));
    }

    @Test
    void verifyCaptchaSendsTheIdempotencyKeyWhateverTheCaseOfTheTurnstileHost() throws Exception {
        // Verifies that the host match ignores case, as hostnames do.
        Map<String, Object> values = new HashMap<>(CONFIGURED);
        values.put("captchaVerifyUrl", "https://Challenges.Cloudflare.com/turnstile/v0/siteverify");
        HttpClient client = clientAnswering("{\"success\":true}");

        assertTrue(activated(values, new Clients(client)).verifyCaptcha("the-token", null));

        assertTrue(form(sentRequests(client, 1).get(0)).containsKey("idempotency_key"));
    }

    @Test
    void verifyCaptchaKeepsTheClientThatAnotherVerificationAlreadyReplaced() throws Exception {
        // Verifies that two verifications that fail on the same dead client build one new client, not two: the
        // second one to fail finds the client replaced and retries on it.
        AtomicReference<CaptchaConfigService> service = new AtomicReference<>();
        HttpClient dead = mock(HttpClient.class);
        when(dead.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenAnswer(call -> {
                    assertTrue(service.get().verifyCaptcha("other-token", null));
                    throw new IOException("Connection reset");
                })
                .thenThrow(new IOException("Connection reset"));
        HttpClient fresh = clientAnswering("{\"success\":true}");
        Clients clients = new Clients(dead, fresh);
        service.set(activated(CONFIGURED, clients));

        assertTrue(service.get().verifyCaptcha("the-token", null));

        sentRequests(fresh, 2);
        assertEquals(2, clients.built());
    }

    @Test
    void verifyCaptchaKeepsTheFirstFailureWhenTheRetryIsInterrupted() throws Exception {
        // Verifies that the first failure stays on the exception whatever ends the retry, so its trace is not lost.
        HttpClient dead = clientFailing(new IOException("Connection reset"));
        HttpClient interrupted = clientFailing(new InterruptedException());
        CaptchaConfigService service = activated(CONFIGURED, new Clients(dead, interrupted));

        CaptchaVerificationException e = assertThrows(CaptchaVerificationException.class,
                () -> service.verifyCaptcha("the-token", null));

        assertTrue(Thread.interrupted());
        assertEquals("Connection reset", e.getCause().getSuppressed()[0].getMessage());
    }

    @Test
    void verifyCaptchaRetriesOnceOnANewClientWithTheSameIdempotencyKey() throws Exception {
        // Verifies the recovery from a dead pooled connection: the second attempt runs on a new client, built on the
        // configured connect timeout, which then serves the next verification; Turnstile gets the same idempotency
        // key on both attempts.
        HttpClient dead = clientFailing(new IOException("Connection reset"));
        HttpClient fresh = clientAnswering("{\"success\":true}");
        Clients clients = new Clients(dead, fresh);
        Map<String, Object> values = new HashMap<>(CONFIGURED);
        values.put("captchaHttpConnectTimeoutSeconds", 7L);
        CaptchaConfigService service = activated(values, clients);

        assertTrue(service.verifyCaptcha("the-token", null));
        assertTrue(service.verifyCaptcha("next-token", null));

        String firstKey = form(sentRequests(dead, 1).get(0)).get("idempotency_key");
        List<HttpRequest> retried = sentRequests(fresh, 2);
        assertEquals(firstKey, UUID.fromString(form(retried.get(0)).get("idempotency_key")).toString());
        assertNotEquals(firstKey, form(retried.get(1)).get("idempotency_key"));
        assertEquals(List.of(Duration.ofSeconds(7), Duration.ofSeconds(7)), clients.connectTimeouts);
    }

    @Test
    void verifyCaptchaThrowsWithTheCauseInTheMessageWhenTheRetryFailsToo() throws Exception {
        // Verifies that two failures end the verification, and that the message names the cause, so a log cut
        // before "Caused by:" still tells a network failure from a provider one.
        HttpClient dead = clientFailing(new IOException("Connection reset"));
        HttpClient alsoDead = clientFailing(new ConnectException("Connection refused"));
        CaptchaConfigService service = activated(CONFIGURED, new Clients(dead, alsoDead));

        CaptchaVerificationException e = assertThrows(CaptchaVerificationException.class,
                () -> service.verifyCaptcha("the-token", null));

        assertTrue(e.getMessage().contains("java.net.ConnectException: Connection refused"), e.getMessage());
        assertEquals(1, e.getCause().getSuppressed().length);
        sentRequests(dead, 1);
        sentRequests(alsoDead, 1);
    }

    @Test
    void verifyCaptchaSendsNoIdempotencyKeyToAnotherProvider() throws Exception {
        // Verifies that the idempotency key is a Turnstile parameter only: another provider gets the plain form.
        Map<String, Object> values = new HashMap<>(CONFIGURED);
        values.put("captchaVerifyUrl", "https://www.google.com/recaptcha/api/siteverify");
        HttpClient client = clientAnswering("{\"success\":true}");

        assertTrue(activated(values, new Clients(client)).verifyCaptcha("the-token", null));

        assertFalse(form(sentRequests(client, 1).get(0)).containsKey("idempotency_key"));
    }

    @Test
    void verifyCaptchaDoesNotResendATokenWithoutAnIdempotencyKeyOnceItMayHaveReachedTheProvider() throws Exception {
        // Verifies that a timeout on reCAPTCHA is a technical failure, not a retry: the provider may have used the
        // token, and a resend would be refused as a duplicate. The next verification still runs on a new client.
        HttpClient dead = clientFailing(new HttpTimeoutException("request timed out"));
        HttpClient fresh = clientAnswering("{\"success\":true}");
        CaptchaConfigService service = activated(RECAPTCHA, new Clients(dead, fresh));

        CaptchaVerificationException e = assertThrows(CaptchaVerificationException.class,
                () -> service.verifyCaptcha("the-token", null));

        assertTrue(e.getMessage().contains("request timed out"), e.getMessage());
        assertTrue(service.verifyCaptcha("next-token", null));
        sentRequests(dead, 1);
        assertEquals("next-token", form(sentRequests(fresh, 1).get(0)).get("response"));
    }

    @Test
    void verifyCaptchaResendsATokenWithoutAnIdempotencyKeyWhenTheConnectionFailed() throws Exception {
        // Verifies that a failure to connect is retried for every provider: the request never left.
        for (IOException failure : new IOException[] {new ConnectException("Connection refused"), new HttpConnectTimeoutException("connect timed out")}) {
            HttpClient dead = clientFailing(failure);
            HttpClient fresh = clientAnswering("{\"success\":true}");

            assertTrue(activated(RECAPTCHA, new Clients(dead, fresh)).verifyCaptcha("the-token", null), failure.toString());

            sentRequests(dead, 1);
            sentRequests(fresh, 1);
        }
    }

    @Test
    void verifyCaptchaDoesNotRetryAnInterruptedRequestAndKeepsTheInterrupt() throws Exception {
        // Verifies that an interrupt ends the verification at once, as a technical failure, with the interrupt
        // flag set again for the caller.
        HttpClient client = clientFailing(new InterruptedException());
        Clients clients = new Clients(client);
        CaptchaConfigService service = activated(CONFIGURED, clients);

        CaptchaVerificationException e = assertThrows(CaptchaVerificationException.class,
                () -> service.verifyCaptcha("the-token", null));

        assertTrue(Thread.interrupted());
        assertTrue(e.getMessage().contains("interrupted"), e.getMessage());
        sentRequests(client, 1);
        assertEquals(1, clients.built());
    }

    private static CaptchaConfigService activated(Map<String, Object> values, Clients clients) {
        CaptchaConfigService service = new CaptchaConfigService(clients::next);
        service.activate(TestConfigs.of(CaptchaConfig.class, values));
        return service;
    }

    /** Hands out the given clients in order, one per build, and keeps the connect timeout of each build. */
    private static final class Clients {
        private final Deque<HttpClient> pending;
        private final List<Duration> connectTimeouts = new ArrayList<>();

        Clients(HttpClient... clients) {
            this.pending = new ArrayDeque<>(List.of(clients));
        }

        HttpClient next(Duration connectTimeout) {
            connectTimeouts.add(connectTimeout);
            return pending.removeFirst();
        }

        int built() {
            return connectTimeouts.size();
        }
    }

    @SuppressWarnings("unchecked")
    private static HttpClient clientAnswering(String json) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.body()).thenReturn(json);
        HttpClient client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        return client;
    }

    private static HttpClient clientFailing(Exception failure) throws Exception {
        HttpClient client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenThrow(failure);
        return client;
    }

    @SuppressWarnings("unchecked")
    private static List<HttpRequest> sentRequests(HttpClient client, int count) throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(count)).send(captor.capture(), any(HttpResponse.BodyHandler.class));
        return captor.getAllValues();
    }

    /** The decoded fields of the form the request sends. */
    private static Map<String, String> form(HttpRequest request) {
        Map<String, String> fields = new HashMap<>();
        for (String pair : body(request).split("&")) {
            String[] parts = pair.split("=", 2);
            fields.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return fields;
    }

    private static String body(HttpRequest request) {
        StringBuilder text = new StringBuilder();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                text.append(StandardCharsets.UTF_8.decode(item));
            }

            @Override
            public void onError(Throwable throwable) {
                throw new IllegalStateException(throwable);
            }

            @Override
            public void onComplete() {
                // The body is read whole once the publisher completes.
            }
        });
        return text.toString();
    }
}
