import { Alert, Box, CircularProgress, Typography } from "@mui/material";
import { useQuery } from "@tanstack/react-query";
import type { AccessUrl, DocumentDetail } from "@ecm/api-client";
import { api } from "../api/client";
import { FileIcon } from "../components/common";

/**
 * Lazy preview: fetches a short-lived signed URL only when the preview is shown.
 * Audio/video stream directly from object storage with HTTP Range (seeking).
 * Formats that cannot render inline fall back to the extracted text.
 */
export function DocumentPreview({ doc }: { doc: DocumentDetail }) {
  const ready = doc.currentVersion?.processingStatus === "READY" || doc.currentVersion?.processingStatus === "PROCESSING";
  const versionId = doc.currentVersion?.id;
  const preview = useQuery({
    queryKey: ["preview", doc.id, versionId],
    enabled: !!versionId && ready && !doc.deletedAt,
    retry: false,
    staleTime: 60_000,
    queryFn: async () => {
      try {
        return (await api.GET("/api/v1/documents/{id}/preview", { params: { path: { id: doc.id } } })).data as AccessUrl;
      } catch (e) {
        if ((e as { status?: number }).status === 404) return null;
        throw e;
      }
    },
  });
  const text = useQuery({
    queryKey: ["text", doc.id, versionId],
    enabled: preview.isFetched && !preview.data && !!versionId,
    queryFn: async () => ((await api.GET("/api/v1/documents/{id}/text", { params: { path: { id: doc.id } } })).data as { text: string }).text,
  });

  if (!versionId || !ready) {
    return <Placeholder doc={doc} message={doc.currentVersion?.processingStatus === "INFECTED" ? "Preview disabled for quarantined content" : "Preview will be available after processing"} />;
  }
  if (preview.isLoading) return <Box sx={{ display: "grid", placeItems: "center", height: 420 }}><CircularProgress /></Box>;
  if (preview.error) return <Alert severity="error" sx={{ m: 2 }}>Preview unavailable</Alert>;

  const p = preview.data;
  if (p) {
    const mime = p.contentType;
    if (mime.startsWith("image/")) {
      return <Box sx={{ bgcolor: "#1a202c", display: "grid", placeItems: "center", height: "70vh" }}>
        <Box component="img" src={p.url} alt={doc.name} sx={{ maxWidth: "100%", maxHeight: "70vh", objectFit: "contain" }} />
      </Box>;
    }
    if (mime.startsWith("video/")) {
      return <Box component="video" src={p.url} controls preload="metadata" sx={{ width: "100%", maxHeight: "70vh", bgcolor: "#000" }} />;
    }
    if (mime.startsWith("audio/")) {
      return <Box sx={{ p: 4, display: "grid", placeItems: "center", gap: 2 }}>
        <FileIcon category="AUDIO" size="large" />
        <Box component="audio" src={p.url} controls preload="metadata" sx={{ width: "100%" }} />
      </Box>;
    }
    if (mime === "application/pdf" || mime === "text/plain") {
      return <Box component="iframe" title={`Preview of ${doc.name}`} src={p.url} sandbox="allow-scripts allow-same-origin"
        sx={{ width: "100%", height: "75vh", border: 0, bgcolor: "#fff" }} />;
    }
  }
  if (text.isLoading) return <Box sx={{ display: "grid", placeItems: "center", height: 420 }}><CircularProgress /></Box>;
  if (text.data) {
    return <Box sx={{ p: 2, height: "70vh", overflow: "auto" }}>
      <Typography variant="caption" color="text.secondary">Extracted text preview</Typography>
      <Box component="pre" sx={{ whiteSpace: "pre-wrap", fontFamily: "ui-monospace, monospace", fontSize: 13, m: 0, mt: 1 }}>{text.data}</Box>
    </Box>;
  }
  return <Placeholder doc={doc} message="No preview available for this file type — download to view." />;
}

function Placeholder({ doc, message }: { doc: DocumentDetail; message: string }) {
  return (
    <Box sx={{ height: 420, display: "grid", placeItems: "center", textAlign: "center", color: "text.secondary", p: 3 }}>
      <Box>
        {doc.thumbnailUrl ? <Box component="img" src={doc.thumbnailUrl} alt="" sx={{ maxWidth: 240, mb: 2 }} /> : <FileIcon category={doc.category} mimeType={doc.mimeType} size="large" />}
        <Typography sx={{ mt: 1 }}>{message}</Typography>
      </Box>
    </Box>
  );
}
