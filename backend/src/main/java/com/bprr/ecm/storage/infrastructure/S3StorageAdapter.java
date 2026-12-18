package com.bprr.ecm.storage.infrastructure;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.storage.application.StoragePort;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ContentDisposition;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListPartsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * S3-compatible adapter for Ceph Object Gateway (RGW) or any S3 API. Uses
 * path-style addressing by default, presigned part/object URLs for direct
 * client transfer and server-side (multipart) copy for promotion between buckets.
 */
@Component
@ConditionalOnProperty(prefix = "ecm.storage", name = "provider", havingValue = "s3")
public class S3StorageAdapter implements StoragePort {

  private static final long MAX_SINGLE_COPY = 5L * 1024 * 1024 * 1024;
  private static final long COPY_PART_SIZE = 512L * 1024 * 1024;

  private final S3Client s3;
  private final S3Presigner presigner;

  public S3StorageAdapter(EcmProperties props) {
    EcmProperties.S3 cfg = props.getStorage().getS3();
    StaticCredentialsProvider creds = StaticCredentialsProvider.create(
        AwsBasicCredentials.create(cfg.getAccessKey(), cfg.getSecretKey()));
    S3Configuration s3cfg = S3Configuration.builder().pathStyleAccessEnabled(cfg.isPathStyle()).build();
    this.s3 = S3Client.builder()
        .endpointOverride(URI.create(cfg.getEndpoint()))
        .region(Region.of(cfg.getRegion()))
        .credentialsProvider(creds)
        .serviceConfiguration(s3cfg)
        .build();
    String publicEndpoint = cfg.getPublicEndpoint() == null || cfg.getPublicEndpoint().isBlank()
        ? cfg.getEndpoint() : cfg.getPublicEndpoint();
    this.presigner = S3Presigner.builder()
        .endpointOverride(URI.create(publicEndpoint))
        .region(Region.of(cfg.getRegion()))
        .credentialsProvider(creds)
        .serviceConfiguration(s3cfg)
        .build();
  }

  @Override
  public String providerName() {
    return "s3";
  }

  @Override
  public void ensureBucket(String bucket) {
    try {
      s3.headBucket(b -> b.bucket(bucket));
    } catch (NoSuchBucketException e) {
      s3.createBucket(b -> b.bucket(bucket));
    } catch (S3Exception e) {
      if (e.statusCode() == 404) {
        s3.createBucket(b -> b.bucket(bucket));
      } else {
        throw e;
      }
    }
  }

  @Override
  public String initMultipart(String bucket, String key, String contentType) {
    return s3.createMultipartUpload(b -> b.bucket(bucket).key(key).contentType(contentType)).uploadId();
  }

  @Override
  public URI presignUploadPart(String bucket, String key, String uploadId, int partNumber, Duration ttl) {
    return toUri(presigner.presignUploadPart(p -> p.signatureDuration(ttl)
        .uploadPartRequest(r -> r.bucket(bucket).key(key).uploadId(uploadId).partNumber(partNumber))).url());
  }

  @Override
  public URI presignPut(String bucket, String key, String contentType, Duration ttl) {
    return toUri(presigner.presignPutObject(p -> p.signatureDuration(ttl)
        .putObjectRequest(r -> r.bucket(bucket).key(key))).url());
  }

  @Override
  public List<PartInfo> listParts(String bucket, String key, String uploadId) {
    List<PartInfo> parts = new ArrayList<>();
    Integer marker = null;
    while (true) {
      Integer m = marker;
      ListPartsResponse resp = s3.listParts(b -> {
        b.bucket(bucket).key(key).uploadId(uploadId).maxParts(1000);
        if (m != null) {
          b.partNumberMarker(m);
        }
      });
      resp.parts().forEach(p -> parts.add(new PartInfo(p.partNumber(), p.eTag(), p.size())));
      if (!Boolean.TRUE.equals(resp.isTruncated())) {
        break;
      }
      marker = resp.nextPartNumberMarker();
    }
    return parts;
  }

