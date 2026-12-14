package com.freesia.system.file.internal.storage.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.StandardRetryStrategy;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import org.springframework.http.ContentDisposition;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import java.io.*;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;

@Component
public final class S3Storage implements Storage {
    private static final String STAGING = ".freesia-pending";
    private static final int PART = 5 * 1024 * 1024;
    private final StorageCredentials credentials;
    S3Storage(StorageCredentials credentials) { this.credentials = credentials; }
    @Override public int type() { return 20; }
    @Override public String directory(String input) {
        if (input.isEmpty() || input.equals("/")) return "";
        String relative = input.startsWith("/") ? input.substring(1) : input;
        if (relative.endsWith("/")) relative = relative.substring(0, relative.length() - 1);
        if (Arrays.asList(relative.split("/")).contains(STAGING)) throw FileError.INVALID.error();
        return RemoteDirectory.validate("/" + relative).substring(1);
    }
    private static String prefix(StoredObject object) {
        String path = object.location().basePath();
        return path.isEmpty() ? "" : path + "/";
    }
    private static String key(StoredObject object) { return prefix(object) + object.id(); }
    private static String pendingKey(StoredObject object) { return prefix(object) + STAGING + "/" + object.id(); }
    public void removeExpired(StoredObject object) {
        try (var s3 = client(object.location())) {
            s3.deleteObject(b -> b.bucket(object.location().target().bucket()).key(pendingKey(object)));
        } catch (RuntimeException failure) { throw FileError.CLEANUP.error(); }
    }
    private StaticCredentialsProvider provider(Location location) {
        var login = credentials.open(location);
        return StaticCredentialsProvider.create(login.sessionToken() == null
                ? AwsBasicCredentials.create(login.identity(), login.secret())
                : AwsSessionCredentials.create(login.identity(), login.secret(), login.sessionToken()));
    }
    private static S3Configuration configuration(Location location) {
        return S3Configuration.builder().pathStyleAccessEnabled(location.target().pathStyle())
                .chunkedEncodingEnabled(false).build();
    }
    private S3Client client(Location location) {
        return S3Client.builder().endpointOverride(URI.create(location.target().endpoint()))
                .region(Region.of(location.target().region())).credentialsProvider(provider(location))
                .serviceConfiguration(configuration(location)).requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(30))
                        .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())).build();
    }
    @Override public boolean writable(Location location) {
        try (var s3 = client(location)) {
            s3.headBucket(b -> b.bucket(location.target().bucket()));
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }
    private static RequestBody body(byte[] buffer, int count) {
        return RequestBody.fromContentProvider(() -> new ByteArrayInputStream(buffer, 0, count), count, "application/octet-stream");
    }
    @Override public void put(StoredObject object, InputStream content) throws IOException {
        String bucket = object.location().target().bucket(), key = key(object);
        try (var s3 = client(object.location())) {
            // The servlet stream may be chunked. Keep at most one part, never ask the SDK to size an unknown stream.
            byte[] buffer = new byte[PART];
            int count = content.readNBytes(buffer, 0, PART);
            long size = count;
            if (count < PART) {
                try {
                    s3.putObject(b -> b.bucket(bucket).key(key).contentType("application/octet-stream"), body(buffer, count));
                } catch (S3Exception rejected) {
                    // Only a definitive rejection of this single PUT proves no object needs cleanup.
                    if (rejected.statusCode() == 401 || rejected.statusCode() == 403) throw FileError.AUTH.error();
                    throw rejected;
                } catch (SdkClientException failure) {
                    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                        if (cause instanceof ConnectException || cause instanceof UnknownHostException) {
                            throw FileError.CONNECT.error();
                        }
                    }
                    throw failure;
                }
            } else {
                String upload = s3.createMultipartUpload(b -> b.bucket(bucket).key(key).contentType("application/octet-stream")).uploadId();
                var parts = new ArrayList<CompletedPart>();
                try {
                    while (count != 0) {
                        int n = parts.size() + 1;
                        if (n > 10000) throw new IOException("Too many parts");
                        String tag = s3.uploadPart(b -> b.bucket(bucket).key(key).uploadId(upload).partNumber(n), body(buffer, count)).eTag();
                        parts.add(CompletedPart.builder().partNumber(n).eTag(tag).build());
                        count = content.readNBytes(buffer, 0, PART);
                        size += count;
                    }
                    s3.completeMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(upload).multipartUpload(v -> v.parts(parts)));
                } catch (IOException | RuntimeException failure) {
                    try { s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(upload)); }
                    catch (RuntimeException unfinished) { throw FileError.CLEANUP.error(); }
                    throw failure;
                }
            }
            if (s3.headObject(b -> b.bucket(bucket).key(key)).contentLength() != size) throw new IOException("S3 length mismatch");
        } catch (S3Exception failure) {
            throw new IOException("S3 write failed");
        }
    }
    @Override public InputStream open(StoredObject object, long expectedSize) throws IOException {
        var client = client(object.location());
        try {
            var response = client.getObject(b -> b.bucket(object.location().target().bucket()).key(key(object)));
            if (response.response().contentLength() != expectedSize) {
                response.abort();
                throw new IOException("S3 length mismatch");
            }
            return new FilterInputStream(response) {
                @Override public void close() throws IOException {
                    try { response.abort(); } finally { client.close(); }
                }
            };
        } catch (IOException | RuntimeException failed) {
            client.close();
            throw new IOException("S3 read failed");
        }
    }
    @Override public void remove(StoredObject object) throws IOException {
        try (var s3 = client(object.location())) {
            s3.deleteObject(b -> b.bucket(object.location().target().bucket()).key(key(object)));
        } catch (RuntimeException failure) { throw new IOException("S3 removal failed"); }
    }

    public record Link(String url, Instant expiresAt) {
        @Override public String toString() { return "Link[redacted]"; }
    }
    private S3Presigner signer(Location location) {
        return S3Presigner.builder().endpointOverride(URI.create(location.target().endpoint()))
                .credentialsProvider(provider(location)).region(Region.of(location.target().region()))
                .serviceConfiguration(configuration(location)).build();
    }
    public Link signDownload(StoredObject object, String name, Duration duration) {
        String disposition = ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString();
        try (var signer = signer(object.location())) {
            var signed = signer.presignGetObject(p -> p.signatureDuration(duration).getObjectRequest(b -> b
                    .bucket(object.location().target().bucket()).key(key(object)).responseContentDisposition(disposition)
                    .responseCacheControl("private, no-store").responseContentType("application/octet-stream")));
            return new Link(signed.url().toString(), signed.expiration());
        } catch (ApiException error) {
            if (error.errorCode() == FileError.SECRET) throw FileError.DOWNLOAD_SECRET.error();
            throw error;
        } catch (RuntimeException failure) { throw FileError.READ.error(); }
    }
    public Link signUpload(StoredObject stage, long size, Duration duration) {
        try (var signer = signer(stage.location())) {
            var signed = signer.presignPutObject(p -> p.signatureDuration(duration).putObjectRequest(b -> b
                    .bucket(stage.location().target().bucket()).key(pendingKey(stage)).ifNoneMatch("*").contentLength(size)));
            return new Link(signed.url().toString(), signed.expiration());
        } catch (ApiException error) { throw FileError.uploadFailure(error); }
        catch (RuntimeException failure) { throw FileError.WRITE.error(); }
    }

    /** A reusable PUT must never point at the immutable registered file, even on a non-conforming server. */
    public long promote(StoredObject stage, StoredObject destination, long expected, long limit) {
        String bucket = stage.location().target().bucket();
        try (var s3 = client(stage.location())) {
            var source = s3.headObject(b -> b.bucket(bucket).key(pendingKey(stage)));
            if (source.contentLength() > limit) throw new ApiException(CommonErrorCode.PAYLOAD_TOO_LARGE);
            if (source.contentLength() != expected || source.eTag() == null) throw FileError.INCOMPLETE.error();
            s3.copyObject(b -> b.sourceBucket(bucket).sourceKey(pendingKey(stage)).copySourceIfMatch(source.eTag())
                    .destinationBucket(bucket).destinationKey(key(destination)).metadataDirective(MetadataDirective.REPLACE)
                    .contentType("application/octet-stream"));
            long size = s3.headObject(b -> b.bucket(bucket).key(key(destination))).contentLength();
            if (size != expected) throw FileError.INCOMPLETE.error();
            return size;
        } catch (ApiException error) { throw error; }
        catch (S3Exception error) {
            if (error.statusCode() == 404 || error.statusCode() == 412) throw FileError.INCOMPLETE.error();
            throw FileError.WRITE.error();
        } catch (RuntimeException failure) { throw FileError.WRITE.error(); }
    }
}
