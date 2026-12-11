package app.clearscreen;

import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import android.os.Build;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Separates failures on the current network from replies to requests in flight during a handoff. */
final class DnsNetworkState {
    private static final int FAILURE_LIMIT = 8;
    static final long HANDOFF_GRACE_MS = 30_000L;

    interface Resolver {
        byte[] query(Network network, byte[] request) throws Exception;
    }

    static final class Link {
        final Network network;
        final LinkProperties properties;
        Link(Network network, LinkProperties properties) {
            this.network = network;
            this.properties = properties;
        }

        boolean sameDns(LinkProperties next) {
            if (properties == null || next == null) return properties == next;
            return properties.getDnsServers().equals(next.getDnsServers())
                    && (Build.VERSION.SDK_INT < 28 || (properties.isPrivateDnsActive() == next.isPrivateDnsActive()
                    && Objects.equals(properties.getPrivateDnsServerName(), next.getPrivateDnsServerName())));
        }
    }

    private volatile Link link = new Link(null, null);
    private long offlineSince = -1;
    private int failures;

    Network network() { return link.network; }

    static Network select(Network preferred, Network current, Map<Network, NetworkCapabilities> candidates) {
        if (preferred != null && candidates.containsKey(preferred)) return preferred;
        NetworkCapabilities currentCapabilities = current == null ? null : candidates.get(current);
        if (validated(currentCapabilities)) return current;
        Network fallback = currentCapabilities == null ? null : current;
        for (Map.Entry<Network, NetworkCapabilities> candidate : candidates.entrySet()) {
            if (validated(candidate.getValue())) return candidate.getKey();
            if (fallback == null) fallback = candidate.getKey();
        }
        return fallback;
    }

    private static boolean validated(NetworkCapabilities capabilities) {
        return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    void update(Network network) {
        update(network, null, android.os.SystemClock.elapsedRealtime());
    }

    synchronized void update(Network network, LinkProperties properties, long now) {
        if (network != null) offlineSince = -1;
        else if (offlineSince < 0) offlineSince = now;
        // A resolver or Private DNS change can happen on the same Network object.
        if (!Objects.equals(link.network, network) || !link.sameDns(properties)) {
            link = new Link(network, properties);
            failures = 0;
        }
    }

    synchronized long remainingGrace(long now) {
        if (offlineSince < 0) return HANDOFF_GRACE_MS;
        return Math.max(0, HANDOFF_GRACE_MS - (now - offlineSince));
    }

    byte[] resolve(byte[] request, Resolver resolver, Consumer<Link> failureLimit) {
        Link selected = link;
        for (int attempt = 0; attempt < 2 && !Thread.currentThread().isInterrupted(); attempt++) {
            if (selected.network != null) {
                try {
                    byte[] response = resolver.query(selected.network, request);
                    if (!DnsWire.answerMatches(request, response)) throw new IOException("DNS 响应不匹配");
                    // SERVFAIL from the upstream resolver is a failure. NXDOMAIN is a valid result.
                    if ((response[3] & 0x0f) == 2) {
                        if (recordFailure(selected)) failureLimit.accept(selected);
                        if (selected == link) return response;
                    } else if (acceptResponse(selected)) return response;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception failure) {
                    if (recordFailure(selected)) failureLimit.accept(selected);
                }
            }
            Link latest = link;
            if (latest == selected) break;
            selected = latest;
        }
        return DnsWire.error(request, 2, false);
    }

    private synchronized boolean acceptResponse(Link selected) {
        if (link != selected) return false;
        failures = 0;
        return true;
    }

    private synchronized boolean recordFailure(Link selected) {
        return link == selected && ++failures == FAILURE_LIMIT;
    }

    synchronized boolean shouldStop(Link selected) {
        return link == selected && failures >= FAILURE_LIMIT;
    }
}
