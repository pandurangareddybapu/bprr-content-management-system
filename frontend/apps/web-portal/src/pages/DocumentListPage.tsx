import DeleteForeverOutlined from "@mui/icons-material/DeleteForeverOutlined";
import RestoreFromTrashOutlined from "@mui/icons-material/RestoreFromTrashOutlined";
import { IconButton, MenuItem, Select, Stack, Tooltip } from "@mui/material";
import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import type { DocumentSummary } from "@ecm/api-client";
import { useState } from "react";
import { useParams } from "react-router-dom";
import { api } from "../api/client";
import { ConfirmDialog, EmptyState, ErrorState, Loading, PageHeader } from "../components/common";
import { DocumentTable } from "../components/DocumentTable";
import { toast } from "../components/toast";

const TITLES: Record<string, { title: string; subtitle: string; sort: string }> = {
  mine: { title: "My documents", subtitle: "Documents you own", sort: "updated" },
  shared: { title: "Shared with me", subtitle: "Documents other people shared with you", sort: "updated" },
  department: { title: "Department library", subtitle: "Documents assigned to your department", sort: "updated" },
  recent: { title: "Recent", subtitle: "Recently updated documents you can access", sort: "updated" },
  trash: { title: "Trash", subtitle: "Deleted documents are purged automatically after the retention window", sort: "deleted" },
};

export function DocumentListPage() {
  const { view = "recent" } = useParams();
  const meta = TITLES[view] ?? TITLES.recent;
  const [sort, setSort] = useState(meta.sort);
  const [category, setCategory] = useState("");
  const [purge, setPurge] = useState<DocumentSummary | null>(null);
  const qc = useQueryClient();
  const effectiveSort = view === "trash" ? "deleted" : sort;

  const q = useInfiniteQuery({
    queryKey: ["documents", view, effectiveSort, category],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/documents", {
      params: { query: { view, sort: effectiveSort, cursor: pageParam, limit: 100, category: category || undefined } },
    })).data!,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });
  const rows = (q.data?.pages ?? []).flatMap((p) => p.items ?? []).map((d) => ({ kind: "document" as const, id: d.id!, document: d as DocumentSummary }));

  const undelete = useMutation({
    mutationFn: (id: string) => api.POST("/api/v1/documents/{id}/undelete", { params: { path: { id } } }),
    onSuccess: () => { toast.success("Document restored"); qc.invalidateQueries({ queryKey: ["documents"] }); },
    onError: toast.error,
  });
  const doPurge = useMutation({
    mutationFn: (id: string) => api.DELETE("/api/v1/documents/{id}", { params: { path: { id }, query: { permanent: true } } }),
    onSuccess: () => { toast.success("Document permanently deleted"); setPurge(null); qc.invalidateQueries({ queryKey: ["documents"] }); },
    onError: toast.error,
  });

  return (
    <>
      <PageHeader key={view} title={meta.title} subtitle={meta.subtitle} actions={<Stack direction="row" spacing={1}>
        <Select size="small" displayEmpty value={category} onChange={(e) => setCategory(e.target.value)} inputProps={{ "aria-label": "Type" }}>
          <MenuItem value="">All types</MenuItem>
          {["DOCUMENT", "IMAGE", "VIDEO", "AUDIO", "ARCHIVE", "OTHER"].map((c) => <MenuItem key={c} value={c}>{c.charAt(0) + c.slice(1).toLowerCase()}</MenuItem>)}
        </Select>
        {view !== "trash" && (
          <Select size="small" value={sort} onChange={(e) => setSort(e.target.value)} inputProps={{ "aria-label": "Sort" }}>
            <MenuItem value="updated">Last modified</MenuItem>
            <MenuItem value="created">Created</MenuItem>
            <MenuItem value="name">Name</MenuItem>
            <MenuItem value="size">Size</MenuItem>
          </Select>
        )}
      </Stack>} />
      {q.error ? <ErrorState error={q.error} /> : q.isLoading ? <Loading /> : (
        <DocumentTable rows={rows} hasMore={q.hasNextPage}
          onEndReached={() => !q.isFetchingNextPage && q.fetchNextPage()}
          height="calc(100vh - 200px)"
          emptyState={<EmptyState title="Nothing here yet" />}
          renderActions={view === "trash" ? (row) => (
            <Stack direction="row">
              <Tooltip title="Restore"><IconButton size="small" onClick={() => undelete.mutate(row.id)}><RestoreFromTrashOutlined fontSize="small" /></IconButton></Tooltip>
              <Tooltip title="Delete permanently"><IconButton size="small" onClick={() => setPurge(row.document!)}><DeleteForeverOutlined fontSize="small" /></IconButton></Tooltip>
            </Stack>
          ) : undefined}
        />
      )}
      <ConfirmDialog open={!!purge} danger title="Delete permanently" confirmLabel="Delete permanently"
        message={<>“{purge?.name}” and all its versions will be destroyed. This cannot be undone. Documents under legal hold or
          retention cannot be purged.</>}
        onClose={() => setPurge(null)} onConfirm={() => purge && doPurge.mutate(purge.id)} busy={doPurge.isPending} />
    </>
  );
}
