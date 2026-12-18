import CancelOutlined from "@mui/icons-material/CancelOutlined";
import CloudUploadOutlined from "@mui/icons-material/CloudUploadOutlined";
import PauseCircleOutline from "@mui/icons-material/PauseCircleOutline";
import PlayCircleOutline from "@mui/icons-material/PlayCircleOutline";
import { Box, Button, IconButton, LinearProgress, Link, Paper, Stack, Tooltip, Typography } from "@mui/material";
import { formatBytes, humanize } from "@ecm/shared";
import { Link as RouterLink } from "react-router-dom";
import { EmptyState, PageHeader, StatusChip } from "../components/common";
import { useUploads } from "../uploads/uploadStore";

/** Upload manager: background queue with per-file progress, pause/resume and cancel. */
export function UploadsPage() {
  const { tasks, pause, resume, cancel, clearFinished } = useUploads();
  return (
    <>
      <PageHeader title="Uploads" subtitle="Files go directly to object storage in parallel parts; interrupted uploads resume where they stopped."
        actions={<Button onClick={clearFinished}>Clear finished</Button>} />
      {tasks.length === 0 ? (
        <EmptyState icon={<CloudUploadOutlined sx={{ fontSize: 48 }} />} title="No uploads in this session"
          description="Upload from a folder (button or drag and drop) or add a new version from a document." />
      ) : (
        <Stack spacing={1}>
          {tasks.map((t) => {
            const pct = t.size ? Math.round((t.uploaded / t.size) * 100) : 0;
            const status = t.state === "done" ? "COMPLETED" : t.state.toUpperCase();
            return (
              <Paper key={t.id} sx={{ p: 1.5 }}>
                <Stack direction="row" spacing={2} alignItems="center">
                  <Box sx={{ flex: 1, minWidth: 0 }}>
                    <Stack direction="row" spacing={1} alignItems="center">
                      {t.documentId && t.state === "done"
                        ? <Link component={RouterLink} to={`/documents/view/${t.documentId}`} fontWeight={600} noWrap>{t.fileName}</Link>
                        : <Typography fontWeight={600} noWrap>{t.fileName}</Typography>}
                      <StatusChip status={status} />
                      {t.target.documentId && <Typography variant="caption" color="text.secondary">new version</Typography>}
                    </Stack>
                    <LinearProgress variant={t.state === "hashing" || t.state === "completing" ? "indeterminate" : "determinate"} value={pct}
                      sx={{ my: 0.75, height: 6, borderRadius: 3 }} color={t.state === "error" ? "error" : "primary"} />
                    <Typography variant="caption" color={t.error ? "error" : "text.secondary"}>
                      {t.error ?? `${formatBytes(t.uploaded)} of ${formatBytes(t.size)} · ${pct}% · ${humanize(t.state)}`}
                    </Typography>
                  </Box>
                  <Stack direction="row">
                    {t.state === "uploading" && <Tooltip title="Pause"><IconButton onClick={() => pause(t.id)}><PauseCircleOutline /></IconButton></Tooltip>}
                    {(t.state === "paused" || t.state === "error") && <Tooltip title="Resume"><IconButton onClick={() => resume(t.id)}><PlayCircleOutline /></IconButton></Tooltip>}
                    {!["done", "cancelled"].includes(t.state) && <Tooltip title="Cancel"><IconButton onClick={() => cancel(t.id)}><CancelOutlined /></IconButton></Tooltip>}
                  </Stack>
                </Stack>
              </Paper>
            );
          })}
        </Stack>
      )}
    </>
  );
}
