import { describe, expect, it, vi } from "vitest";
import { UploadTask, type PartTransport, type UploadSource } from "./upload-manager";

function fakeApi(partCount: number) {
  const calls: string[] = [];
  const api = {
    POST: vi.fn(async (path: string, init: { body?: { partNumbers?: number[] } }) => {
      calls.push(path);
      if (path === "/api/v1/uploads") {
        return { data: { uploadId: "u1", documentId: "d1", uploadStrategy: "MULTIPART", partSizeBytes: 4, partCount } };
      }
      if (path.endsWith("/parts")) {
        return { data: (init.body?.partNumbers ?? []).map((n) => ({ partNumber: n, url: `https://s3/part/${n}` })) };
      }
      if (path.endsWith("/complete")) {
        return { data: { uploadId: "u1", documentId: "d1", versionId: "v1", versionNumber: 1, status: "COMPLETED" } };
      }
      return { data: {} };
    }),
    GET: vi.fn(async () => ({ data: { uploadedParts: [] } })),
  };
  return { api, calls };
}

const source = (bytes: number): UploadSource => ({
  name: "a.bin", size: bytes, type: "application/octet-stream",
  slice: (s, e) => new Uint8Array(e - s),
});

describe("UploadTask", () => {
  it("uploads all parts and completes with sorted ETags", async () => {
    const { api } = fakeApi(3);
    const put = vi.fn(async (url: string, _b: unknown, _s: AbortSignal, p: (n: number) => void) => {
      p(4);
      return `"etag-${url.split("/").pop()}"`;
    });
    const task = new UploadTask(api as never, { put } as PartTransport, source(10), { folderId: "f" }, { concurrency: 2 });
    const result = await task.start();
    expect(result.state).toBe("done");
    expect(put).toHaveBeenCalledTimes(3);
    const complete = api.POST.mock.calls.find((c) => String(c[0]).endsWith("/complete"))!;
    expect((complete[1] as { body: { parts: unknown[] } }).body.parts).toEqual([
      { partNumber: 1, etag: '"etag-1"' }, { partNumber: 2, etag: '"etag-2"' }, { partNumber: 3, etag: '"etag-3"' },
    ]);
  });

  it("retries a failed part", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { api } = fakeApi(1);
    let first = true;
    const put = vi.fn(async () => {
      if (first) {
        first = false;
        throw new Error("network");
      }
      return '"ok"';
    });
    const task = new UploadTask(api as never, { put } as PartTransport, source(4), {}, { maxRetries: 2 });
    const promise = task.start();
    await vi.runAllTimersAsync();
    expect((await promise).state).toBe("done");
    expect(put).toHaveBeenCalledTimes(2);
    vi.useRealTimers();
  });
});
