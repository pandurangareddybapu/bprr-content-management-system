import ArchiveOutlined from "@mui/icons-material/ArchiveOutlined";
import AudioFileOutlined from "@mui/icons-material/AudioFileOutlined";
import DescriptionOutlined from "@mui/icons-material/DescriptionOutlined";
import FolderIcon from "@mui/icons-material/Folder";
import ImageOutlined from "@mui/icons-material/ImageOutlined";
import InsertDriveFileOutlined from "@mui/icons-material/InsertDriveFileOutlined";
import PictureAsPdfOutlined from "@mui/icons-material/PictureAsPdfOutlined";
import VideoFileOutlined from "@mui/icons-material/VideoFileOutlined";
import {
  Alert, Box, Button, Chip, CircularProgress, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle,
  Stack, Typography,
} from "@mui/material";
import { humanize } from "@ecm/shared";
import type { ReactNode } from "react";
import { errorMessage } from "./toast";

export function PageHeader({ title, subtitle, actions, children }: {
  title: ReactNode; subtitle?: ReactNode; actions?: ReactNode; children?: ReactNode;
}) {
  return (
    <Stack direction={{ xs: "column", sm: "row" }} spacing={2} alignItems={{ sm: "center" }} justifyContent="space-between" sx={{ mb: 2.5 }}>
      <Box sx={{ minWidth: 0 }}>
        {children}
        <Typography variant="h5" noWrap>{title}</Typography>
        {subtitle && <Typography variant="body2" color="text.secondary">{subtitle}</Typography>}
      </Box>
      {actions && <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>{actions}</Stack>}
    </Stack>
  );
}

const STATUS_COLORS: Record<string, "default" | "success" | "warning" | "error" | "info" | "primary" | "secondary"> = {
  ACTIVE: "success", APPROVED: "success", READY: "success", SUCCEEDED: "success", COMPLETED: "success",
  PROCESSING: "info", SCANNING: "info", PENDING: "info", RUNNING: "info", UPLOADING: "info", IN_PROGRESS: "info",
  IN_REVIEW: "warning", FAILED: "warning", ARCHIVED: "default", SKIPPED: "default",
  REJECTED: "error", QUARANTINED: "error", INFECTED: "error", DEAD: "error", DENIED: "error", DELETED: "error",
  CANCELLED: "default", RELEASED: "default",
};

export function StatusChip({ status, size = "small" }: { status?: string | null; size?: "small" | "medium" }) {
  if (!status) return null;
  return <Chip size={size} label={humanize(status)} color={STATUS_COLORS[status] ?? "default"} variant="outlined" />;
}

export function FileIcon({ category, mimeType, folder, size = "medium" }: {
  category?: string; mimeType?: string; folder?: boolean; size?: "small" | "medium" | "large";
}) {
  const sx = { color: "text.secondary" };
  if (folder) return <FolderIcon fontSize={size} sx={{ color: "#e3a008" }} />;
  if (mimeType === "application/pdf") return <PictureAsPdfOutlined fontSize={size} sx={{ color: "#c53030" }} />;
  switch (category) {
    case "IMAGE": return <ImageOutlined fontSize={size} sx={{ color: "#2f855a" }} />;
    case "VIDEO": return <VideoFileOutlined fontSize={size} sx={{ color: "#6b46c1" }} />;
    case "AUDIO": return <AudioFileOutlined fontSize={size} sx={{ color: "#b7791f" }} />;
    case "ARCHIVE": return <ArchiveOutlined fontSize={size} sx={sx} />;
    case "DOCUMENT": return <DescriptionOutlined fontSize={size} sx={{ color: "#2b6cb0" }} />;
    default: return <InsertDriveFileOutlined fontSize={size} sx={sx} />;
  }
}

export function EmptyState({ icon, title, description, action }: {
  icon?: ReactNode; title: string; description?: string; action?: ReactNode;
}) {
  return (
    <Stack alignItems="center" spacing={1} sx={{ py: 6, color: "text.secondary", textAlign: "center" }}>
      {icon}
      <Typography variant="subtitle1" color="text.primary">{title}</Typography>
      {description && <Typography variant="body2">{description}</Typography>}
      {action}
    </Stack>
  );
}

export function Loading() {
  return <Box sx={{ display: "grid", placeItems: "center", py: 6 }}><CircularProgress /></Box>;
}

export function ErrorState({ error }: { error: unknown }) {
  return <Alert severity="error" sx={{ my: 2 }}>{errorMessage(error)}</Alert>;
}

export function ConfirmDialog({ open, title, message, confirmLabel = "Confirm", danger, onConfirm, onClose, busy }: {
  open: boolean; title: string; message: ReactNode; confirmLabel?: string; danger?: boolean; busy?: boolean;
  onConfirm: () => void; onClose: () => void;
}) {
  return (
    <Dialog open={open} onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent><DialogContentText component="div">{message}</DialogContentText></DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={danger ? "error" : "primary"} onClick={onConfirm} disabled={busy}>
          {confirmLabel}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
