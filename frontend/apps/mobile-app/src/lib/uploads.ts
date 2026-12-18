import AsyncStorage from "@react-native-async-storage/async-storage";
import { fetchTransport, UploadTask, type UploadSnapshot, type UploadSource } from "@ecm/shared";
import { useSyncExternalStore } from "react";
import { api, queryClient } from "./api";

/**
 * Background upload queue with offline persistence: queued files (cached copies
 * from the document picker) survive app restarts and are retried when the app
 * starts again or the user taps retry. Interrupted multipart uploads resume.
 */
export interface QueuedFile {
  id: string;
  uri: string;
  name: string;
  size: number;
  type: string;
  folderId?: string | null;
  documentId?: string | null;
}

const STORAGE_KEY = "ecm.upload-queue";
const tasks = new Map<string, UploadTask>();
let snapshots: UploadSnapshot[] = [];
const listeners = new Set<() => void>();

function emit() {
  snapshots = [...tasks.values()].map((t) => t.state);
  listeners.forEach((l) => l());
}

function source(f: QueuedFile): UploadSource {
  let blob: Promise<Blob> | null = null;
  const load = () => (blob ??= fetch(f.uri).then((r) => r.blob()));
  return { name: f.name, size: f.size, type: f.type, slice: async (s, e) => (await load()).slice(s, e) };
}

async function persisted(): Promise<QueuedFile[]> {
  return JSON.parse((await AsyncStorage.getItem(STORAGE_KEY)) ?? "[]") as QueuedFile[];
}

async function save(list: QueuedFile[]) {
  await AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(list));
}

function run(f: QueuedFile) {
  const task = new UploadTask(api, fetchTransport, source(f), { folderId: f.folderId, documentId: f.documentId }, { concurrency: 2 });
  tasks.set(f.id, task);
  task.subscribe(emit);
  void task.start().then(async (s) => {
    if (s.state === "done" || s.state === "cancelled") {
      await save((await persisted()).filter((x) => x.id !== f.id));
      queryClient.invalidateQueries({ queryKey: ["folder"] });
    }
  });
}

export const uploads = {
  async enqueue(file: Omit<QueuedFile, "id">) {
    const f = { ...file, id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}` };
    await save([...(await persisted()), f]);
    run(f);
  },
  /** Restarts uploads that were pending when the app was closed or went offline. */
  async restore() {
    for (const f of await persisted()) if (!tasks.has(f.id)) run(f);
  },
  retry(id: string) {
    const t = tasks.get(id);
    if (t) void t.resume();
  },
  cancel(id: string) {
    void tasks.get(id)?.cancel();
  },
  subscribe(l: () => void) {
    listeners.add(l);
    return () => listeners.delete(l);
  },
};

export function useUploadQueue(): UploadSnapshot[] {
  return useSyncExternalStore(uploads.subscribe, () => snapshots);
}

export function queueIdFor(snapshot: UploadSnapshot): string | undefined {
  for (const [id, t] of tasks) if (t.id === snapshot.id) return id;
  return undefined;
}
