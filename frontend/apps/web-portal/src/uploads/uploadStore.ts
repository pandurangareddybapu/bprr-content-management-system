import { type PartTransport, UploadTask, type UploadSnapshot, type UploadSource, type UploadTarget } from "@ecm/shared";
import { create } from "zustand";
import { api, queryClient } from "../api/client";

/** XHR transport so the UI gets byte-level progress for each part. */
const xhrTransport: PartTransport = {
  put(url, body, signal, onProgress) {
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open("PUT", url);
      xhr.upload.onprogress = (e) => onProgress(e.loaded);
      xhr.onload = () => (xhr.status >= 200 && xhr.status < 300
        ? resolve(xhr.getResponseHeader("ETag") ?? "")
        : reject(new Error(`Storage rejected part (HTTP ${xhr.status})`)));
      xhr.onerror = () => reject(new Error("Network error while uploading"));
      signal.addEventListener("abort", () => {
        xhr.abort();
        reject(new DOMException("Aborted", "AbortError"));
      });
      xhr.send(body as XMLHttpRequestBodyInit);
    });
  },
};

async function sha256(source: UploadSource): Promise<string> {
  const blob = (await source.slice(0, source.size)) as Blob;
  const digest = await crypto.subtle.digest("SHA-256", await blob.arrayBuffer());
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function fileSource(file: File): UploadSource {
  return { name: file.name, size: file.size, type: file.type, slice: (s, e) => file.slice(s, e) };
}

interface UploadEntry extends UploadSnapshot {
  target: UploadTarget;
}

interface UploadStore {
  tasks: UploadEntry[];
  add: (files: File[], target: UploadTarget) => void;
  pause: (id: string) => void;
  resume: (id: string) => void;
  cancel: (id: string) => void;
  clearFinished: () => void;
}

const handles = new Map<string, UploadTask>();
const MAX_PARALLEL_FILES = 2;

function pump() {
  const running = [...handles.values()].filter((t) => ["uploading", "hashing", "completing"].includes(t.state.state)).length;
  const queued = [...handles.values()].filter((t) => t.state.state === "queued");
  queued.slice(0, Math.max(0, MAX_PARALLEL_FILES - running)).forEach((t) => {
    void t.start().then((s) => {
      if (s.state === "done") {
        queryClient.invalidateQueries({ queryKey: ["folder"] });
        queryClient.invalidateQueries({ queryKey: ["documents"] });
        queryClient.invalidateQueries({ queryKey: ["document", s.documentId] });
      }
      pump();
    });
  });
}

export const useUploads = create<UploadStore>((set, get) => ({
  tasks: [],
  add: (files, target) => {
    for (const file of files) {
      const task = new UploadTask(api, xhrTransport, fileSource(file), target, { concurrency: 4, hasher: sha256 });
      handles.set(task.id, task);
      task.subscribe((snap) => set({
        tasks: get().tasks.some((t) => t.id === snap.id)
          ? get().tasks.map((t) => (t.id === snap.id ? { ...snap, target } : t))
          : [{ ...snap, target }, ...get().tasks],
      }));
    }
    pump();
  },
  pause: (id) => handles.get(id)?.pause(),
  resume: (id) => {
    const t = handles.get(id);
    if (t) void t.resume().then(() => pump());
  },
  cancel: (id) => void handles.get(id)?.cancel(),
  clearFinished: () => {
    const finished = get().tasks.filter((t) => ["done", "cancelled"].includes(t.state)).map((t) => t.id);
    finished.forEach((id) => handles.delete(id));
    set({ tasks: get().tasks.filter((t) => !finished.includes(t.id)) });
  },
}));
