package com.mockwallet.webhook.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * SSRF guard for merchant webhook URLs. The URL is typed by a merchant but fetched by OUR server,
 * which can reach things the merchant cannot (cloud metadata 169.254.169.254, Redis on localhost,
 * admin panels on 10.x). Every address the host resolves to must be public.
 *
 * It runs twice: at registration, and again right before EVERY delivery. Checking only at
 * registration is defeated by DNS rebinding: the attacker's DNS answers a public IP while we
 * validate, then switches the same name to 127.0.0.1 (TTL 0) before we send. The send-time check
 * resolves through the JVM DNS cache (networkaddress.cache.ttl, 30 s by default), and HttpClient
 * connects milliseconds later through that same cache, so it uses the addresses just checked.
 * A production setup would add an egress proxy that enforces the same rule on the socket itself.
 *
 * Redirects are never followed by the dispatcher (a public URL could 302 to an internal one).
 */
@Component
public class WebhookUrlGuard {

    static final int MAX_URL_LENGTH = 2048;

    /** Seam for tests (simulated DNS answers); production uses InetAddress.getAllByName. */
    @FunctionalInterface
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final boolean allowHttp;
    private final Set<String> exemptHosts;
    private final HostResolver resolver;

    @Autowired
    public WebhookUrlGuard(WebhookProperties properties) {
        this(properties.allowHttp(), Set.copyOf(properties.ssrfExemptHosts()), InetAddress::getAllByName);
    }

    WebhookUrlGuard(boolean allowHttp, Set<String> exemptHosts, HostResolver resolver) {
        this.allowHttp = allowHttp;
        this.exemptHosts = exemptHosts;
        this.resolver = resolver;
    }

    /** At registration (DNS lookup: call it OUTSIDE any DB transaction). */
    public URI validateForRegistration(String url) {
        return check(url);
    }

    /** Right before each delivery: the name may point somewhere else now (DNS rebinding). */
    public URI validateBeforeSend(String url) {
        return check(url);
    }

    private URI check(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_URL_LENGTH) {
            throw new WebhookUrlRejectedException("URL is required (at most " + MAX_URL_LENGTH + " characters)");
        }
        URI uri;
        try {
            uri = new URI(raw.trim());
        } catch (URISyntaxException e) {
            throw new WebhookUrlRejectedException("Not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(allowHttp && scheme.equals("http"))) {
            throw new WebhookUrlRejectedException("URL must use https");
        }
        if (uri.getRawUserInfo() != null) {
            throw new WebhookUrlRejectedException("URL must not contain credentials");
        }
        if (uri.getRawFragment() != null) {
            throw new WebhookUrlRejectedException("URL must not contain a fragment");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new WebhookUrlRejectedException("URL must have a host name");
        }
        if (exemptHosts.contains(host)) {
            return uri;   // tests only (app.webhook.ssrf-exempt-hosts), empty in every real environment
        }
        String lookup = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(lookup);
        } catch (UnknownHostException e) {
            throw new WebhookUrlRejectedException("Host name cannot be resolved");
        }
        if (addresses == null || addresses.length == 0) {
            throw new WebhookUrlRejectedException("Host name cannot be resolved");
        }
        for (InetAddress a : addresses) {
            if (!isPublic(a)) {
                // Every address must be public: HttpClient may connect to any of them.
                throw new WebhookUrlRejectedException("Host resolves to a private, loopback or reserved address");
            }
        }
        return uri;
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;   // 0.0.0.0/::, 127/8 ::1, 169.254/16 fe80::/10, 10/8 172.16/12 192.168/16 fec0::/10
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            return isPublicV4(b);
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) {
                return false;   // fc00::/7 unique local
            }
            if (isEmbeddedV4(b)) {   // ::ffff:a.b.c.d, ::a.b.c.d, 64:ff9b::a.b.c.d (NAT64)
                return isPublicV4(new byte[] {b[12], b[13], b[14], b[15]});
            }
            return true;
        }
        return false;
    }

    private static boolean isPublicV4(byte[] b) {
        int o0 = b[0] & 0xff;
        int o1 = b[1] & 0xff;
        int o2 = b[2] & 0xff;
        return !(o0 == 0                                      // 0.0.0.0/8 "this network"
                || o0 == 10 || o0 == 127                      // private, loopback
                || (o0 == 169 && o1 == 254)                   // link-local, cloud metadata
                || (o0 == 172 && (o1 & 0xf0) == 16)           // 172.16/12
                || (o0 == 192 && o1 == 168)                   // 192.168/16
                || (o0 == 100 && (o1 & 0xc0) == 64)           // 100.64/10 carrier-grade NAT
                || (o0 == 192 && o1 == 0 && o2 == 0)          // 192.0.0.0/24 IETF protocol assignments
                || (o0 == 198 && (o1 == 18 || o1 == 19))      // 198.18/15 benchmarking
                || o0 >= 224);                                // multicast, 240/4 reserved, broadcast
    }

    private static boolean isEmbeddedV4(byte[] b) {
        boolean firstTenZero = true;
        for (int i = 0; i < 10; i++) {
            firstTenZero &= b[i] == 0;
        }
        boolean mapped = firstTenZero && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff;
        boolean compatible = firstTenZero && b[10] == 0 && b[11] == 0;
        boolean nat64 = (b[0] & 0xff) == 0x00 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b;
        return mapped || compatible || nat64;
    }
}
