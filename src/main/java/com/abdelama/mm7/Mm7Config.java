package com.abdelama.mm7;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.Properties;

/**
 * Connection and VASP settings used by {@link Mm7Client}.
 *
 * <p>Build one with {@link #builder(URI)} or load one from properties with {@link #fromProperties(Properties)}.
 * Optional string settings are {@code null} when unset; the matching MM7 element is then left out of the request.
 *
 * @param endpoint        MMSC MM7 endpoint URL
 * @param username        HTTP basic-auth user name, or {@code null} for no authentication
 * @param password        HTTP basic-auth password
 * @param vaspId          {@code VASPID} sent in {@code SenderIdentification}
 * @param vasId           {@code VASID} sent in {@code SenderIdentification}
 * @param senderAddress   {@code SenderAddress} (a number, or an e-mail address if it contains {@code @})
 * @param accessNumber    operator-specific {@code AccessNumber} element (not part of the 3GPP schema)
 * @param serviceCode     {@code ServiceCode} used by the operator for billing
 * @param chargedParty    {@code ChargedParty} ({@code Sender}, {@code Recipient}, {@code Both}, {@code Neither}, {@code ThirdParty})
 * @param chargedPartyId  {@code ChargedPartyID}, used when the charged party is a third party
 * @param namespace       MM7 schema namespace; must match {@code mm7Version}
 * @param mm7Version      {@code MM7Version} value
 * @param deliveryReport  whether to request a delivery report
 * @param readReply       whether to request a read reply
 * @param timeout         connect and request timeout
 */
