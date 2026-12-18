import ArrowBack from "@mui/icons-material/ArrowBack";
import DeleteOutline from "@mui/icons-material/DeleteOutline";
import DownloadOutlined from "@mui/icons-material/DownloadOutlined";
import DriveFileMoveOutlined from "@mui/icons-material/DriveFileMoveOutlined";
import LockOpenOutlined from "@mui/icons-material/LockOpenOutlined";
import LockOutlined from "@mui/icons-material/LockOutlined";
import MoreVert from "@mui/icons-material/MoreVert";
import RouteOutlined from "@mui/icons-material/RouteOutlined";
import ShareOutlined from "@mui/icons-material/ShareOutlined";
import ShieldOutlined from "@mui/icons-material/ShieldOutlined";
import {
  Alert, Box, Breadcrumbs, Button, Chip, IconButton, Link, ListItemIcon, Menu, MenuItem, Paper, Stack, Tab, Tabs,
  Typography,
} from "@mui/material";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { AccessUrl, DocumentDetail } from "@ecm/api-client";
import { canDo, formatBytes, formatDate } from "@ecm/shared";
import { useState } from "react";
import { Link as RouterLink, useNavigate, useParams } from "react-router-dom";
import { api } from "../api/client";
import { AclDialog } from "../components/AclDialog";
import { ConfirmDialog, ErrorState, FileIcon, Loading, StatusChip } from "../components/common";
import { FolderPickerDialog } from "../components/pickers";
import { toast } from "../components/toast";
import { UploadButton } from "../uploads/UploadDropZone";
import { ActivityTab, CommentsTab, DetailsTab, ProcessingTab, SharingTab, VersionsTab, WorkflowTab } from "./document-tabs";
import { DocumentPreview } from "./DocumentPreview";
import { ShareDialog, SubmitWorkflowDialog } from "./document-dialogs";

