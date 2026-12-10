package org.jahia.modules.formidable.engine.config.captcha;

import org.jahia.modules.formidable.engine.api.CaptchaSetup;
import org.jahia.modules.formidable.engine.config.ThemeLifecycle;
import org.jahia.modules.formidable.engine.config.common.ConfigurationValues;
import org.json.JSONObject;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The CAPTCHA theme read from {@code org.jahia.modules.formidable.captcha.cfg}: what the render filter hands
 * the page, whether verification is configured at all, and the verification itself against the provider's
 * endpoint (the submission pipeline's step 7).
 */
@Component(service = {CaptchaConfigService.class, CaptchaSetup.class}, configurationPid = CaptchaConfigService.PID, immediate = true)
@Designate(ocd = CaptchaConfig.class)
public class CaptchaConfigService implements CaptchaSetup {

    public static final String PID = "org.jahia.modules.formidable.captcha";

    /** Verification could not complete because of an infrastructure or provider-side technical failure. */
    public static class CaptchaVerificationException extends Exception {
        public CaptchaVerificationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Cloudflare Turnstile accepts an idempotency key, so a retried token is not refused as a duplicate. */
    private static final String TURNSTILE_HOST = "challenges.cloudflare.com";

    /** The HTTP client of a snapshot, which a failed request replaces, so a dead pooled connection is not reused. */
    private static final class ReplaceableClient {
        private final Supplier<HttpClient> factory;
        private final AtomicReference<HttpClient> client;

        ReplaceableClient(Supplier<HttpClient> factory) {
            this.factory = factory;
            this.client = new AtomicReference<>(factory.get());
        }

        HttpClient current() {
            return client.get();
        }

        /** Replaces the failed client, unless another request already did, and answers the client to use. */
        HttpClient replace(HttpClient failed) {
            HttpClient current = client.get();
            if (current != failed) {
                return current;
            }
            HttpClient fresh = factory.get();
            return client.compareAndSet(failed, fresh) ? fresh : client.get();
        }
    }

    /** The configuration that the getters serve, read once per change; only its client changes in between. */
    private record Snapshot(
            String siteKey,
            String secretKey,
            String scriptUrl,
            String widgetVar,
            String tokenField,
            URI verifyUri,
            Duration connectTimeout,
            Duration requestTimeout,
            ReplaceableClient httpClient
    ) {
        boolean verificationConfigured() {
            return isSet(siteKey) && isSet(secretKey) && verifyUri != null;
        }

        boolean widgetConfigured() {
            return isSet(siteKey) && isSet(scriptUrl) && isSet(widgetVar) && isSet(tokenField);
        }

        private static boolean isSet(String value) {
            return value != null && !value.isBlank();
        }
    }

    private static final Logger log = LoggerFactory.getLogger(CaptchaConfigService.class);

    private final Function<Duration, HttpClient> clientFactory;
    private final ThemeLifecycle<CaptchaConfig, Snapshot> lifecycle;

    public CaptchaConfigService() {
        this(ConfigurationValues::httpClient);
    }

    /** Builds each HTTP client with the given factory; for the tests. */
    CaptchaConfigService(Function<Duration, HttpClient> clientFactory) {
        this.clientFactory = clientFactory;
        this.lifecycle = new ThemeLifecycle<>(PID, CaptchaConfig.class, this::read);
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC, unbind = "unsetConfigurationAdmin")
    public void setConfigurationAdmin(ConfigurationAdmin admin) {
        lifecycle.setConfigurationAdmin(admin);
    }

    public void unsetConfigurationAdmin(ConfigurationAdmin admin) {
        lifecycle.unsetConfigurationAdmin(admin);
    }

    @Activate
    @Modified
    public void configure(CaptchaConfig config, Map<String, Object> properties) {
        lifecycle.configure(properties, config);
    }

    /** Reads the configuration into the snapshot the getters serve, no file behind it; public for the tests. */
    public void activate(CaptchaConfig config) {
        lifecycle.configure(null, config);
    }

    private Snapshot read(CaptchaConfig config) {
        Duration connectTimeout = ConfigurationValues.timeoutSeconds("captchaHttpConnectTimeoutSeconds",
                config.captchaHttpConnectTimeoutSeconds(), ConfigurationValues.DEFAULT_HTTP_CONNECT_TIMEOUT_SECONDS);
        Duration requestTimeout = ConfigurationValues.timeoutSeconds("captchaHttpRequestTimeoutSeconds",
                config.captchaHttpRequestTimeoutSeconds(), ConfigurationValues.DEFAULT_HTTP_REQUEST_TIMEOUT_SECONDS);
        Snapshot snapshot = new Snapshot(
                config.captchaSiteKey(),
                config.captchaSecretKey(),
                config.captchaScriptUrl(),
                config.captchaWidgetVar(),
                config.captchaTokenField(),
                parseVerifyUri(config.captchaVerifyUrl()),
                connectTimeout,
                requestTimeout,
                new ReplaceableClient(() -> clientFactory.apply(connectTimeout))
        );
        log.info("CaptchaConfigService configured: verification={}, widget={}, connectTimeout={}s, requestTimeout={}s",
                snapshot.verificationConfigured() ? "[set]" : "[missing]",
                snapshot.widgetConfigured() ? "[set]" : "[missing]",
                connectTimeout.toSeconds(),
                requestTimeout.toSeconds());
        return snapshot;
    }

    private static URI parseVerifyUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            log.warn("[CaptchaConfigService] Invalid captchaVerifyUrl '{}': malformed URI.", rawUrl);
            return null;
        }
        if (uri.getUserInfo() != null) {
            log.warn("[CaptchaConfigService] Invalid captchaVerifyUrl '{}': embedded credentials are not allowed.", rawUrl);
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            log.warn("[CaptchaConfigService] Invalid captchaVerifyUrl '{}': HTTPS is required.", rawUrl);
            return null;
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            log.warn("[CaptchaConfigService] Invalid captchaVerifyUrl '{}': hostname is missing.", rawUrl);
            return null;
        }
        return uri;
    }

    public String getCaptchaSiteKey()    { return lifecycle.current().siteKey(); }
    public String getCaptchaScriptUrl()  { return lifecycle.current().scriptUrl(); }
    public String getCaptchaWidgetVar()  { return lifecycle.current().widgetVar(); }
    public String getCaptchaTokenField() { return lifecycle.current().tokenField(); }
    public Duration getCaptchaHttpConnectTimeout() { return lifecycle.current().connectTimeout(); }
    public Duration getCaptchaHttpRequestTimeout() { return lifecycle.current().requestTimeout(); }

    public boolean isCaptchaVerificationConfigured() {
        return lifecycle.current().verificationConfigured();
    }

    public boolean isCaptchaWidgetConfigured() {
        return lifecycle.current().widgetConfigured();
    }

    @Override
    public boolean isComplete() {
        return isCaptchaWidgetConfigured() && isCaptchaVerificationConfigured();
    }

    /**
     * Verifies the CAPTCHA token against the provider's server-side endpoint.
     *
     * @param token    the token submitted by the client widget
     * @param remoteIp the client's IP address (optional but recommended)
     * @return true if the provider confirms the token is valid
     * @throws CaptchaVerificationException when verification cannot complete because of an
     *                                      infrastructure or provider-side technical failure
     */
    public boolean verifyCaptcha(String token, String remoteIp) throws CaptchaVerificationException {
        Snapshot snapshot = lifecycle.current();
        if (!snapshot.verificationConfigured()) {
            log.warn("CAPTCHA verification skipped: service is not configured.");
            return false;
        }
        if (token == null || token.isBlank()) {
            return false;
        }
        HttpRequest request = HttpRequest.newBuilder()
                .uri(snapshot.verifyUri())
                .timeout(snapshot.requestTimeout())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(snapshot, token, remoteIp)))
                .build();
        try {
            String responseBody = sendWithOneRetry(snapshot, request).body();
            boolean success = new JSONObject(responseBody).optBoolean("success", false);
            if (!success && log.isDebugEnabled()) {
                log.debug("CAPTCHA verification failed. Provider response: {}", responseBody);
            }
            return success;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CaptchaVerificationException(failure("interrupted", snapshot, e), e);
        } catch (IOException | RuntimeException e) {
            throw new CaptchaVerificationException(failure("failed", snapshot, e), e);
        }
    }

    /** The verification form; the idempotency key goes with the request, so the retry sends the same one. */
    private static String form(Snapshot snapshot, String token, String remoteIp) {
        StringBuilder form = new StringBuilder("secret=").append(encode(snapshot.secretKey()))
                .append("&response=").append(encode(token));
        if (remoteIp != null) {
            form.append("&remoteip=").append(encode(remoteIp));
        }
        if (isTurnstile(snapshot.verifyUri())) {
            form.append("&idempotency_key=").append(UUID.randomUUID());
        }
        return form.toString();
    }

    private static boolean isTurnstile(URI verifyUri) {
        return TURNSTILE_HOST.equalsIgnoreCase(verifyUri.getHost());
    }

    /**
     * Sends the request, and after an I/O failure replaces the client, since a connection a NAT or a load balancer
     * dropped in silence stays in the pool of the old one. The request goes once more on the new client when the
     * token stays valid for it: always for Turnstile, which gets an idempotency key, and otherwise only when the
     * connection failed, because the provider may already have used a token that it received.
     */
    private HttpResponse<String> sendWithOneRetry(Snapshot snapshot, HttpRequest request) throws IOException, InterruptedException {
        HttpClient client = snapshot.httpClient().current();
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException first) {
            URI verifyUri = snapshot.verifyUri();
            HttpClient fresh = snapshot.httpClient().replace(client);
            if (!isTurnstile(verifyUri) && !neverSent(first)) {
                throw first;
            }
            log.warn("CAPTCHA verification request failed ({}), retrying once on a new HTTP client (verifyUrl={}).", first, verifyUri);
            try {
                return fresh.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException | InterruptedException | RuntimeException second) {
                second.addSuppressed(first);
                throw second;
            }
        }
    }

    /** A failure to connect: the provider never received the token. */
    private static boolean neverSent(IOException failure) {
        return failure instanceof ConnectException || failure instanceof HttpConnectTimeoutException;
    }

    /** The message names the cause, so a log cut before its "Caused by:" still shows the network error. */
    private static String failure(String what, Snapshot snapshot, Exception cause) {
        return "CAPTCHA verification request " + what + " (verifyUrl=" + snapshot.verifyUri() + "): " + cause;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
