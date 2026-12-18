package com.bprr.ecm.common.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Strongly typed platform configuration (prefix {@code ecm}). */
@ConfigurationProperties(prefix = "ecm")
public class EcmProperties {

  private final Security security = new Security();
  private final Storage storage = new Storage();
  private final Events events = new Events();
  private final Processing processing = new Processing();
  private final Search search = new Search();
  private final Policy policy = new Policy();
  private final Cors cors = new Cors();
  private final Seed seed = new Seed();
  private final Retention retention = new Retention();
  private String publicBaseUrl = "http://localhost:8080";
  private String webBaseUrl = "http://localhost:5173";

  public Security getSecurity() { return security; }
  public Storage getStorage() { return storage; }
  public Events getEvents() { return events; }
  public Processing getProcessing() { return processing; }
  public Search getSearch() { return search; }
  public Policy getPolicy() { return policy; }
  public Cors getCors() { return cors; }
  public Seed getSeed() { return seed; }
  public Retention getRetention() { return retention; }
  public String getPublicBaseUrl() { return publicBaseUrl; }
  public void setPublicBaseUrl(String v) { this.publicBaseUrl = v; }
  public String getWebBaseUrl() { return webBaseUrl; }
  public void setWebBaseUrl(String v) { this.webBaseUrl = v; }

