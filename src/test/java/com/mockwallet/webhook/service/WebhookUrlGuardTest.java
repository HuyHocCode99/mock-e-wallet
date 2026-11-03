package com.mockwallet.webhook.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** No real DNS: a fake resolver answers, which also lets us simulate DNS rebinding. */
class WebhookUrlGuardTest {

    private static final Map<String, String> DNS = Map.of(
            "shop.example", "93.184.216.34",
            "evil.example", "10.0.0.7",
            "metadata.example", "169.254.169.254",
            "v6local.example", "fd00::1");

    private final WebhookUrlGuard guard = new WebhookUrlGuard(false, Set.of(), WebhookUrlGuardTest::fakeDns);

    private static InetAddress[] fakeDns(String host) throws UnknownHostException {
        String ip = DNS.get(host);
        if (ip != null) {
            return new InetAddress[] {InetAddress.getByName(ip)};
        }
        if (host.chars().anyMatch(Character::isLetter) && !host.contains(":")) {
            throw new UnknownHostException(host);
        }
        return new InetAddress[] {InetAddress.getByName(host)};   // IP literal: parsed, no lookup
    }

    @Test
    void publicHttpsUrlIsAccepted() {
        assertThat(guard.validateForRegistration("https://shop.example/hooks/wallet?x=1").getHost()).isEqualTo("shop.example");
        assertThat(guard.validateForRegistration("https://93.184.216.34:8443/hook")).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://shop.example/hook",                     // http (only allowed in dev)
            "ftp://shop.example/hook",
            "https://127.0.0.1/hook",                       // loopback
            "https://[::1]/hook",
            "https://0.0.0.0/hook",
            "https://10.1.2.3/hook",                        // private
            "https://172.20.0.1/hook",
            "https://192.168.1.10/hook",
            "https://169.254.169.254/latest/meta-data/",    // cloud metadata (link-local)
            "https://100.64.0.1/hook",                      // carrier-grade NAT
            "https://[fd00::1]/hook",                       // IPv6 unique local
            "https://[::ffff:127.0.0.1]/hook",              // IPv4-mapped loopback
            "https://evil.example/hook",                    // name resolving to a private IP
            "https://metadata.example/hook",
            "https://v6local.example/hook",
            "https://user:pass@shop.example/hook",          // credentials in the URL
            "https://shop.example/hook#frag",
            "https://unknown.example/hook",                 // does not resolve
            "not a url",
            ""})
    void internalOrMalformedUrlsAreRejected(String url) {
        assertThatThrownBy(() -> guard.validateForRegistration(url)).isInstanceOf(WebhookUrlRejectedException.class);
    }

    @Test
    void sendTimeCheckCatchesDnsRebinding() {
        String[] answer = {"93.184.216.34"};
        WebhookUrlGuard rebinding = new WebhookUrlGuard(false, Set.of(),
                host -> new InetAddress[] {InetAddress.getByName(answer[0])});

        assertThat(rebinding.validateForRegistration("https://rebind.example/hook")).isNotNull();   // public at registration
        answer[0] = "127.0.0.1";                                                                     // attacker flips DNS
        assertThatThrownBy(() -> rebinding.validateBeforeSend("https://rebind.example/hook"))
                .isInstanceOf(WebhookUrlRejectedException.class);
    }

    @Test
    void everyResolvedAddressMustBePublic() {
        WebhookUrlGuard mixed = new WebhookUrlGuard(false, Set.of(), host -> new InetAddress[] {
                InetAddress.getByName("93.184.216.34"), InetAddress.getByName("127.0.0.1")});
        assertThatThrownBy(() -> mixed.validateForRegistration("https://mixed.example/hook"))
                .isInstanceOf(WebhookUrlRejectedException.class);
    }

    @Test
    void httpAndExemptHostsOnlyWhenConfigured() {
        WebhookUrlGuard dev = new WebhookUrlGuard(true, Set.of("127.0.0.1"), WebhookUrlGuardTest::fakeDns);
        assertThat(dev.validateForRegistration("http://shop.example/hook")).isNotNull();
        assertThat(dev.validateForRegistration("http://127.0.0.1:8080/hook")).isNotNull();   // exempt literal
        assertThatThrownBy(() -> dev.validateForRegistration("http://10.0.0.1/hook"))       // still private
                .isInstanceOf(WebhookUrlRejectedException.class);
    }
}
