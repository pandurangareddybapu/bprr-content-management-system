/**
 * Resumable, direct-to-object-storage upload engine shared by web and mobile.
 *
 * 1. POST /uploads (authorization, quota and type checks happen server-side)
 * 2. POST /uploads/{id}/parts  -> short-lived presigned part URLs
 * 3. PUT each part directly to object storage (parallel, retried)
 * 4. POST /uploads/{id}/complete -> the backend verifies size/checksum and queues processing
 *
 * Interrupted uploads resume from GET /uploads/{id}, which lists parts already stored.
 */
import type { ApiClient, CompleteResult, UploadView } from "@ecm/api-client";

export interface UploadSource {
  name: string;
  size: number;
  type: string;
  /** Returns the bytes in [start, end). */
  slice(start: number, end: number): Promise<Blob | ArrayBuffer | Uint8Array> | Blob | ArrayBuffer | Uint8Array;
}

export interface PartTransport {
  /** PUTs one part and returns the ETag header value. */
  put(url: string, body: Blob | ArrayBuffer | Uint8Array, signal: AbortSignal,
      onProgress: (loaded: number) => void): Promise<string>;
}

export type UploadState = "queued" | "hashing" | "uploading" | "paused" | "completing" | "done" | "error" | "cancelled";

export interface UploadTarget {
  folderId?: string | null;
  documentId?: string | null;
  comment?: string;
  checkin?: boolean;
  tags?: string[];
}

export interface UploadSnapshot {
  id: string;
  fileName: string;
  size: number;
  uploaded: number;
  state: UploadState;
  error?: string;
  uploadId?: string;
  documentId?: string;
  result?: CompleteResult;
}