public record Mm7Config(
        URI endpoint,
        String username,
        String password,
        String vaspId,
        String vasId,
        String senderAddress,
        String accessNumber,
        String serviceCode,
        String chargedParty,
        String chargedPartyId,
        String namespace,
        String mm7Version,
        boolean deliveryReport,
        boolean readReply,
        Duration timeout) {

    /** 3GPP TS 23.140 Release 6 MM7 schema namespace. */
    public static final String DEFAULT_NAMESPACE =
            "http://www.3gpp.org/ftp/Specs/archive/23_series/23.140/schema/REL-6-MM7-1-0";
    /** MM7 version that corresponds to {@link #DEFAULT_NAMESPACE}. */
    public static final String DEFAULT_MM7_VERSION = "6.3.0";
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    public Mm7Config {
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(mm7Version, "mm7Version");
        Objects.requireNonNull(timeout, "timeout");
        String scheme = endpoint.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || endpoint.getHost() == null) {
            throw new IllegalArgumentException("MMSC endpoint must be an http:// or https:// URL: " + endpoint);
        }
        username = blankToNull(username);
        password = blankToNull(password);
        vaspId = blankToNull(vaspId);
        vasId = blankToNull(vasId);
        senderAddress = blankToNull(senderAddress);
        accessNumber = blankToNull(accessNumber);
        serviceCode = blankToNull(serviceCode);
        chargedParty = blankToNull(chargedParty);
        chargedPartyId = blankToNull(chargedPartyId);
    }

    /** Hide the password from logs and exception messages. */
    @Override
    public String toString() {
        return "Mm7Config[endpoint=" + endpoint + ", username=" + username
                + ", password=" + (password == null ? null : "****")
                + ", vaspId=" + vaspId + ", vasId=" + vasId + ", senderAddress=" + senderAddress
                + ", accessNumber=" + accessNumber + ", serviceCode=" + serviceCode
                + ", chargedParty=" + chargedParty + ", chargedPartyId=" + chargedPartyId
                + ", namespace=" + namespace + ", mm7Version=" + mm7Version
                + ", deliveryReport=" + deliveryReport + ", readReply=" + readReply + ", timeout=" + timeout + "]";
    }

    public static Builder builder(URI endpoint) {
        return new Builder(endpoint);
    }

    /**
     * Read settings from properties. Recognised keys (all but {@code mmsc-url} optional):
     *
     * <pre>
     * mmsc-url, mmsc-username, mmsc-password, vasp-id, vas-id, sender-address, access-number,
     * service-code, charged-party, charged-party-id, mm7-namespace, mm7-version,
     * delivery-report, read-reply, timeout-seconds
     * </pre>
     *
     * @throws IllegalArgumentException if {@code mmsc-url} is missing or a value is malformed
     */
    public static Mm7Config fromProperties(Properties p) {
        String url = blankToNull(p.getProperty("mmsc-url"));
        if (url == null) {
            throw new IllegalArgumentException("mmsc-url is not set");
        }
        URI endpoint;
        try {
            endpoint = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("mmsc-url is not a valid URL: " + url, e);
        }
        Builder b = builder(endpoint)
                .credentials(p.getProperty("mmsc-username"), p.getProperty("mmsc-password"))
                .vaspId(p.getProperty("vasp-id"))
                .vasId(p.getProperty("vas-id"))
                .senderAddress(p.getProperty("sender-address"))
                .accessNumber(p.getProperty("access-number"))
                .serviceCode(p.getProperty("service-code"))
                .chargedParty(p.getProperty("charged-party"))
                // "charged-party-ID" is the spelling used by older config files
                .chargedPartyId(p.getProperty("charged-party-id", p.getProperty("charged-party-ID")))
                .deliveryReport(bool(p, "delivery-report", true))
                .readReply(bool(p, "read-reply", true));
        String ns = blankToNull(p.getProperty("mm7-namespace"));
        if (ns != null) {
            b.namespace(ns.trim());
        }
        String version = blankToNull(p.getProperty("mm7-version"));
        if (version != null) {
            b.mm7Version(version.trim());
        }
        String timeout = blankToNull(p.getProperty("timeout-seconds"));
        if (timeout != null) {
            try {
                b.timeout(Duration.ofSeconds(Long.parseLong(timeout.trim())));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("timeout-seconds is not a number: " + timeout, e);
            }
        }
        return b.build();
    }

    private static boolean bool(Properties p, String key, boolean defaultValue) {
        String v = blankToNull(p.getProperty(key));
        if (v == null) {
            return defaultValue;
        }
        return switch (v.trim().toLowerCase()) {
            case "true", "yes", "1" -> true;
            case "false", "no", "0" -> false;
            default -> throw new IllegalArgumentException(key + " must be true or false, got: " + v);
        };
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Builder for {@link Mm7Config}. */
    public static final class Builder {
        private final URI endpoint;
        private String username;
        private String password;
        private String vaspId;
        private String vasId;
        private String senderAddress;
        private String accessNumber;
        private String serviceCode;
        private String chargedParty;
        private String chargedPartyId;
        private String namespace = DEFAULT_NAMESPACE;
        private String mm7Version = DEFAULT_MM7_VERSION;
        private boolean deliveryReport = true;
        private boolean readReply = true;
        private Duration timeout = DEFAULT_TIMEOUT;

        private Builder(URI endpoint) {
            this.endpoint = endpoint;
        }

        public Builder credentials(String username, String password) {
            this.username = username;
            this.password = password;
            return this;
        }

        public Builder vaspId(String vaspId) {
            this.vaspId = vaspId;
            return this;
        }

        public Builder vasId(String vasId) {
            this.vasId = vasId;
            return this;
        }

        public Builder senderAddress(String senderAddress) {
            this.senderAddress = senderAddress;
            return this;
        }

        public Builder accessNumber(String accessNumber) {
            this.accessNumber = accessNumber;
            return this;
        }

        public Builder serviceCode(String serviceCode) {
            this.serviceCode = serviceCode;
            return this;
        }

        public Builder chargedParty(String chargedParty) {
            this.chargedParty = chargedParty;
            return this;
        }

        public Builder chargedPartyId(String chargedPartyId) {
            this.chargedPartyId = chargedPartyId;
            return this;
        }

        public Builder namespace(String namespace) {
            this.namespace = namespace;
            return this;
        }

        public Builder mm7Version(String mm7Version) {
            this.mm7Version = mm7Version;
            return this;
        }

        public Builder deliveryReport(boolean deliveryReport) {
            this.deliveryReport = deliveryReport;
            return this;
        }

        public Builder readReply(boolean readReply) {
            this.readReply = readReply;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Mm7Config build() {
            return new Mm7Config(endpoint, username, password, vaspId, vasId, senderAddress, accessNumber,
                    serviceCode, chargedParty, chargedPartyId, namespace, mm7Version, deliveryReport, readReply,
                    timeout);
        }
    }
}
