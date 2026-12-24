package com.indiaai.tomato.payments;

import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/** Proves that a request comes from the payment provider and was signed just now. See SPEC-0006. */
@Component
@EnableConfigurationProperties(PaymentProperties.class)
class WebhookSignature {

    static final String HEADER = "X-Signature";

    private static final long MAX_SECONDS_FROM_NOW = 300;
    // A provider sends several while it changes its secret. The limit bounds the work per request.
    private static final int MAX_SIGNATURES = 5;
    private static final Pattern UNIX_SECONDS = Pattern.compile("[0-9]{1,12}");
    private static final Pattern SHA_256_HEX = Pattern.compile("[0-9a-fA-F]{64}");
    private static final String ALGORITHM = "HmacSHA256";

    private static final Logger log = LoggerFactory.getLogger(WebhookSignature.class);

    private record Header(String time, List<byte[]> signatures) {}

    private final SecretKeySpec key;
    private final Clock clock;

    WebhookSignature(PaymentProperties properties, Clock clock) {
        this.key =
                new SecretKeySpec(
                        properties.webhookSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.clock = clock;
    }

    /**
     * Returns the signature in small hex letters. The body must be the received bytes, not JSON
     * written again.
     */
    String verify(String headerOrNull, byte[] body) {
        Header header = parse(headerOrNull);
        byte[] expected = sign(header.time(), body);
        // isEqual takes the same time wherever the first difference is.
        if (header.signatures().stream()
                .noneMatch(given -> MessageDigest.isEqual(given, expected))) {
            throw refusal("wrong signature");
        }
        // Both directions: a time in the future would keep a recorded request valid until then.
        long distance = Math.abs(clock.instant().getEpochSecond() - Long.parseLong(header.time()));
        if (distance > MAX_SECONDS_FROM_NOW) {
            throw refusal("signed " + distance + " seconds from now");
        }
        return HexFormat.of().formatHex(expected);
    }

    private static Header parse(String headerOrNull) {
        if (headerOrNull == null) {
            throw refusal("no signature header");
        }
        String time = null;
        List<byte[]> signatures = new ArrayList<>();
        for (String part : headerOrNull.split(",", -1)) {
            String[] pair = part.strip().split("=", 2);
            String value = pair.length == 2 ? pair[1] : "";
            switch (pair[0]) {
                case "t" -> {
                    // With two times, a proxy and this application could each trust another one.
                    if (time != null || !UNIX_SECONDS.matcher(value).matches()) {
                        throw refusal("malformed or repeated time");
                    }
                    time = value;
                }
                case "v1" -> {
                    if (signatures.size() == MAX_SIGNATURES
                            || !SHA_256_HEX.matcher(value).matches()) {
                        throw refusal("malformed or too many signatures");
                    }
                    signatures.add(HexFormat.of().parseHex(value));
                }
                default -> {
                    // Other names are not signed, so they must not matter.
                }
            }
        }
        if (time == null || signatures.isEmpty()) {
            throw refusal("time or signature missing");
        }
        return new Header(time, signatures);
    }

    private byte[] sign(String time, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update((time + ".").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(body);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(ALGORITHM + " is part of every Java", exception);
        }
    }

    /** Only the log names the cause. The answer must not tell a forger which part was right. */
    private static ApiException refusal(String cause) {
        log.warn("Payment event refused: {}", cause);
        return new ApiException(ErrorCode.INVALID_SIGNATURE);
    }
}
