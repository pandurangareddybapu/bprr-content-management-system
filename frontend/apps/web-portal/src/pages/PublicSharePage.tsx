import DownloadOutlined from "@mui/icons-material/DownloadOutlined";
import VisibilityOutlined from "@mui/icons-material/VisibilityOutlined";
import { Alert, Box, Button, CircularProgress, Paper, Stack, TextField, Typography } from "@mui/material";
import { useQuery } from "@tanstack/react-query";
import { formatBytes, formatDate } from "@ecm/shared";
import { useState } from "react";
import { useParams } from "react-router-dom";
import { API_BASE } from "../api/client";
import { FileIcon } from "../components/common";

interface PublicShare {
  documentName: string; mimeType: string; sizeBytes: number; expiresAt?: string;
  passwordRequired: boolean; allowDownload: boolean; previewAvailable: boolean;
}

/** Anonymous landing page for external share links (no login, token in the URL). */
export function PublicSharePage() {
  const { token = "" } = useParams();
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [preview, setPreview] = useState<{ url: string; contentType: string } | null>(null);
  const info = useQuery({
    queryKey: ["public-share", token],
    retry: false,
    queryFn: async () => {
      const r = await fetch(`${API_BASE}/api/v1/public/shares/${encodeURIComponent(token)}`);
      if (!r.ok) throw new Error("This link is invalid or has expired.");
      return (await r.json()) as PublicShare;
    },
  });
  const access = async (download: boolean) => {
    setError(null);
    const r = await fetch(`${API_BASE}/api/v1/public/shares/${encodeURIComponent(token)}/access?download=${download}`, {
      method: "POST", headers: password ? { "X-Share-Password": password } : {},
    });
    if (!r.ok) {
      const body = await r.json().catch(() => ({}));
      setError(body.message ?? "Access denied");
      return;
    }
    const url = (await r.json()) as { url: string; contentType: string };
    if (download) window.location.assign(url.url);
    else setPreview(url);
  };
  return (
    <Box sx={{ minHeight: "100vh", bgcolor: "background.default", p: { xs: 2, md: 6 } }}>
      <Paper sx={{ maxWidth: 900, mx: "auto", p: 3 }}>
        {info.isLoading ? <CircularProgress /> : info.error ? <Alert severity="error">{(info.error as Error).message}</Alert> : (
          <Stack spacing={2}>
            <Stack direction="row" spacing={1.5} alignItems="center">
              <FileIcon mimeType={info.data!.mimeType} size="large" />
              <Box>
                <Typography variant="h6">{info.data!.documentName}</Typography>
                <Typography variant="body2" color="text.secondary">
                  {formatBytes(info.data!.sizeBytes)}{info.data!.expiresAt ? ` · link expires ${formatDate(info.data!.expiresAt)}` : ""}
                </Typography>
              </Box>
            </Stack>
            {info.data!.passwordRequired && (
              <TextField type="password" size="small" label="Password" value={password} onChange={(e) => setPassword(e.target.value)} sx={{ maxWidth: 320 }} />
            )}
            {error && <Alert severity="error">{error}</Alert>}
            <Stack direction="row" spacing={1}>
              {info.data!.previewAvailable && <Button variant="outlined" startIcon={<VisibilityOutlined />} onClick={() => access(false)}>View</Button>}
              {info.data!.allowDownload && <Button variant="contained" startIcon={<DownloadOutlined />} onClick={() => access(true)}>Download</Button>}
            </Stack>
            {preview && (preview.contentType.startsWith("image/")
              ? <Box component="img" src={preview.url} alt="" sx={{ maxWidth: "100%" }} />
              : preview.contentType.startsWith("video/") ? <Box component="video" src={preview.url} controls sx={{ width: "100%" }} />
              : preview.contentType.startsWith("audio/") ? <Box component="audio" src={preview.url} controls sx={{ width: "100%" }} />
              : <Box component="iframe" src={preview.url} title="Preview" sandbox="allow-scripts allow-same-origin" sx={{ width: "100%", height: "70vh", border: 0 }} />)}
          </Stack>
        )}
      </Paper>
      <Typography variant="caption" color="text.secondary" sx={{ display: "block", textAlign: "center", mt: 2 }}>Shared securely via BPRR Content Platform</Typography>
    </Box>
  );
}
