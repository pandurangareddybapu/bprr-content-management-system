import CreateNewFolderOutlined from "@mui/icons-material/CreateNewFolderOutlined";
import DeleteOutline from "@mui/icons-material/DeleteOutline";
import DriveFileMoveOutlined from "@mui/icons-material/DriveFileMoveOutlined";
import DriveFileRenameOutline from "@mui/icons-material/DriveFileRenameOutline";
import FolderOpenOutlined from "@mui/icons-material/FolderOpenOutlined";
import LockOutlined from "@mui/icons-material/LockOutlined";
import MoreVert from "@mui/icons-material/MoreVert";
import {
  Breadcrumbs, Button, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Link, ListItemIcon, Menu,
  MenuItem, MenuItem as Option, Select, TextField, Typography,
} from "@mui/material";
import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import type { FolderListing, FolderView } from "@ecm/api-client";
import { canDo } from "@ecm/shared";
import { useMemo, useState } from "react";
import { Link as RouterLink, useParams } from "react-router-dom";
import { api } from "../api/client";
import { usePermission } from "../auth/session";
import { AclDialog } from "../components/AclDialog";
import { ConfirmDialog, EmptyState, ErrorState, Loading, PageHeader } from "../components/common";
import { DocumentTable, type Row } from "../components/DocumentTable";
import { FolderPickerDialog } from "../components/pickers";
import { toast } from "../components/toast";
import { UploadButton, UploadDropZone } from "../uploads/UploadDropZone";

