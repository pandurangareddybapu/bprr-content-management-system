package com.bprr.ecm.storage.application;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;

/**
 * Provider-neutral object storage port. Implementations: S3-compatible
 * (Ceph RGW in production) and a local filesystem adapter for development.
 * Object keys are opaque identifiers, never authorization.
 */
public interface StoragePort {

  record ObjectStat(long size, String etag, String contentType) {}
  record PartInfo(int partNumber, String etag, long size) {}
  record CompletedPart(int partNumber, String etag) {}
  record Download(String fileName, String contentType, boolean inline) {}

  String providerName();

  void ensureBucket(String bucket);

  String initMultipart(String bucket, String key, String contentType);

  URI presignUploadPart(String bucket, String key, String uploadId, int partNumber, Duration ttl);

  URI presignPut(String bucket, String key, String contentType, Duration ttl);

  List<PartInfo> listParts(String bucket, String key, String uploadId);

  void completeMultipart(String bucket, String key, String uploadId, List<CompletedPart> parts);

  void abortMultipart(String bucket, String key, String uploadId);

  /** Returns null when the object does not exist. */
  ObjectStat stat(String bucket, String key);

  InputStream open(String bucket, String key);

  void put(String bucket, String key, InputStream data, long size, String contentType);

  void copy(String srcBucket, String srcKey, String dstBucket, String dstKey);

  void delete(String bucket, String key);

  URI presignGet(String bucket, String key, Duration ttl, Download download);
}