export interface UploadOptions {
  concurrency?: number;
  maxRetries?: number;
  /** Optional SHA-256 hex digest provider (only used below hashLimitBytes). */
  hasher?: (source: UploadSource) => Promise<string>;
  hashLimitBytes?: number;
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export class UploadTask {
  readonly id: string;
  private snapshot: UploadSnapshot;
  private controllers = new Set<AbortController>();
  private partProgress = new Map<number, number>();
  private completedParts = new Map<number, string>();
  private listeners = new Set<(s: UploadSnapshot) => void>();
  private session?: UploadView;

  constructor(
    private readonly api: ApiClient,
    private readonly transport: PartTransport,
    readonly source: UploadSource,
    readonly target: UploadTarget,
    private readonly options: UploadOptions = {},
  ) {
    this.id = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
    this.snapshot = { id: this.id, fileName: source.name, size: source.size, uploaded: 0, state: "queued" };
  }

  get state(): UploadSnapshot {
    return this.snapshot;
  }

  subscribe(listener: (s: UploadSnapshot) => void): () => void {
    this.listeners.add(listener);
    listener(this.snapshot);
    return () => this.listeners.delete(listener);
  }

  private update(patch: Partial<UploadSnapshot>) {
    this.snapshot = { ...this.snapshot, ...patch };
    this.listeners.forEach((l) => l(this.snapshot));
  }

  private bytesDone(): number {
    let total = 0;
    this.partProgress.forEach((v) => (total += v));
    return Math.min(total, this.source.size);
  }

  /** Starts or resumes the upload. Resolves when finished, paused or cancelled. */
  async start(): Promise<UploadSnapshot> {
    if (this.snapshot.state === "done" || this.snapshot.state === "cancelled") return this.snapshot;
    try {
      if (!this.session) {
        let checksum: string | undefined;
        const limit = this.options.hashLimitBytes ?? 64 * 1024 * 1024;
        if (this.options.hasher && this.source.size <= limit) {
          this.update({ state: "hashing" });
          checksum = await this.options.hasher(this.source);
        }
        const init = this.target.documentId
          ? await this.api.POST("/api/v1/documents/{id}/versions", {
              params: { path: { id: this.target.documentId } },
              body: { fileName: this.source.name, mimeType: this.source.type || "application/octet-stream",
                sizeBytes: this.source.size, checksumSha256: checksum, comment: this.target.comment,
                checkin: this.target.checkin },
            })
          : await this.api.POST("/api/v1/uploads", {
              body: { folderId: this.target.folderId ?? undefined, fileName: this.source.name,
                mimeType: this.source.type || "application/octet-stream", sizeBytes: this.source.size,
                checksumSha256: checksum, tags: this.target.tags },
            });
        this.session = init.data as UploadView;
        this.update({ uploadId: this.session.uploadId, documentId: this.session.documentId });
      } else {
        // Resume: ask the server which parts are already stored.
        const current = await this.api.GET("/api/v1/uploads/{id}", { params: { path: { id: this.session.uploadId } } });
        const view = current.data as UploadView;
        this.completedParts.clear();
        this.partProgress.clear();
        for (const p of view.uploadedParts ?? []) {
          if (p.partNumber && p.etag) {
            this.completedParts.set(p.partNumber, p.etag);
            this.partProgress.set(p.partNumber, p.size ?? 0);
          }
        }
      }
      this.update({ state: "uploading", uploaded: this.bytesDone(), error: undefined });
      await this.uploadParts();
      if ((this.snapshot.state as UploadState) !== "uploading") return this.snapshot;
      this.update({ state: "completing" });
      const parts = [...this.completedParts.entries()].sort((a, b) => a[0] - b[0])
        .map(([partNumber, etag]) => ({ partNumber, etag }));
      const done = await this.api.POST("/api/v1/uploads/{id}/complete", {
        params: { path: { id: this.session.uploadId } },
        body: { parts: this.session.uploadStrategy === "SINGLE" ? [] : parts },
      });
      this.update({ state: "done", uploaded: this.source.size, result: done.data as CompleteResult,
        documentId: (done.data as CompleteResult).documentId });
    } catch (e) {
      const current = this.snapshot.state as UploadState;
      if (current === "paused" || current === "cancelled") return this.snapshot;
      this.update({ state: "error", error: e instanceof Error ? e.message : String(e) });
    }
    return this.snapshot;
  }

  private async uploadParts() {
    const s = this.session!;
    const partSize = s.partSizeBytes;
    const pending: number[] = [];
    for (let n = 1; n <= s.partCount; n++) if (!this.completedParts.has(n)) pending.push(n);
    const concurrency = Math.max(1, this.options.concurrency ?? 3);
    const urls = new Map<number, string>();

    const fetchUrls = async (numbers: number[]) => {
      const res = await this.api.POST("/api/v1/uploads/{id}/parts", {
        params: { path: { id: s.uploadId } },
        body: { partNumbers: numbers },
      });
      for (const p of res.data ?? []) if (p.partNumber && p.url) urls.set(p.partNumber, p.url);
    };

    const worker = async () => {
      while (pending.length && this.snapshot.state === "uploading") {
        const n = pending.shift()!;
        if (!urls.has(n)) await fetchUrls([n, ...pending.slice(0, 49).filter((x) => !urls.has(x))]);
        const start = (n - 1) * partSize;
        const end = Math.min(start + partSize, this.source.size);
        const body = await this.source.slice(start, end);
        let attempt = 0;
        for (;;) {
          const controller = new AbortController();
          this.controllers.add(controller);
          try {
            const etag = await this.transport.put(urls.get(n)!, body, controller.signal, (loaded) => {
              this.partProgress.set(n, loaded);
              this.update({ uploaded: this.bytesDone() });
            });
            this.completedParts.set(n, etag);
            this.partProgress.set(n, end - start);
            this.update({ uploaded: this.bytesDone() });
            break;
          } catch (e) {
            if (controller.signal.aborted) throw e;
            attempt++;
            if (attempt > (this.options.maxRetries ?? 4)) throw e;
            this.partProgress.set(n, 0);
            await sleep(500 * 2 ** attempt);
            urls.delete(n);
            await fetchUrls([n]); // the URL may have expired
          } finally {
            this.controllers.delete(controller);
          }
        }
      }
    };
    await Promise.all(Array.from({ length: Math.min(concurrency, pending.length || 1) }, worker));
  }

  pause() {
    if (this.snapshot.state !== "uploading") return;
    this.update({ state: "paused" });
    this.controllers.forEach((c) => c.abort());
  }

  async resume() {
    if (this.snapshot.state !== "paused" && this.snapshot.state !== "error") return this.snapshot;
    this.update({ state: "queued" });
    return this.start();
  }

  async cancel() {
    const previous = this.snapshot.state;
    this.update({ state: "cancelled" });
    this.controllers.forEach((c) => c.abort());
    if (this.session && previous !== "done") {
      await this.api.POST("/api/v1/uploads/{id}/abort", { params: { path: { id: this.session.uploadId } } })
        .catch(() => undefined);
    }
  }
}

/** Default transport using fetch (no per-byte progress; reports completion per part). */
export const fetchTransport: PartTransport = {
  async put(url, body, signal, onProgress) {
    const res = await fetch(url, { method: "PUT", body: body as BodyInit, signal });
    if (!res.ok) throw new Error(`Part upload failed with HTTP ${res.status}`);
    const size = body instanceof Blob ? body.size : (body as ArrayBuffer).byteLength;
    onProgress(size);
    return res.headers.get("ETag") ?? "";
  },
};
