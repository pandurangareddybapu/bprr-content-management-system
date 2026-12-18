package com.bprr.ecm.storage.application;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.storage.domain.StorageObject;
import com.bprr.ecm.storage.infrastructure.StorageObjectRepository;
import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Storage application service: logical buckets, object-key layout and
 * object references. Keys follow
 * {@code /{tenant-id}/{content-type}/{yyyy}/{mm}/{document-id}/{version-id}/{kind}}.
 */
@Service
public class StorageService {
  private static final Logger log = LoggerFactory.getLogger(StorageService.class);

  public enum Area {
    ORIGINALS("originals"), PREVIEWS("previews"), THUMBNAILS("thumbnails"), TRANSCODED("transcoded"),
    OCR("ocr"), ARCHIVE("archive"), QUARANTINE("quarantine"), STAGING("staging");

    private final String suffix;
    Area(String suffix) { this.suffix = suffix; }
    public String suffix() { return suffix; }
  }

  private final StoragePort port;
  private final StorageObjectRepository objects;
  private final EcmProperties props;

  public StorageService(StoragePort port, StorageObjectRepository objects, EcmProperties props) {
    this.port = port;
    this.objects = objects;
    this.props = props;
  }

  @PostConstruct
  void initBuckets() {
    if ("s3".equals(port.providerName()) && !props.getStorage().getS3().isCreateBuckets()) {
      return;
    }
    for (Area a : Area.values()) {
      try {
        port.ensureBucket(bucket(a));
      } catch (RuntimeException e) {
        log.warn("Could not ensure bucket {}: {}", bucket(a), e.getMessage());
      }
    }
  }

  public StoragePort port() {
    return port;
  }

  public String bucket(Area area) {
    return props.getStorage().getBucketPrefix() + area.suffix();
  }

  public String key(UUID tenantId, String category, UUID documentId, UUID versionId, String kind) {
    ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
    return String.format("%s/%s/%04d/%02d/%s/%s/%s", tenantId, category.toLowerCase(), now.getYear(),
        now.getMonthValue(), documentId, versionId, kind);
  }

  public StorageObject register(UUID tenantId, Area area, String key, long size, String contentType, String state) {
    StorageObject o = new StorageObject(Ids.newId(), tenantId, port.providerName(), bucket(area), key, size,
        contentType, state);
    return objects.saveAndFlush(o);
  }

  /** Stores a worker-produced derivative (thumbnail, preview, transcoded media). */
  public StorageObject storeDerivative(UUID tenantId, Area area, String key, InputStream data, long size,
                                       String contentType) {
    port.put(bucket(area), key, data, size, contentType);
    return register(tenantId, area, key, size, contentType, StorageObject.ACTIVE);
  }

  public URI downloadUrl(StorageObject o, String fileName, String contentType, boolean inline) {
    return port.presignGet(o.getBucket(), o.getObjectKey(), props.getStorage().getDownloadUrlTtl(),
        new StoragePort.Download(fileName, contentType, inline));
  }

  public Instant downloadExpiry() {
    return Instant.now().plus(props.getStorage().getDownloadUrlTtl());
  }

  public InputStream open(StorageObject o) {
    return port.open(o.getBucket(), o.getObjectKey());
  }

  /** Deletes the binary and marks the reference deleted (metadata row kept for audit). */
  public void purge(StorageObject o) {
    try {
      port.delete(o.getBucket(), o.getObjectKey());
    } catch (RuntimeException e) {
      log.warn("Failed deleting object {}/{}: {}", o.getBucket(), o.getObjectKey(), e.getMessage());
    }
    o.setState(StorageObject.DELETED);
    o.setDeletedAt(Instant.now());
  }

  public List<StoragePort.PartInfo> listParts(String bucket, String key, String uploadId) {
    return port.listParts(bucket, key, uploadId);
  }
}
