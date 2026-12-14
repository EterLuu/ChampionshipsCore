package ink.ziip.championshipscore.auth;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Version 1 uses a 22-byte header and a 32-byte MAC. The identity travels in Bungee forwarding. */
public final class ProxyForwardingTicket {
    private static final byte VERSION = 1;
    private static final int HEADER_SIZE = 22;
    private static final int NONCE_SIZE = 12;
    private static final String MARKER = ";cct=";
    private static final Pattern SEGMENT =
            Pattern.compile(";cct=[^;\\x00]*?(?=:[0-9]{1,5}(?:\\x00|$)|[;\\x00]|$)");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{72}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private final SecretKeySpec key;

    public ProxyForwardingTicket(String secret) {
        if (secret == null
                || secret.isBlank()
                || "change-me".equals(secret.trim())
                || secret.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new IllegalArgumentException(
                    "Forwarding secret must contain at least 32 UTF-8 bytes");
        key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public String mint(String username, UUID uuid, InetAddress address, boolean bot) {
        return mint(username, uuid, address, bot, System.currentTimeMillis());
    }

    String mint(String username, UUID uuid, InetAddress address, boolean bot, long issuedAt) {
        byte[] nonce = new byte[NONCE_SIZE];
        RANDOM.nextBytes(nonce);
        ByteBuffer ticket = ByteBuffer.allocate(HEADER_SIZE + 32);
        ticket.put(VERSION).putLong(issuedAt).put(nonce).put((byte) (bot ? 1 : 0));
        ticket.put(mac(ticket.array(), username, uuid, address));
        return ENCODER.encodeToString(ticket.array());
    }

    private byte[] mac(byte[] ticket, String username, UUID uuid, InetAddress address) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(ticket, 0, HEADER_SIZE);
            mac.update(
                    ByteBuffer.allocate(16)
                            .putLong(uuid.getMostSignificantBits())
                            .putLong(uuid.getLeastSignificantBits())
                            .array());
            mac.update(AuthIdentity.normalizeUsername(username).getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return mac.doFinal(address.getHostAddress().getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("HmacSHA256 unavailable", unavailable);
        }
    }

    public static String stripMarker(String rawHost) {
        return SEGMENT.matcher(rawHost).replaceAll("");
    }

    public static String attachToken(String cleanHost, String token) {
        if (!TOKEN.matcher(token).matches())
            throw new IllegalArgumentException("Invalid forwarding ticket");
        String host = stripMarker(cleanHost);
        int suffix = host.indexOf('\0');
        if (suffix == -1) suffix = host.length();
        return host.substring(0, suffix) + MARKER + token + host.substring(suffix);
    }

    public static String extractToken(String hostname) {
        if (hostname == null) return null;
        int index = hostname.indexOf(MARKER);
        if (index < 0 || index != hostname.lastIndexOf(MARKER)) return null;
        int suffix = hostname.indexOf('\0');
        if (suffix >= 0 && index > suffix) return null;
        String value =
                hostname.substring(
                        index + MARKER.length(), suffix < 0 ? hostname.length() : suffix);
        int port = value.indexOf(':');
        if (port >= 0) {
            if (!value.substring(port + 1).matches("[0-9]{1,5}")) return null;
            value = value.substring(0, port);
        }
        return TOKEN.matcher(value).matches() ? value : null;
    }

    /** Each backend owns one verifier, shared by all async pre-login threads. */
    public static final class Verifier {
        private final ForwardingTicketMode mode;
        private final ProxyForwardingTicket signer;
        private final long ttlMillis;
        private final long skewMillis;
        private final Clock clock;
        private final int capacity;
        private final Set<String> seen = new HashSet<>();
        private final PriorityQueue<Nonce> oldest =
                new PriorityQueue<>(Comparator.comparingLong(Nonce::issuedAt));
        private long evictedThrough = Long.MIN_VALUE;

        private record Nonce(String value, long issuedAt) {}

        public static Verifier disabled() {
            return new Verifier(ForwardingTicketMode.DISABLED, "", Duration.ofSeconds(60));
        }

        /** A broken setting must not disable the listener and silently reopen direct login. */
        public static Verifier configured(String setting, String secret, long ttlSeconds) {
            ForwardingTicketMode mode = ForwardingTicketMode.parse(setting, null);
            if (mode == ForwardingTicketMode.DISABLED) return disabled();
            try {
                if (mode == null)
                    throw new IllegalArgumentException("Invalid forwarding-ticket.mode");
                return new Verifier(mode, secret, Duration.ofSeconds(ttlSeconds));
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                System.getLogger(Verifier.class.getName())
                        .log(
                                System.Logger.Level.ERROR,
                                "Invalid forwarding-ticket configuration. All signed logins will be"
                                        + " rejected.",
                                invalid);
                return new Verifier(
                        mode == ForwardingTicketMode.OPTIONAL
                                ? mode
                                : ForwardingTicketMode.REQUIRED,
                        null,
                        60000,
                        30000,
                        Clock.systemUTC(),
                        65536);
            }
        }

        public Verifier(ForwardingTicketMode mode, String secret, Duration ttl) {
            this(mode, secret, ttl, Duration.ofSeconds(30), Clock.systemUTC(), 65536);
        }

        Verifier(
                ForwardingTicketMode mode,
                String secret,
                Duration ttl,
                Duration skew,
                Clock clock,
                int capacity) {
            this(
                    mode,
                    mode == ForwardingTicketMode.DISABLED
                            ? null
                            : new ProxyForwardingTicket(secret),
                    ttl.toMillis(),
                    skew.toMillis(),
                    clock,
                    capacity);
        }

        private Verifier(
                ForwardingTicketMode mode,
                ProxyForwardingTicket signer,
                long ttlMillis,
                long skewMillis,
                Clock clock,
                int capacity) {
            this.mode = Objects.requireNonNull(mode);
            this.signer = signer;
            this.ttlMillis = ttlMillis;
            this.skewMillis = skewMillis;
            if (ttlMillis <= 0 || skewMillis < 0 || capacity < 1)
                throw new IllegalArgumentException("Invalid forwarding ticket limits");
            this.clock = clock;
            this.capacity = capacity;
        }

        public boolean enabled() {
            return mode != ForwardingTicketMode.DISABLED;
        }

        public boolean verify(String hostname, String username, UUID uuid, InetAddress address) {
            if (!enabled()) return true;
            if (hostname == null || !hostname.contains(MARKER))
                return mode == ForwardingTicketMode.OPTIONAL;
            if (signer == null) return false;
            String token = extractToken(hostname);
            if (token == null
                    || uuid == null
                    || address == null
                    || !AuthIdentity.isMinecraftUsername(username)) return false;
            byte[] bytes = Base64.getUrlDecoder().decode(token);
            ByteBuffer header = ByteBuffer.wrap(bytes);
            if (header.get() != VERSION) return false;
            long issuedAt = header.getLong();
            byte[] nonce = new byte[NONCE_SIZE];
            header.get(nonce);
            if ((header.get() & ~1) != 0) return false;
            long now = clock.millis();
            if (issuedAt < now - ttlMillis || issuedAt > now + skewMillis) return false;
            if (!MessageDigest.isEqual(
                    signer.mac(bytes, username, uuid, address),
                    Arrays.copyOfRange(bytes, HEADER_SIZE, bytes.length))) return false;
            return claim(ENCODER.encodeToString(nonce), issuedAt, now);
        }

        private synchronized boolean claim(String nonce, long issuedAt, long now) {
            while (!oldest.isEmpty() && oldest.peek().issuedAt < now - ttlMillis)
                seen.remove(oldest.remove().value);
            if (seen.contains(nonce)) return false;
            // Never reopen the replay window when forced to evict an unexpired nonce.
            if (oldest.size() >= capacity) {
                Nonce evicted = oldest.remove();
                seen.remove(evicted.value);
                evictedThrough = Math.max(evictedThrough, evicted.issuedAt);
            }
            if (issuedAt <= evictedThrough) return false;
            seen.add(nonce);
            oldest.add(new Nonce(nonce, issuedAt));
            return true;
        }
    }
}