export function BrowsePage() {
  const { folderId } = useParams();
  const qc = useQueryClient();
  const canCreateRoot = usePermission("DOCUMENT_CREATE");
  const [sort, setSort] = useState("name");
  const [newFolder, setNewFolder] = useState(false);
  const [folderName, setFolderName] = useState("");
  const [menu, setMenu] = useState<{ anchor: HTMLElement; folder: FolderView } | null>(null);
  const [rename, setRename] = useState<FolderView | null>(null);
  const [move, setMove] = useState<FolderView | null>(null);
  const [remove, setRemove] = useState<FolderView | null>(null);
  const [acl, setAcl] = useState<FolderView | null>(null);

  const listing = useInfiniteQuery({
    queryKey: ["folder", folderId ?? "root", sort],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/folders/{id}/children", {
      params: { path: { id: folderId ?? "root" }, query: { cursor: pageParam, limit: 100, sort } },
    })).data as FolderListing,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });
  const first = listing.data?.pages[0];
  const folder = first?.folder;
  const canWrite = folderId ? canDo(folder?.permission, "WRITE") : canCreateRoot;

  const rows: Row[] = useMemo(() => {
    if (!listing.data) return [];
    const folders = (first?.folders ?? []).map((f) => ({ kind: "folder" as const, id: f.id, folder: f }));
    const docs = listing.data.pages.flatMap((p) => p.documents).map((d) => ({ kind: "document" as const, id: d.id, document: d }));
    return [...folders, ...docs];
  }, [listing.data, first]);

  const invalidate = () => qc.invalidateQueries({ queryKey: ["folder"] });
  const create = useMutation({
    mutationFn: () => api.POST("/api/v1/folders", { body: { parentId: folderId, name: folderName } }),
    onSuccess: () => { toast.success("Folder created"); setNewFolder(false); setFolderName(""); invalidate(); },
    onError: toast.error,
  });
  const doRename = useMutation({
    mutationFn: (v: { id: string; name: string }) => api.PATCH("/api/v1/folders/{id}", { params: { path: { id: v.id } }, body: { name: v.name } }),
    onSuccess: () => { toast.success("Folder renamed"); setRename(null); invalidate(); },
    onError: toast.error,
  });
  const doMove = useMutation({
    mutationFn: (v: { id: string; target: string | null }) => api.POST("/api/v1/folders/{id}/move", { params: { path: { id: v.id } }, body: { targetFolderId: v.target ?? undefined } }),
    onSuccess: () => { toast.success("Folder moved"); setMove(null); invalidate(); },
    onError: toast.error,
  });
  const doDelete = useMutation({
    mutationFn: (id: string) => api.DELETE("/api/v1/folders/{id}", { params: { path: { id } } }),
    onSuccess: () => { toast.success("Folder deleted"); setRemove(null); invalidate(); },
    onError: toast.error,
  });

  if (listing.error) return <ErrorState error={listing.error} />;

  return (
    <UploadDropZone folderId={folderId ?? null} disabled={!canWrite}>
      <PageHeader
        title={folder?.name ?? "Folders"}
        subtitle={folder ? `Your access: ${folder.permission}` : "Top-level folders and documents you can access"}
        actions={<>
          <Select size="small" value={sort} onChange={(e) => setSort(e.target.value)} inputProps={{ "aria-label": "Sort" }}>
            <Option value="name">Name</Option>
            <Option value="updated">Last modified</Option>
            <Option value="created">Created</Option>
            <Option value="size">Size</Option>
          </Select>
          {folder && <Button startIcon={<LockOutlined />} onClick={() => setAcl(folder)}>Permissions</Button>}
          <Button variant="outlined" startIcon={<CreateNewFolderOutlined />} disabled={!canWrite} onClick={() => setNewFolder(true)}>New folder</Button>
          <UploadButton folderId={folderId ?? null} disabled={!canWrite} />
        </>}>
        <Breadcrumbs sx={{ mb: 0.5 }}>
          <Link component={RouterLink} to="/browse" underline="hover" color="inherit">All folders</Link>
          {(first?.path ?? []).slice(0, -1).map((p) => (
            <Link key={p.id} component={RouterLink} to={`/browse/${p.id}`} underline="hover" color="inherit">{p.name}</Link>
          ))}
        </Breadcrumbs>
      </PageHeader>

      {listing.isLoading ? <Loading /> : (
        <DocumentTable
          rows={rows}
          hasMore={listing.hasNextPage}
          onEndReached={() => !listing.isFetchingNextPage && listing.fetchNextPage()}
          height="calc(100vh - 230px)"
          emptyState={<EmptyState icon={<FolderOpenOutlined sx={{ fontSize: 48 }} />} title="This folder is empty"
            description={canWrite ? "Drag files here or use Upload." : "You have read-only access to this folder."} />}
          renderActions={(row) => row.kind === "folder" ? (
            <IconButton size="small" aria-label="Folder actions" onClick={(e) => setMenu({ anchor: e.currentTarget, folder: row.folder! })}>
              <MoreVert fontSize="small" />
            </IconButton>
          ) : null}
        />
      )}

      <Menu anchorEl={menu?.anchor} open={!!menu} onClose={() => setMenu(null)}>
        <MenuItem onClick={() => { setRename(menu!.folder); setMenu(null); }}><ListItemIcon><DriveFileRenameOutline fontSize="small" /></ListItemIcon>Rename</MenuItem>
        <MenuItem onClick={() => { setMove(menu!.folder); setMenu(null); }}><ListItemIcon><DriveFileMoveOutlined fontSize="small" /></ListItemIcon>Move</MenuItem>
        <MenuItem onClick={() => { setAcl(menu!.folder); setMenu(null); }}><ListItemIcon><LockOutlined fontSize="small" /></ListItemIcon>Permissions</MenuItem>
        <MenuItem onClick={() => { setRemove(menu!.folder); setMenu(null); }}><ListItemIcon><DeleteOutline fontSize="small" /></ListItemIcon>Delete</MenuItem>
      </Menu>

      <Dialog open={newFolder} onClose={() => setNewFolder(false)} fullWidth maxWidth="xs">
        <DialogTitle>New folder</DialogTitle>
        <DialogContent>
          <TextField autoFocus fullWidth label="Folder name" value={folderName} sx={{ mt: 1 }}
            onChange={(e) => setFolderName(e.target.value)} onKeyDown={(e) => e.key === "Enter" && folderName && create.mutate()} />
          <Typography variant="caption" color="text.secondary">New folders inherit permissions from their parent.</Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setNewFolder(false)}>Cancel</Button>
          <Button variant="contained" disabled={!folderName.trim() || create.isPending} onClick={() => create.mutate()}>Create</Button>
        </DialogActions>
      </Dialog>

      {rename && <RenameDialog initial={rename.name} onClose={() => setRename(null)} onSave={(name) => doRename.mutate({ id: rename.id, name })} />}
      <FolderPickerDialog open={!!move} title={`Move “${move?.name}” to…`} excludeId={move?.id} onClose={() => setMove(null)}
        onPick={(target) => move && doMove.mutate({ id: move.id, target })} />
      <ConfirmDialog open={!!remove} title="Delete folder" danger confirmLabel="Delete"
        message={`Delete “${remove?.name}”? Only empty folders can be deleted.`}
        onClose={() => setRemove(null)} onConfirm={() => remove && doDelete.mutate(remove.id)} busy={doDelete.isPending} />
      {acl && <AclDialog open resource="folders" id={acl.id} name={acl.name} onClose={() => setAcl(null)}
        canManage={canDo(acl.permission ?? "MANAGE", "MANAGE")} />}
    </UploadDropZone>
  );
}

export function RenameDialog({ initial, onClose, onSave, title = "Rename" }: {
  initial: string; onClose: () => void; onSave: (v: string) => void; title?: string;
}) {
  const [value, setValue] = useState(initial);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <TextField autoFocus fullWidth value={value} sx={{ mt: 1 }} onChange={(e) => setValue(e.target.value)} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!value.trim() || value === initial} onClick={() => onSave(value.trim())}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
