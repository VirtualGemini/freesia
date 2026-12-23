package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.*;

/** Allow-list the old configuration form. A blank form never stands for a credential update. */
@Component
final class StorageInput {
    private final StorageCredentials credentials;
    private final JsonMapper json;

    StorageInput(StorageCredentials credentials, JsonMapper json) { this.credentials = credentials; this.json = json; }

    Location parse(UUID id, Storage client, String raw, Location old) {
        if (old != null && old.storage() != client.type()) throw FileError.INVALID.error();
        if (raw == null && old != null) return old;
        if (raw == null || raw.length() > 16384) throw FileError.INVALID.error();
        try {
            JsonNode config = json.readTree(raw);
            if (!config.isObject()) throw FileError.INVALID.error();
            String base = client.directory(text(config, "basePath", "", 500));
            Location.Target target;
            Location.Access access = null;
            if (client.type() == 11 || client.type() == 12) {
                boolean ftp = client.type() == 11;
                fields(config, "basePath", "host", "port", "username", "password", ftp ? "mode" : "hostKey");
                String host = required(config, "host", 253).toLowerCase(Locale.ROOT);
                var port = config.path("port");
                if (!host.equals(URI.create("tcp://" + host).getHost()) || !port.isIntegralNumber()
                        || !port.canConvertToInt() || port.asInt() < 1 || port.asInt() > 65535) throw FileError.INVALID.error();
                String mode = ftp ? required(config, "mode", 7) : null;
                if (ftp && !Set.of("Active", "Passive").contains(mode)) throw FileError.INVALID.error();
                String hostKey = ftp ? null : required(config, "hostKey", 2048);
                if (!ftp) {
                    var key = SftpStorage.trustedKey(hostKey);
                    hostKey = key.getType() + " " + key.getKey();
                }
                target = new Location.Target(base, host, port.asInt(), mode, null, null, false);
                if (config.has("username") || config.has("password")) {
                    access = credentials.seal(id, client.type(), target.authority(), hostKey,
                            new StorageCredentials.Login(required(config, "username", 255), required(config, "password", 2048), null));
                } else {
                    access = retain(old, target, hostKey);
                }
            } else if (client.type() == 20) {
                fields(config, "basePath", "endpoint", "bucket", "region", "enablePathStyleAccess",
                        "accessKey", "accessSecret", "sessionToken", "clearSessionToken");
                target = s3(config, base);
                access = s3Access(id, config, target, old);
            } else {
                fields(config, "basePath");
                target = new Location.Target(base, null, null, null, null, null, false);
            }
            return new Location(id, old == null ? null : old.revisionId(), client.type(), target, access);
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException invalid) { throw FileError.INVALID.error(); }
    }

    private static Location.Target s3(JsonNode config, String base) {
        String address = required(config, "endpoint", 512).toLowerCase(Locale.ROOT);
        URI uri = URI.create(address.contains("://") ? address : "https://" + address);
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !Set.of("https", "http").contains(uri.getScheme()) || uri.getPort() == 0 || uri.getPort() > 65535
                || !Set.of("", "/").contains(uri.getPath())) throw FileError.INVALID.error();
        String endpoint = uri.getScheme() + "://" + uri.getRawAuthority();
        String bucket = required(config, "bucket", 63);
        String region = text(config, "region", "", 64);
        if (region.isEmpty()) {
            String host = uri.getHost();
            if (host.matches("s3[.][a-z0-9-]+[.]amazonaws[.]com(\\.cn)?") && !host.startsWith("s3.accelerate.")) {
                region = host.split("[.]")[1];
            } else if (host.matches("oss-[a-z0-9-]+[.]aliyuncs[.]com")) region = host.substring(4, host.indexOf('.'));
            else if (host.matches("cos[.][a-z0-9-]+[.]myqcloud[.]com")) region = host.split("[.]")[1];
            else region = "us-east-1";
        }
        if (!bucket.matches("[a-z0-9][a-z0-9.-]+[a-z0-9]") || bucket.contains("..") || !region.matches("[a-z0-9-]+")
                || config.has("enablePathStyleAccess") && !config.path("enablePathStyleAccess").isBoolean()) {
            throw FileError.INVALID.error();
        }
        return new Location.Target(base, endpoint, null, null, bucket, region, config.path("enablePathStyleAccess").asBoolean(false));
    }

    private Location.Access s3Access(UUID id, JsonNode config, Location.Target target, Location old) {
        boolean replace = config.has("accessKey") || config.has("accessSecret");
        if (config.has("clearSessionToken") && !config.path("clearSessionToken").isBoolean()) throw FileError.INVALID.error();
        boolean clear = config.path("clearSessionToken").asBoolean(false);
        if (clear && config.has("sessionToken")) throw FileError.INVALID.error();
        if (!replace && !clear && !config.has("sessionToken")) return retain(old, target, null);
        boolean same = old != null && old.access() != null && old.target().authority().equals(target.authority());
        StorageCredentials.Login previous = null;
        if (!replace || same && !clear && !config.has("sessionToken")) {
            retain(old, target, null);
            previous = credentials.open(old);
        }
        String token = config.has("sessionToken") ? required(config, "sessionToken", 8192)
                : clear || previous == null ? null : previous.sessionToken();
        return credentials.seal(id, 20, target.authority(), null, new StorageCredentials.Login(
                replace ? required(config, "accessKey", 256) : previous.identity(),
                replace ? required(config, "accessSecret", 2048) : previous.secret(), token));
    }

    private static Location.Access retain(Location old, Location.Target target, String hostKey) {
        if (old == null || old.access() == null || !target.authority().equals(old.target().authority())
                || !Objects.equals(hostKey, old.access().hostKey())) throw FileError.INVALID.error();
        return old.access();
    }
    private static void fields(JsonNode config, String... allowed) {
        if (!Set.of(allowed).containsAll(config.propertyNames())) throw FileError.INVALID.error();
    }
    private static String required(JsonNode config, String name, int max) {
        String value = text(config, name, "", max);
        if (value.isBlank()) throw FileError.INVALID.error();
        return value;
    }
    private static String text(JsonNode config, String name, String fallback, int max) {
        if (!config.has(name)) return fallback;
        var node = config.path(name);
        if (!node.isString() || node.asString().length() > max || node.asString().chars().anyMatch(Character::isISOControl)) {
            throw FileError.INVALID.error();
        }
        return node.asString();
    }
}
