package ink.ziip.championshipscore.auth;

import java.net.InetAddress;
import java.util.AbstractList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Shared fixed-source policy for long-lived test Bot accounts. */
public final class BotLoginPolicy {
    private final String usernamePrefix;
    private final CompiledCidrs networks;
    private volatile CompiledCidrs lastLegacyPolicy;

    private BotLoginPolicy(String usernamePrefix, CompiledCidrs networks) {
        this.usernamePrefix = usernamePrefix.toLowerCase(Locale.ROOT);
        this.networks = networks;
    }

    public static BotLoginPolicy of(String usernamePrefix, List<String> cidrs) {
        Objects.requireNonNull(usernamePrefix, "usernamePrefix");
        if (usernamePrefix.isBlank())
            throw new IllegalArgumentException("Bot username prefix is blank");
        if (!usernamePrefix.matches("[A-Za-z0-9_]{1,12}"))
            throw new IllegalArgumentException("Invalid Bot username prefix");
        Objects.requireNonNull(cidrs, "cidrs");
        return new BotLoginPolicy(usernamePrefix, compile(cidrs));
    }

    public boolean isBot(String username) {
        return username != null && username.toLowerCase(Locale.ROOT).startsWith(usernamePrefix);
    }

    public boolean allows(String username, InetAddress address) {
        if (!isBot(username)) return true;
        return allowsBotAddress(address, networks);
    }

    /**
     * Applies authoritative per-account metadata when the identity service supplied it. A missing
     * metadata value falls back to the local prefix policy for compatibility with older identity
     * responses; an explicit Bot value with an empty network list remains fail-closed.
     */
    public boolean allows(
            String username,
            InetAddress address,
            Boolean authoritativeBot,
            List<String> authoritativeCidrs) {
        if (authoritativeBot == null) return allows(username, address);
        if (!authoritativeBot) return true;
        if (authoritativeCidrs == null) return false;
        if (authoritativeCidrs instanceof CompiledCidrs compiled)
            return allowsBotAddress(address, compiled);
        // Existing callers can still supply raw lists. Never cache a mutable caller-owned list.
        if (networks.equals(authoritativeCidrs)) return allowsBotAddress(address, networks);
        CompiledCidrs previous = lastLegacyPolicy;
        if (previous == null || !previous.equals(authoritativeCidrs)) {
            previous = compile(authoritativeCidrs);
            lastLegacyPolicy = previous;
        }
        return allowsBotAddress(address, previous);
    }

    private static boolean allowsBotAddress(InetAddress address, CompiledCidrs networks) {
        if (address == null || networks.isEmpty()) return false;
        return networks.matchers.stream().anyMatch(network -> network.contains(address));
    }

    public String usernamePrefix() {
        return usernamePrefix;
    }

    public List<String> cidrs() {
        return networks;
    }

    /** Retain the immutable matchers alongside the list used by existing wire and config APIs. */
    public static List<String> compiledCidrs(List<String> cidrs) {
        return compile(cidrs);
    }

    private static CompiledCidrs compile(List<String> cidrs) {
        return cidrs instanceof CompiledCidrs compiled ? compiled : new CompiledCidrs(cidrs);
    }

    private static final class CompiledCidrs extends AbstractList<String> {
        private final List<Network> matchers;

        CompiledCidrs(List<String> cidrs) {
            matchers = cidrs.stream().map(Network::parse).toList();
        }

        @Override
        public String get(int index) {
            return matchers.get(index).text();
        }

        @Override
        public int size() {
            return matchers.size();
        }
    }

    private record Network(byte[] address, int prefix, String text) {
        static Network parse(String value) {
            if (value == null) throw new IllegalArgumentException("Bot CIDR is null");
            int slash = value.lastIndexOf('/');
            if (slash <= 0 || slash == value.length() - 1)
                throw new IllegalArgumentException("Invalid Bot CIDR: " + value);
            String addressText = value.substring(0, slash);
            String bits = value.substring(slash + 1);
            if (!bits.matches("[0-9]{1,3}")
                    || !(addressText.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")
                            || (addressText.contains(":")
                                    && addressText.matches("[0-9a-fA-F:.]+"))))
                throw new IllegalArgumentException("Invalid Bot CIDR: " + value);
            byte[] address = InetAddress.ofLiteral(addressText).getAddress();
            int prefix = Integer.parseInt(bits);
            if (prefix > address.length * 8)
                throw new IllegalArgumentException("Invalid Bot CIDR prefix: " + value);
            return new Network(address, prefix, value);
        }

        boolean contains(InetAddress candidate) {
            byte[] value = candidate.getAddress();
            if (value.length != address.length) return false;
            int fullBytes = prefix / 8;
            int remainingBits = prefix % 8;
            for (int index = 0; index < fullBytes; index++)
                if (value[index] != address[index]) return false;
            if (remainingBits == 0) return true;
            int mask = 0xff << (8 - remainingBits);
            return (value[fullBytes] & mask) == (address[fullBytes] & mask);
        }
    }
}