export function DocumentPage() {
  const { id = "" } = useParams();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [tab, setTab] = useState("details");
  const [menu, setMenu] = useState<HTMLElement | null>(null);
  const [dialog, setDialog] = useState<"acl" | "share" | "workflow" | "move" | "delete" | null>(null);

  const doc = useQuery({
    queryKey: ["document", id],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}", { params: { path: { id } } })).data as DocumentDetail,
    refetchInterval: (q) => {
      const d = q.state.data as DocumentDetail | undefined;
      return d && d.currentVersion && !["READY", "INFECTED", "FAILED"].includes(d.currentVersion.processingStatus) ? 2000 : false;
    },
  });
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ["document", id] });
    qc.invalidateQueries({ queryKey: ["documents"] });
  };
  const action = useMutation({
    mutationFn: async (kind: "checkout" | "checkin" | "delete") => {
      if (kind === "checkout") return api.POST("/api/v1/documents/{id}/checkout", { params: { path: { id } } });
      if (kind === "checkin") return api.POST("/api/v1/documents/{id}/checkin", { params: { path: { id } } });
      return api.DELETE("/api/v1/documents/{id}", { params: { path: { id } } });
    },
    onSuccess: (_, kind) => {
      toast.success(kind === "delete" ? "Moved to trash" : kind === "checkout" ? "Checked out — others cannot edit until you check in" : "Checked in");
      if (kind === "delete") navigate(-1);
      refresh();
    },
    onError: toast.error,
  });
  const move = useMutation({
    mutationFn: (target: string | null) => api.POST("/api/v1/documents/{id}/move", { params: { path: { id } }, body: { targetFolderId: target ?? undefined } }),
    onSuccess: () => { toast.success("Document moved"); setDialog(null); refresh(); },
    onError: toast.error,
  });
  const download = async () => {
    try {
      const r = (await api.GET("/api/v1/documents/{id}/download", { params: { path: { id } } })).data as AccessUrl;
      window.location.assign(r.url);
    } catch (e) {
      toast.error(e);
    }
  };

  if (doc.isLoading) return <Loading />;
  if (doc.error || !doc.data) return <ErrorState error={doc.error ?? "Not found"} />;
  const d = doc.data;
  const canWrite = canDo(d.permission, "WRITE");
  const canManage = canDo(d.permission, "MANAGE");
  const ready = d.currentVersion?.processingStatus === "READY";

  return (
    <>
      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
        <IconButton onClick={() => navigate(-1)} aria-label="Back"><ArrowBack /></IconButton>
        <Breadcrumbs>
          <Link component={RouterLink} to="/browse" underline="hover" color="inherit">All folders</Link>
          {(d.path ?? []).map((p) => <Link key={p.id} component={RouterLink} to={`/browse/${p.id}`} underline="hover" color="inherit">{p.name}</Link>)}
        </Breadcrumbs>
      </Stack>

      <Stack direction={{ xs: "column", md: "row" }} spacing={2} alignItems={{ md: "center" }} justifyContent="space-between" sx={{ mb: 2 }}>
        <Stack direction="row" spacing={1.5} alignItems="center" sx={{ minWidth: 0 }}>
          <FileIcon category={d.category} mimeType={d.mimeType} size="large" />
          <Box sx={{ minWidth: 0 }}>
            <Typography variant="h5" noWrap title={d.name}>{d.name}</Typography>
            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
              <StatusChip status={d.status} />
              {d.currentVersion && <Chip size="small" label={`v${d.currentVersion.versionNumber}`} />}
              <Typography variant="body2" color="text.secondary">{formatBytes(d.sizeBytes)} · {d.ownerName} · updated {formatDate(d.updatedAt)}</Typography>
              {d.legalHold && <Chip size="small" color="error" icon={<ShieldOutlined />} label="Legal hold" />}
              {d.retainUntil && <Chip size="small" color="warning" variant="outlined" label={`Retained until ${formatDate(d.retainUntil, false)}`} />}
              {d.checkedOutBy && <Chip size="small" color="info" icon={<LockOutlined />} label={`Checked out by ${d.checkedOutByName}`} />}
            </Stack>
          </Box>
        </Stack>
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
          <Button variant="contained" startIcon={<DownloadOutlined />} onClick={download} disabled={!ready && !d.currentVersion}>Download</Button>
          {canWrite && <UploadButton documentId={id} label="New version" variant="outlined" checkin={!!d.checkedOutBy}
            disabled={d.legalHold || d.status === "ARCHIVED" || d.status === "IN_REVIEW"} />}
          {canManage && <Button variant="outlined" startIcon={<ShareOutlined />} onClick={() => setDialog("share")}>Share</Button>}
          <IconButton onClick={(e) => setMenu(e.currentTarget)} aria-label="More actions"><MoreVert /></IconButton>
        </Stack>
      </Stack>

      {d.deletedAt && <Alert severity="warning" sx={{ mb: 2 }}>This document is in the trash.</Alert>}
      {d.status === "QUARANTINED" && <Alert severity="error" sx={{ mb: 2 }}>This upload failed security scanning and is quarantined.</Alert>}
      {d.currentVersion && !ready && d.currentVersion.processingStatus !== "INFECTED" && (
        <Alert severity="info" sx={{ mb: 2 }}>Processing version {d.currentVersion.versionNumber}: {d.currentVersion.processingStatus.toLowerCase()}…</Alert>
      )}

      <Box sx={{ display: "grid", gridTemplateColumns: { xs: "1fr", lg: "minmax(0, 3fr) minmax(360px, 2fr)" }, gap: 2 }}>
        <Paper sx={{ p: 0, overflow: "hidden", minHeight: 420 }}>
          <DocumentPreview doc={d} />
        </Paper>
        <Paper sx={{ p: 0 }}>
          <Tabs value={tab} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ borderBottom: 1, borderColor: "divider" }}>
            <Tab value="details" label="Details" />
            <Tab value="versions" label="Versions" />
            <Tab value="workflow" label="Workflow" />
            <Tab value="comments" label="Comments" />
            {canManage && <Tab value="sharing" label="Sharing" />}
            <Tab value="activity" label="Activity" />
            <Tab value="processing" label="Processing" />
          </Tabs>
          <Box sx={{ p: 2 }}>
            {tab === "details" && <DetailsTab doc={d} canWrite={canWrite && !d.deletedAt} onSaved={refresh} />}
            {tab === "versions" && <VersionsTab doc={d} canWrite={canWrite} onChanged={refresh} />}
            {tab === "workflow" && <WorkflowTab doc={d} onChanged={refresh} />}
            {tab === "comments" && <CommentsTab documentId={id} />}
            {tab === "sharing" && <SharingTab documentId={id} />}
            {tab === "activity" && <ActivityTab documentId={id} />}
            {tab === "processing" && <ProcessingTab documentId={id} />}
          </Box>
        </Paper>
      </Box>

      <Menu anchorEl={menu} open={!!menu} onClose={() => setMenu(null)} onClick={() => setMenu(null)}>
        {canWrite && !d.checkedOutBy && <MenuItem onClick={() => action.mutate("checkout")}><ListItemIcon><LockOutlined fontSize="small" /></ListItemIcon>Check out</MenuItem>}
        {d.checkedOutBy && <MenuItem onClick={() => action.mutate("checkin")}><ListItemIcon><LockOpenOutlined fontSize="small" /></ListItemIcon>Release check-out</MenuItem>}
        {canWrite && <MenuItem disabled={!!d.activeWorkflowId || !ready} onClick={() => setDialog("workflow")}><ListItemIcon><RouteOutlined fontSize="small" /></ListItemIcon>Submit for approval</MenuItem>}
        {canWrite && <MenuItem onClick={() => setDialog("move")}><ListItemIcon><DriveFileMoveOutlined fontSize="small" /></ListItemIcon>Move</MenuItem>}
        <MenuItem onClick={() => setDialog("acl")}><ListItemIcon><LockOutlined fontSize="small" /></ListItemIcon>Permissions</MenuItem>
        {canManage && <MenuItem onClick={() => setDialog("delete")} disabled={d.legalHold}><ListItemIcon><DeleteOutline fontSize="small" /></ListItemIcon>Move to trash</MenuItem>}
      </Menu>
      {dialog === "acl" && <AclDialog open resource="documents" id={id} name={d.name} canManage={canManage} onClose={() => setDialog(null)} />}
      {dialog === "share" && <ShareDialog documentId={id} onClose={() => setDialog(null)} />}
      {dialog === "workflow" && <SubmitWorkflowDialog documentId={id} onClose={() => { setDialog(null); refresh(); }} />}
      <FolderPickerDialog open={dialog === "move"} title={`Move “${d.name}” to…`} onClose={() => setDialog(null)} onPick={(f) => move.mutate(f)} />
      <ConfirmDialog open={dialog === "delete"} danger title="Move to trash" confirmLabel="Move to trash"
        message="The document can be restored from the trash until it is purged." onClose={() => setDialog(null)}
        onConfirm={() => { setDialog(null); action.mutate("delete"); }} />
    </>
  );
}