  @Override
  public void completeMultipart(String bucket, String key, String uploadId, List<CompletedPart> parts) {
    List<software.amazon.awssdk.services.s3.model.CompletedPart> completed = parts.stream()
        .sorted(Comparator.comparingInt(CompletedPart::partNumber))
        .map(p -> software.amazon.awssdk.services.s3.model.CompletedPart.builder()
            .partNumber(p.partNumber()).eTag(p.etag()).build())
        .toList();
    s3.completeMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId)
        .multipartUpload(CompletedMultipartUpload.builder().parts(completed).build()));
  }

  @Override
  public void abortMultipart(String bucket, String key, String uploadId) {
    try {
      s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId));
    } catch (S3Exception e) {
      if (e.statusCode() != 404) {
        throw e;
      }
    }
  }

  @Override
  public ObjectStat stat(String bucket, String key) {
    try {
      HeadObjectResponse h = s3.headObject(b -> b.bucket(bucket).key(key));
      return new ObjectStat(h.contentLength(), h.eTag(), h.contentType());
    } catch (NoSuchKeyException e) {
      return null;
    } catch (S3Exception e) {
      if (e.statusCode() == 404) {
        return null;
      }
      throw e;
    }
  }

  @Override
  public InputStream open(String bucket, String key) {
    return s3.getObject(b -> b.bucket(bucket).key(key));
  }

  @Override
  public void put(String bucket, String key, InputStream data, long size, String contentType) {
    s3.putObject(b -> b.bucket(bucket).key(key).contentType(contentType), RequestBody.fromInputStream(data, size));
  }

  @Override
  public void copy(String srcBucket, String srcKey, String dstBucket, String dstKey) {
    ObjectStat st = stat(srcBucket, srcKey);
    if (st == null) {
      throw new IllegalStateException("Source object missing: " + srcBucket + "/" + srcKey);
    }
    if (st.size() <= MAX_SINGLE_COPY) {
      s3.copyObject(b -> b.sourceBucket(srcBucket).sourceKey(srcKey).destinationBucket(dstBucket).destinationKey(dstKey));
      return;
    }
    String uploadId = initMultipart(dstBucket, dstKey, st.contentType());
    try {
      List<CompletedPart> parts = new ArrayList<>();
      int partNumber = 1;
      for (long pos = 0; pos < st.size(); pos += COPY_PART_SIZE, partNumber++) {
        long end = Math.min(pos + COPY_PART_SIZE, st.size()) - 1;
        int pn = partNumber;
        long start = pos;
        String etag = s3.uploadPartCopy(b -> b.sourceBucket(srcBucket).sourceKey(srcKey)
            .destinationBucket(dstBucket).destinationKey(dstKey).uploadId(uploadId).partNumber(pn)
            .copySourceRange("bytes=" + start + "-" + end)).copyPartResult().eTag();
        parts.add(new CompletedPart(pn, etag));
      }
      completeMultipart(dstBucket, dstKey, uploadId, parts);
    } catch (RuntimeException e) {
      abortMultipart(dstBucket, dstKey, uploadId);
      throw e;
    }
  }

  @Override
  public void delete(String bucket, String key) {
    s3.deleteObject(b -> b.bucket(bucket).key(key));
  }

  @Override
  public URI presignGet(String bucket, String key, Duration ttl, Download download) {
    return toUri(presigner.presignGetObject(p -> p.signatureDuration(ttl).getObjectRequest(r -> {
      r.bucket(bucket).key(key);
      if (download != null) {
        if (download.fileName() != null) {
          r.responseContentDisposition((download.inline() ? ContentDisposition.inline() : ContentDisposition.attachment())
              .filename(download.fileName(), java.nio.charset.StandardCharsets.UTF_8).build().toString());
        }
        if (download.contentType() != null) {
          r.responseContentType(download.contentType());
        }
      }
    })).url());
  }

  private static URI toUri(java.net.URL url) {
    try {
      return url.toURI();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
