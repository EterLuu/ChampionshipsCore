package ink.ziip.championshipscore.authbridge.authme;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import fr.xephi.authme.data.auth.PlayerAuth;
import fr.xephi.authme.datasource.DataSource;
import fr.xephi.authme.security.crypts.HashedPassword;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Single-writer undo journal for AuthMe's nontransactional remove/save interface. */
final class AuthMeReplacementJournal {
    private static final ObjectMapper JSON =
            new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final Path path;
    private final DataSource source;

    AuthMeReplacementJournal(DataSource source, Path path) {
        this.source = source;
        this.path = path.toAbsolutePath();
    }

    void replace(PlayerAuth original, PlayerAuth replacement) {
        String name = original.getNickname();
        stage(original, replacement.getUuid());
        try {
            if (!source.removeAuth(name) || !source.saveAuth(replacement))
                throw new IllegalStateException("AuthMe rejected account replacement for " + name);
            source.invalidateCache(name);
            PlayerAuth saved = source.getAuth(name);
            if (saved == null || !replacement.getUuid().equals(saved.getUuid()))
                throw new IllegalStateException("Cannot verify AuthMe replacement for " + name);
            clear();
        } catch (RuntimeException failure) {
            try {
                recover();
            } catch (RuntimeException rollback) {
                failure.addSuppressed(rollback);
            }
            throw failure;
        }
    }

    void recover() {
        if (Files.notExists(path)) return;
        Row row;
        try {
            row = JSON.readValue(Files.readAllBytes(path), Row.class);
        } catch (IOException invalid) {
            // Parsing diagnostics may contain password or TOTP material.
            throw new IllegalStateException("Cannot read AuthMe replacement journal");
        }
        source.invalidateCache(row.name());
        if (!source.isAuthAvailable(row.name()) && !source.saveAuth(row.restore()))
            throw new IllegalStateException("Cannot restore interrupted AuthMe replacement");
        source.invalidateCache(row.name());
        PlayerAuth stored = source.getAuth(row.name());
        if (stored == null
                || (!java.util.Objects.equals(stored.getUuid(), row.uuid())
                        && !row.target().equals(stored.getUuid())))
            throw new IllegalStateException("Cannot verify recovered AuthMe account");
        clear();
    }

    private void stage(PlayerAuth original, UUID target) {
        try {
            Files.createDirectories(path.getParent());
            // createTempFile defaults to owner-only access on POSIX filesystems.
            Path temporary = Files.createTempFile(path.getParent(), ".authme-", ".tmp");
            try {
                try (var file = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    var data = ByteBuffer.wrap(JSON.writeValueAsBytes(new Row(original, target)));
                    while (data.hasRemaining()) file.write(data);
                    file.force(true);
                }
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
                syncDirectory();
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot stage AuthMe account replacement");
        }
    }

    private void syncDirectory() throws IOException {
        if (!path.getFileSystem().supportedFileAttributeViews().contains("posix")) return;
        try (var parent = FileChannel.open(path.getParent(), StandardOpenOption.READ)) {
            parent.force(true);
        }
    }

    private void clear() {
        try {
            Files.delete(path);
            syncDirectory();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot clear AuthMe replacement journal", failure);
        }
    }

    private record Row(
            String name,
            String realName,
            String hash,
            String salt,
            String totp,
            String lastIp,
            String email,
            int group,
            Long lastLogin,
            String registrationIp,
            long registered,
            double x,
            double y,
            double z,
            String world,
            float yaw,
            float pitch,
            UUID uuid,
            UUID target) {
        Row(PlayerAuth row, UUID target) {
            this(
                    row.getNickname(),
                    row.getRealName(),
                    row.getPassword().getHash(),
                    row.getPassword().getSalt(),
                    row.getTotpKey(),
                    row.getLastIp(),
                    row.getEmail(),
                    row.getGroupId(),
                    row.getLastLogin(),
                    row.getRegistrationIp(),
                    row.getRegistrationDate(),
                    row.getQuitLocX(),
                    row.getQuitLocY(),
                    row.getQuitLocZ(),
                    row.getWorld(),
                    row.getYaw(),
                    row.getPitch(),
                    row.getUuid(),
                    target);
        }

        PlayerAuth restore() {
            return PlayerAuth.builder()
                    .name(name)
                    .realName(realName)
                    .password(new HashedPassword(hash, salt))
                    .totpKey(totp)
                    .lastIp(lastIp)
                    .email(email)
                    .groupId(group)
                    .lastLogin(lastLogin)
                    .registrationIp(registrationIp)
                    .registrationDate(registered)
                    .locX(x)
                    .locY(y)
                    .locZ(z)
                    .locWorld(world)
                    .locYaw(yaw)
                    .locPitch(pitch)
                    .uuid(uuid)
                    .build();
        }
    }
}
