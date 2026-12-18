import { Box, Checkbox, Link, Stack, Typography } from "@mui/material";
import { useVirtualizer } from "@tanstack/react-virtual";
import type { DocumentSummary, FolderView } from "@ecm/api-client";
import { formatBytes, timeAgo } from "@ecm/shared";
import { type ReactNode, useEffect, useRef } from "react";
import { Link as RouterLink } from "react-router-dom";
import { FileIcon, StatusChip } from "./common";

export interface Row {
  kind: "folder" | "document";
  id: string;
  folder?: FolderView;
  document?: DocumentSummary;
}

const COLS = "40px minmax(220px, 3fr) 120px 110px 150px 140px 48px";

/**
 * Virtualized document list (folders first), with keyset pagination: when the
 * user scrolls near the end, {@code onEndReached} loads the next cursor page.
 */
export function DocumentTable({ rows, onEndReached, hasMore, selected, onToggle, renderActions, height = 560, emptyState }: {
  rows: Row[];
  onEndReached?: () => void;
  hasMore?: boolean;
  selected?: Set<string>;
  onToggle?: (id: string) => void;
  renderActions?: (row: Row) => ReactNode;
  height?: number | string;
  emptyState?: ReactNode;
}) {
  const parentRef = useRef<HTMLDivElement>(null);
  const virtualizer = useVirtualizer({
    count: rows.length,
    getScrollElement: () => parentRef.current,
    estimateSize: () => 52,
    overscan: 12,
  });
  const items = virtualizer.getVirtualItems();
  const last = items[items.length - 1];
  useEffect(() => {
    if (last && hasMore && last.index >= rows.length - 10) onEndReached?.();
  }, [last?.index, hasMore, rows.length, onEndReached, last]);

  if (rows.length === 0 && emptyState) return <>{emptyState}</>;

  return (
    <Box sx={{ border: 1, borderColor: "divider", borderRadius: 2, bgcolor: "background.paper", overflow: "hidden" }}>
      <Box sx={{ display: "grid", gridTemplateColumns: COLS, px: 1, py: 1, borderBottom: 1, borderColor: "divider",
        typography: "caption", fontWeight: 600, color: "text.secondary", overflowX: "auto" }} role="row">
        <span />
        <span>Name</span>
        <span>Status</span>
        <span>Size</span>
        <span>Owner</span>
        <span>Modified</span>
        <span />
      </Box>
      <Box ref={parentRef} sx={{ height, overflow: "auto" }} role="table" aria-label="Documents">
        <Box sx={{ height: virtualizer.getTotalSize(), position: "relative" }}>
          {items.map((v) => {
            const row = rows[v.index];
            const doc = row.document;
            const name = row.kind === "folder" ? row.folder!.name : doc!.name;
            const href = row.kind === "folder" ? `/browse/${row.id}` : `/documents/view/${row.id}`;
            return (
              <Box key={row.kind + row.id} role="row"
                sx={{ position: "absolute", top: 0, left: 0, width: "100%", height: v.size, transform: `translateY(${v.start}px)`,
                  display: "grid", gridTemplateColumns: COLS, alignItems: "center", px: 1, borderBottom: 1,
                  borderColor: "divider", "&:hover": { bgcolor: "action.hover" } }}>
                <Box>
                  {onToggle && row.kind === "document" ? (
                    <Checkbox size="small" checked={selected?.has(row.id) ?? false} onChange={() => onToggle(row.id)}
                      inputProps={{ "aria-label": `Select ${name}` }} />
                  ) : null}
                </Box>
                <Stack direction="row" spacing={1.25} alignItems="center" sx={{ minWidth: 0 }}>
                  {doc?.thumbnailUrl ? (
                    <Box component="img" src={doc.thumbnailUrl} alt="" loading="lazy"
                      sx={{ width: 28, height: 28, objectFit: "cover", borderRadius: 0.5, border: 1, borderColor: "divider" }} />
                  ) : (
                    <FileIcon folder={row.kind === "folder"} category={doc?.category} mimeType={doc?.mimeType} />
                  )}
                  <Link component={RouterLink} to={href} underline="hover" color="inherit" noWrap sx={{ fontWeight: 500 }}>
                    {name}
                  </Link>
                  {doc && doc.versionNumber > 1 && (
                    <Typography variant="caption" color="text.secondary">v{doc.versionNumber}</Typography>
                  )}
                </Stack>
                <Box>{doc ? <StatusChip status={doc.status} /> : null}</Box>
                <Typography variant="body2" color="text.secondary">{doc ? formatBytes(doc.sizeBytes) : "—"}</Typography>
                <Typography variant="body2" color="text.secondary" noWrap sx={{ pr: 1.5 }}>
                  {row.kind === "folder" ? row.folder!.ownerName : doc!.ownerName}
                </Typography>
                <Typography variant="body2" color="text.secondary">
                  {timeAgo(row.kind === "folder" ? row.folder!.updatedAt : doc!.updatedAt)}
                </Typography>
                <Box>{renderActions?.(row)}</Box>
              </Box>
            );
          })}
        </Box>
      </Box>
    </Box>
  );
}
