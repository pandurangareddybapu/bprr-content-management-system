package com.bprr.ecm.storage.infrastructure;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.util.Hashing;
import com.bprr.ecm.storage.application.StoragePort;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Filesystem-backed adapter emulating S3 semantics (buckets, multipart uploads,
 * short-lived signed URLs, range reads) so the full direct-transfer flow works
 * on a developer laptop without an object store. Not for production.
 */
@Component
@ConditionalOnProperty(prefix = "ecm.storage", name = "provider", havingValue = "local", matchIfMissing = true)
public class LocalStorageAdapter implements StoragePort {

  private final Path root;
  private final EcmProperties props;

  public LocalStorageAdapter(EcmProperties props) {
    this.props = props;
    this.root = Path.of(props.getStorage().getLocalRoot()).toAbsolutePath().normalize();
    try {
      Files.createDirectories(root.resolve(".multipart"));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public String providerName() {
    return "local";
  }

  @Override
  public void ensureBucket(String bucket) {
    try {
      Files.createDirectories(bucketDir(bucket));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public String initMultipart(String bucket, String key, String contentType) {
    String uploadId = UUID.randomUUID().toString();
    try {
      Files.createDirectories(multipartDir(uploadId));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return uploadId;
  }

  @Override
  public URI presignUploadPart(String bucket, String key, String uploadId, int partNumber, Duration ttl) {
    return signedUri("part", bucket, key, uploadId, partNumber, ttl, null, false, null);
  }

  @Override
  public URI presignPut(String bucket, String key, String contentType, Duration ttl) {
    return signedUri("put", bucket, key, null, 0, ttl, null, false, null);
  }

  @Override
  public List<PartInfo> listParts(String bucket, String key, String uploadId) {
    Path dir = multipartDir(uploadId);
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.list(dir)) {
      return s.filter(p -> p.getFileName().toString().matches("\\d+"))
          .map(p -> {
            try {
              int n = Integer.parseInt(p.getFileName().toString());
              return new PartInfo(n, md5(p), Files.size(p));
            } catch (IOException e) {
              throw new UncheckedIOException(e);
            }
          })
          .sorted(Comparator.comparingInt(PartInfo::partNumber))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void completeMultipart(String bucket, String key, String uploadId, List<CompletedPart> parts) {
    Path target = objectPath(bucket, key);
    Path dir = multipartDir(uploadId);
    try {
      Files.createDirectories(target.getParent());
      Path tmp = target.resolveSibling(target.getFileName() + ".tmp-" + uploadId);
      try (OutputStream out = Files.newOutputStream(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
        for (CompletedPart part : parts.stream().sorted(Comparator.comparingInt(CompletedPart::partNumber)).toList()) {
          Path p = dir.resolve(String.valueOf(part.partNumber()));
          if (!Files.exists(p)) {
            throw new IllegalStateException("Missing part " + part.partNumber());
          }
          if (part.etag() != null && !stripQuotes(part.etag()).equals(md5(p))) {
            throw new IllegalStateException("ETag mismatch for part " + part.partNumber());
          }
          Files.copy(p, out);
        }
      }
      Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      deleteRecursively(dir);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void abortMultipart(String bucket, String key, String uploadId) {
    deleteRecursively(multipartDir(uploadId));
  }

  @Override
  public ObjectStat stat(String bucket, String key) {
    Path p = objectPath(bucket, key);
    if (!Files.isRegularFile(p)) {
      return null;
    }
    try {
      return new ObjectStat(Files.size(p), null, Files.probeContentType(p));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public InputStream open(String bucket, String key) {
    try {
      return Files.newInputStream(objectPath(bucket, key));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void put(String bucket, String key, InputStream data, long size, String contentType) {
    Path target = objectPath(bucket, key);
    try {
      Files.createDirectories(target.getParent());
      Files.copy(data, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void copy(String srcBucket, String srcKey, String dstBucket, String dstKey) {
    Path target = objectPath(dstBucket, dstKey);
    try {
      Files.createDirectories(target.getParent());
      Files.copy(objectPath(srcBucket, srcKey), target, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void delete(String bucket, String key) {
    try {
      Files.deleteIfExists(objectPath(bucket, key));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public URI presignGet(String bucket, String key, Duration ttl, Download download) {
    return signedUri("get", bucket, key, null, 0, ttl,
        download == null ? null : download.fileName(), download != null && download.inline(),
        download == null ? null : download.contentType());
  }

  // ------------------------------------------------------------------ signed URL support

  /** Canonical string covered by the HMAC signature. */
  public static String canonical(String op, String bucket, String key, String uploadId, int part, long exp,
                                 String fileName, boolean inline, String contentType) {
    return String.join("\n", op, bucket, key, nz(uploadId), String.valueOf(part), String.valueOf(exp),
        nz(fileName), String.valueOf(inline), nz(contentType));
  }

  public boolean verify(String op, String bucket, String key, String uploadId, int part, long exp,
                        String fileName, boolean inline, String contentType, String sig) {
    if (Instant.now().getEpochSecond() > exp) {
      return false;
    }
    String expected = Hashing.hmacSha256Base64Url(props.getStorage().getSigningSecret(),
        canonical(op, bucket, key, uploadId, part, exp, fileName, inline, contentType));
    return Hashing.constantTimeEquals(expected, sig);
  }

  private URI signedUri(String op, String bucket, String key, String uploadId, int part, Duration ttl,
                        String fileName, boolean inline, String contentType) {
    long exp = Instant.now().plus(ttl).getEpochSecond();
    String sig = Hashing.hmacSha256Base64Url(props.getStorage().getSigningSecret(),
        canonical(op, bucket, key, uploadId, part, exp, fileName, inline, contentType));
    StringBuilder sb = new StringBuilder(props.getPublicBaseUrl()).append("/storage/v1/object?op=").append(op)
        .append("&b=").append(enc(bucket)).append("&k=").append(enc(key)).append("&exp=").append(exp);
    if (uploadId != null) {
      sb.append("&u=").append(enc(uploadId)).append("&p=").append(part);
    }
    if (fileName != null) {
      sb.append("&fn=").append(enc(fileName));
    }
    if (inline) {
      sb.append("&inline=true");
    }
    if (contentType != null) {
      sb.append("&ct=").append(enc(contentType));
    }
    sb.append("&sig=").append(sig);
    return URI.create(sb.toString());
  }

  public Path objectPath(String bucket, String key) {
    Path p = bucketDir(bucket).resolve(key.startsWith("/") ? key.substring(1) : key).normalize();
    if (!p.startsWith(bucketDir(bucket))) {
      throw new IllegalArgumentException("Invalid object key");
    }
    return p;
  }

  /** Stores one multipart part and returns its ETag (MD5 hex, like S3). */
  public String writePart(String uploadId, int partNumber, InputStream in) throws IOException {
    Path dir = multipartDir(uploadId);
    if (!Files.isDirectory(dir)) {
      throw new IllegalStateException("Unknown multipart upload");
    }
    Path p = dir.resolve(String.valueOf(partNumber));
    MessageDigest md5 = md5Digest();
    try (DigestInputStream din = new DigestInputStream(in, md5)) {
      Files.copy(din, p, StandardCopyOption.REPLACE_EXISTING);
    }
    return HexFormat.of().formatHex(md5.digest());
  }

  private Path bucketDir(String bucket) {
    if (!bucket.matches("[a-z0-9][a-z0-9.-]{1,62}")) {
      throw new IllegalArgumentException("Invalid bucket");
    }
    return root.resolve(bucket);
  }

  private Path multipartDir(String uploadId) {
    if (!uploadId.matches("[0-9a-f-]{36}")) {
      throw new IllegalArgumentException("Invalid upload id");
    }
    return root.resolve(".multipart").resolve(uploadId);
  }

  private static String md5(Path p) throws IOException {
    MessageDigest md5 = md5Digest();
    try (InputStream in = new DigestInputStream(Files.newInputStream(p), md5)) {
      in.transferTo(OutputStream.nullOutputStream());
    }
    return HexFormat.of().formatHex(md5.digest());
  }

  private static MessageDigest md5Digest() {
    try {
      return MessageDigest.getInstance("MD5");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static void deleteRecursively(Path dir) {
    if (!Files.exists(dir)) {
      return;
    }
    try (Stream<Path> s = Files.walk(dir)) {
      List<Path> paths = new ArrayList<>(s.toList());
      paths.sort(Comparator.reverseOrder());
      for (Path p : paths) {
        Files.deleteIfExists(p);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String stripQuotes(String s) {
    return s.replace("\"", "");
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }
}
