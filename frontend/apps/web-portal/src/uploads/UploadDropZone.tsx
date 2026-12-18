import CloudUploadOutlined from "@mui/icons-material/CloudUploadOutlined";
import { Box, Button, Typography } from "@mui/material";
import { type ReactNode, useRef, useState } from "react";
import { toast } from "../components/toast";
import { useUploads } from "./uploadStore";

/** Wraps content with drag-and-drop upload into a folder (or the top level). */
export function UploadDropZone({ folderId, disabled, children }: { folderId: string | null; disabled?: boolean; children: ReactNode }) {
  const add = useUploads((s) => s.add);
  const [over, setOver] = useState(false);
  return (
    <Box
      onDragOver={(e) => { if (!disabled) { e.preventDefault(); setOver(true); } }}
      onDragLeave={() => setOver(false)}
      onDrop={(e) => {
        e.preventDefault();
        setOver(false);
        if (disabled) return;
        const files = [...e.dataTransfer.files];
        if (files.length) {
          add(files, { folderId });
          toast.info(`Uploading ${files.length} file(s)…`);
        }
      }}
      sx={{ position: "relative", outline: over ? "2px dashed" : "none", outlineColor: "primary.main", borderRadius: 2 }}
    >
      {children}
      {over && (
        <Box sx={{ position: "absolute", inset: 0, bgcolor: "rgba(31,75,153,0.08)", display: "grid", placeItems: "center", borderRadius: 2, pointerEvents: "none" }}>
          <Typography variant="h6" color="primary"><CloudUploadOutlined sx={{ verticalAlign: "middle", mr: 1 }} />Drop to upload</Typography>
        </Box>
      )}
    </Box>
  );
}

export function UploadButton({ folderId, documentId, label = "Upload", disabled, comment, checkin, variant = "contained" }: {
  folderId?: string | null; documentId?: string; label?: string; disabled?: boolean; comment?: string; checkin?: boolean;
  variant?: "contained" | "outlined";
}) {
  const add = useUploads((s) => s.add);
  const input = useRef<HTMLInputElement>(null);
  return (
    <>
      <input ref={input} type="file" hidden multiple={!documentId}
        onChange={(e) => {
          const files = [...(e.target.files ?? [])];
          if (files.length) {
            add(files, { folderId: folderId ?? null, documentId, comment, checkin });
            toast.info(documentId ? "Uploading new version…" : `Uploading ${files.length} file(s)…`);
          }
          e.target.value = "";
        }} />
      <Button variant={variant} startIcon={<CloudUploadOutlined />} disabled={disabled} onClick={() => input.current?.click()}>
        {label}
      </Button>
    </>
  );
}