  /** Authentication: {@code local} issues HS256 tokens (development), {@code oidc} trusts Keycloak. */
  public static class Security {
    private String mode = "local";
    private String jwtSecret = "change-me-change-me-change-me-change-me-0123456789";
    private Duration tokenTtl = Duration.ofHours(8);
    private String issuerUri;
    private String jwkSetUri;
    private String audience;
    private String oidcClientId = "ecm-web";
    private boolean jitProvisioning = true;
    private String defaultTenantSlug = "acme";
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }
    public Duration getTokenTtl() { return tokenTtl; }
    public void setTokenTtl(Duration tokenTtl) { this.tokenTtl = tokenTtl; }
    public String getIssuerUri() { return issuerUri; }
    public void setIssuerUri(String issuerUri) { this.issuerUri = issuerUri; }
    public String getJwkSetUri() { return jwkSetUri; }
    public void setJwkSetUri(String jwkSetUri) { this.jwkSetUri = jwkSetUri; }
    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public String getOidcClientId() { return oidcClientId; }
    public void setOidcClientId(String oidcClientId) { this.oidcClientId = oidcClientId; }
    public boolean isJitProvisioning() { return jitProvisioning; }
    public void setJitProvisioning(boolean jitProvisioning) { this.jitProvisioning = jitProvisioning; }
    public String getDefaultTenantSlug() { return defaultTenantSlug; }
    public void setDefaultTenantSlug(String defaultTenantSlug) { this.defaultTenantSlug = defaultTenantSlug; }
    public boolean isOidc() { return "oidc".equalsIgnoreCase(mode); }
  }

  /** Object storage: {@code local} (signed-URL filesystem emulation) or {@code s3} (Ceph RGW / any S3 API). */
  public static class Storage {
    private String provider = "local";
    private String localRoot = "./data/objects";
    private String signingSecret = "storage-signing-secret-change-me-0123456789";
    private String bucketPrefix = "company-";
    private Duration uploadUrlTtl = Duration.ofMinutes(15);
    private Duration downloadUrlTtl = Duration.ofMinutes(5);
    private Duration uploadSessionTtl = Duration.ofHours(24);
    private long partSizeBytes = 8L * 1024 * 1024;
    private long singlePartThresholdBytes = 16L * 1024 * 1024;
    private long maxFileSizeBytes = 50L * 1024 * 1024 * 1024;
    private List<String> blockedMimeTypes = new ArrayList<>(List.of(
        "application/x-msdownload", "application/x-dosexec", "application/x-executable",
        "application/x-sh", "application/x-msdos-program", "application/java-archive"));
    private final S3 s3 = new S3();
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getLocalRoot() { return localRoot; }
    public void setLocalRoot(String localRoot) { this.localRoot = localRoot; }
    public String getSigningSecret() { return signingSecret; }
    public void setSigningSecret(String signingSecret) { this.signingSecret = signingSecret; }
    public String getBucketPrefix() { return bucketPrefix; }
    public void setBucketPrefix(String bucketPrefix) { this.bucketPrefix = bucketPrefix; }
    public Duration getUploadUrlTtl() { return uploadUrlTtl; }
    public void setUploadUrlTtl(Duration uploadUrlTtl) { this.uploadUrlTtl = uploadUrlTtl; }
    public Duration getDownloadUrlTtl() { return downloadUrlTtl; }
    public void setDownloadUrlTtl(Duration downloadUrlTtl) { this.downloadUrlTtl = downloadUrlTtl; }
    public Duration getUploadSessionTtl() { return uploadSessionTtl; }
    public void setUploadSessionTtl(Duration uploadSessionTtl) { this.uploadSessionTtl = uploadSessionTtl; }
    public long getPartSizeBytes() { return partSizeBytes; }
    public void setPartSizeBytes(long partSizeBytes) { this.partSizeBytes = partSizeBytes; }
    public long getSinglePartThresholdBytes() { return singlePartThresholdBytes; }
    public void setSinglePartThresholdBytes(long v) { this.singlePartThresholdBytes = v; }
    public long getMaxFileSizeBytes() { return maxFileSizeBytes; }
    public void setMaxFileSizeBytes(long maxFileSizeBytes) { this.maxFileSizeBytes = maxFileSizeBytes; }
    public List<String> getBlockedMimeTypes() { return blockedMimeTypes; }
    public void setBlockedMimeTypes(List<String> blockedMimeTypes) { this.blockedMimeTypes = blockedMimeTypes; }
    public S3 getS3() { return s3; }
  }

  public static class S3 {
    private String endpoint = "http://localhost:8333";
    private String publicEndpoint;
    private String region = "us-east-1";
    private String accessKey = "ecm";
    private String secretKey = "ecm-secret";
    private boolean pathStyle = true;
    private boolean createBuckets = true;
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getPublicEndpoint() { return publicEndpoint; }
    public void setPublicEndpoint(String publicEndpoint) { this.publicEndpoint = publicEndpoint; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public String getAccessKey() { return accessKey; }
    public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
    public String getSecretKey() { return secretKey; }
    public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
    public boolean isPathStyle() { return pathStyle; }
    public void setPathStyle(boolean pathStyle) { this.pathStyle = pathStyle; }
    public boolean isCreateBuckets() { return createBuckets; }
    public void setCreateBuckets(boolean createBuckets) { this.createBuckets = createBuckets; }
  }

  /** Event transport for the transactional outbox: {@code local} in-process bus or {@code kafka}. */
  public static class Events {
    private String publisher = "local";
    private int relayBatchSize = 100;
    private long relayIntervalMs = 500;
    private String topicPrefix = "";
    private int consumerThreads = 4;
    private boolean consume = true;
    private List<String> consumers = new ArrayList<>();
    /** false on API-only pods: they publish events but run no consumers. */
    public boolean isConsume() { return consume; }
    public void setConsume(boolean consume) { this.consume = consume; }
    /** Consumer names to run on this pod (empty = all), e.g. ocr-worker,media-worker for a dedicated pool. */
    public List<String> getConsumers() { return consumers; }
    public void setConsumers(List<String> consumers) { this.consumers = consumers; }
    public String getPublisher() { return publisher; }
    public void setPublisher(String publisher) { this.publisher = publisher; }
    public int getRelayBatchSize() { return relayBatchSize; }
    public void setRelayBatchSize(int relayBatchSize) { this.relayBatchSize = relayBatchSize; }
    public long getRelayIntervalMs() { return relayIntervalMs; }
    public void setRelayIntervalMs(long relayIntervalMs) { this.relayIntervalMs = relayIntervalMs; }
    public String getTopicPrefix() { return topicPrefix; }
    public void setTopicPrefix(String topicPrefix) { this.topicPrefix = topicPrefix; }
    public int getConsumerThreads() { return consumerThreads; }
    public void setConsumerThreads(int consumerThreads) { this.consumerThreads = consumerThreads; }
  }

  public static class Processing {
    private int maxAttempts = 5;
    private Duration retryBaseDelay = Duration.ofSeconds(5);
    private int maxExtractedChars = 500_000;
    private long maxExtractBytes = 512L * 1024 * 1024;
    private boolean clamavEnabled = false;
    private String clamavHost = "localhost";
    private int clamavPort = 3310;
    private boolean ocrEnabled = true;
    private String tesseractCommand = "tesseract";
    private boolean mediaEnabled = true;
    private String ffmpegCommand = "ffmpeg";
    private Duration toolTimeout = Duration.ofMinutes(10);
    private int thumbnailSize = 320;
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public Duration getRetryBaseDelay() { return retryBaseDelay; }
    public void setRetryBaseDelay(Duration retryBaseDelay) { this.retryBaseDelay = retryBaseDelay; }
    public int getMaxExtractedChars() { return maxExtractedChars; }
    public void setMaxExtractedChars(int maxExtractedChars) { this.maxExtractedChars = maxExtractedChars; }
    public long getMaxExtractBytes() { return maxExtractBytes; }
    public void setMaxExtractBytes(long maxExtractBytes) { this.maxExtractBytes = maxExtractBytes; }
    public boolean isClamavEnabled() { return clamavEnabled; }
    public void setClamavEnabled(boolean clamavEnabled) { this.clamavEnabled = clamavEnabled; }
    public String getClamavHost() { return clamavHost; }
    public void setClamavHost(String clamavHost) { this.clamavHost = clamavHost; }
    public int getClamavPort() { return clamavPort; }
    public void setClamavPort(int clamavPort) { this.clamavPort = clamavPort; }
    public boolean isOcrEnabled() { return ocrEnabled; }
    public void setOcrEnabled(boolean ocrEnabled) { this.ocrEnabled = ocrEnabled; }
    public String getTesseractCommand() { return tesseractCommand; }
    public void setTesseractCommand(String tesseractCommand) { this.tesseractCommand = tesseractCommand; }
    public boolean isMediaEnabled() { return mediaEnabled; }
    public void setMediaEnabled(boolean mediaEnabled) { this.mediaEnabled = mediaEnabled; }
    public String getFfmpegCommand() { return ffmpegCommand; }
    public void setFfmpegCommand(String ffmpegCommand) { this.ffmpegCommand = ffmpegCommand; }
    public Duration getToolTimeout() { return toolTimeout; }
    public void setToolTimeout(Duration toolTimeout) { this.toolTimeout = toolTimeout; }
    public int getThumbnailSize() { return thumbnailSize; }
    public void setThumbnailSize(int thumbnailSize) { this.thumbnailSize = thumbnailSize; }
  }

  /** Search engine: {@code postgres} (built-in full text) or {@code opensearch}. */
  public static class Search {
    private String engine = "postgres";
    private String opensearchUrl = "http://localhost:9200";
    private String opensearchUsername;
    private String opensearchPassword;
    private String indexPrefix = "dms-";
    private int maxPageSize = 100;
    public String getEngine() { return engine; }
    public void setEngine(String engine) { this.engine = engine; }
    public String getOpensearchUrl() { return opensearchUrl; }
    public void setOpensearchUrl(String opensearchUrl) { this.opensearchUrl = opensearchUrl; }
    public String getOpensearchUsername() { return opensearchUsername; }
    public void setOpensearchUsername(String v) { this.opensearchUsername = v; }
    public String getOpensearchPassword() { return opensearchPassword; }
    public void setOpensearchPassword(String v) { this.opensearchPassword = v; }
    public String getIndexPrefix() { return indexPrefix; }
    public void setIndexPrefix(String indexPrefix) { this.indexPrefix = indexPrefix; }
    public int getMaxPageSize() { return maxPageSize; }
    public void setMaxPageSize(int maxPageSize) { this.maxPageSize = maxPageSize; }
  }

  /** Optional Open Policy Agent integration for attribute-based (ABAC) decisions. */
  public static class Policy {
    private String opaUrl;
    private boolean failClosed = true;
    public String getOpaUrl() { return opaUrl; }
    public void setOpaUrl(String opaUrl) { this.opaUrl = opaUrl; }
    public boolean isFailClosed() { return failClosed; }
    public void setFailClosed(boolean failClosed) { this.failClosed = failClosed; }
  }

  public static class Cors {
    private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5173", "http://localhost:4173"));
    public List<String> getAllowedOrigins() { return allowedOrigins; }
    public void setAllowedOrigins(List<String> allowedOrigins) { this.allowedOrigins = allowedOrigins; }
  }

  public static class Seed {
    private boolean enabled = true;
    private String adminPassword = "admin123";
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getAdminPassword() { return adminPassword; }
    public void setAdminPassword(String adminPassword) { this.adminPassword = adminPassword; }
  }

  public static class Retention {
    private Duration trashRetention = Duration.ofDays(30);
    private String enforcementCron = "0 15 2 * * *";
    public Duration getTrashRetention() { return trashRetention; }
    public void setTrashRetention(Duration trashRetention) { this.trashRetention = trashRetention; }
    public String getEnforcementCron() { return enforcementCron; }
    public void setEnforcementCron(String enforcementCron) { this.enforcementCron = enforcementCron; }
  }
}
