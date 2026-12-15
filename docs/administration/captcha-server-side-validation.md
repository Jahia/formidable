# CAPTCHA Server-side Validation

The captcha integration covers both the front-end widget (rendering + token collection) and server-side token verification.

## Configuration

CAPTCHA is configured globally in `org.jahia.modules.formidable.captcha.cfg`, one of the five [configuration files](configuration.md) (or through the provisioning API with the PID `org.jahia.modules.formidable.captcha`). No JCR node is needed.

| Property | Description |
|---|---|
| `captchaSiteKey` | Public key — used by the front-end widget |
| `captchaScriptUrl` | Provider JS API URL — injected in the page to render the widget |
| `captchaWidgetVar` | Name of the global `window` object exposed by the provider script (e.g. `turnstile`, `hcaptcha`, `grecaptcha`) |
| `captchaTokenField` | Name of the hidden form field auto-injected by the widget (e.g. `cf-turnstile-response`) |
| `captchaVerifyUrl` | Provider siteverify endpoint — used for server-side verification |
| `captchaSecretKey` | Secret key — used for server-side verification, never exposed to the client |
| `captchaHttpConnectTimeoutSeconds` | Server-side connect timeout to the provider. Also used client-side as the maximum time to wait for the provider script to expose the widget API before giving up rendering (some scripts, like Google's `api.js`, expose `render` asynchronously after a second script loads) |
| `captchaHttpRequestTimeoutSeconds` | Server-side timeout of one verification request. A failed request can be sent once more (see [How verification works](#how-verification-works)), so a verification can take up to twice the connect and request timeouts |

To enable CAPTCHA on a form, apply the `fmdbmix:captcha` mixin to the `fmdb:form` node.
This author-facing mixin extends `fmdbmix:captchaProtectedForm`.

The widget shows in preview and live. In edit mode the Page Builder shows a **Captcha enabled** line in its
place and loads no provider script ([Class hooks](../styling/class-hooks.md#captcha-and-sign-in-edit-mode)).
While the settings above are not all set — the widget's or the verification's — that line turns into a
warning: the form cannot be sent, and the contributor is told to inform you; the engine log names the
settings missing, and the submission pipeline refuses every submission meanwhile (`FMDB-005`).

---

## When is the token verified server-side?

When CAPTCHA is enabled on the form, the submission pipeline verifies the token before
any byte of the body is read and before any action runs. The only checks ahead of it are
the zero-read gates (content type, routing params, size guard, form resolution,
read-only maintenance, authentication): a submission rejected by one of those — FMDB-014
during maintenance, for instance — is refused without the token ever being verified.

---

## How verification works

`FormSubmissionPipeline.verifyCaptcha(...)` runs in the submission pipeline. It:

1. Checks that the form carries `fmdbmix:captchaProtectedForm`
2. Reads the `X-Formidable-Captcha-Token` request header
3. Calls `CaptchaConfigService.verifyCaptcha(token, remoteAddr)`
4. `CaptchaConfigService` reads `captchaSecretKey` and `captchaVerifyUrl` from its configuration file
5. It POSTs to `captchaVerifyUrl` with `secret` + `response` + optional `remoteip`.
   For Cloudflare Turnstile it also sends an `idempotency_key`, a random UUID for
   each verification
6. After a network failure, it builds a new HTTP client, which replaces the old
   one, so a connection that a NAT or a load balancer dropped is not reused. It
   sends the same request once more on the new client: always for Turnstile,
   whose idempotency key keeps the token valid for the second request, and for
   the other providers only when the connection failed, because they may already
   have used a token they received
7. If the provider rejects the submitted token, the pipeline stops with `FMDB-006` / HTTP 400
8. If server-side verification cannot complete because of a technical failure
   (for example timeout, DNS failure, network error, or provider outage), the
   pipeline stops with `FMDB-500` / HTTP 500

## Token field names (auto-injected by the widget)

| Provider | Widget's native hidden field |
|---|---|
| Cloudflare Turnstile | `cf-turnstile-response` |
| hCaptcha | `h-captcha-response` |
| Google reCAPTCHA v2 | `g-recaptcha-response` |

The token does NOT travel in the POST body: the submit hook reads it, deletes the
widget's native field from `FormData`, and sends it in the `X-Formidable-Captcha-Token`
header — the field name above is only what the module configures as `captchaTokenField`
so the hook knows which field to strip.

## Verification endpoints

| Provider | Endpoint |
|---|---|
| Cloudflare Turnstile | `https://challenges.cloudflare.com/turnstile/v0/siteverify` |
| hCaptcha | `https://hcaptcha.com/siteverify` |
| Google reCAPTCHA v2 | `https://www.google.com/recaptcha/api/siteverify` |

All three share the same request shape (`secret` + `response` + optional `remoteip`) and the same `{ "success": boolean }` response. Only the request to Turnstile also carries `idempotency_key`.

---

## Error codes (Turnstile)

| Code | Meaning |
|---|---|
| `missing-input-secret` | Secret key not provided |
| `invalid-input-secret` | Secret key is invalid |
| `missing-input-response` | Token not provided |
| `invalid-input-response` | Token is malformed or expired |
| `timeout-or-duplicate` | Token already used or expired (300 s limit) |
