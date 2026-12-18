import ContentCopy from "@mui/icons-material/ContentCopy";
import {
  Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, InputAdornment, MenuItem,
  Stack, Switch, Tab, Tabs, TextField,
} from "@mui/material";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { DefinitionView, ShareView } from "@ecm/api-client";
import { useState } from "react";
import { api } from "../api/client";
import { usePermission } from "../auth/session";
import { type Principal, PrincipalPicker } from "../components/pickers";
import { toast } from "../components/toast";

export function ShareDialog({ documentId, onClose }: { documentId: string; onClose: () => void }) {
  const qc = useQueryClient();
  const canExternal = usePermission("DOCUMENT_SHARE_EXTERNAL");
  const [tab, setTab] = useState<"USER" | "LINK">("USER");
  const [user, setUser] = useState<Principal | null>(null);
  const [permission, setPermission] = useState("READ");
  const [expires, setExpires] = useState("");
  const [password, setPassword] = useState("");
  const [allowDownload, setAllowDownload] = useState(true);
  const [maxDownloads, setMaxDownloads] = useState("");
  const [link, setLink] = useState<string | null>(null);

  const create = useMutation({
    mutationFn: async () => (await api.POST("/api/v1/documents/{id}/shares", {
      params: { path: { id: documentId } },
      body: tab === "USER"
        ? { type: "USER", userId: user?.id, permission, expiresAt: expires ? new Date(expires).toISOString() : undefined }
        : { type: "LINK", permission: "READ", expiresAt: expires ? new Date(expires).toISOString() : undefined,
            password: password || undefined, allowDownload, maxDownloads: maxDownloads ? Number(maxDownloads) : undefined },
    })).data as ShareView,
    onSuccess: (s) => {
      qc.invalidateQueries({ queryKey: ["shares", documentId] });
      if (s.url) setLink(s.url);
      else { toast.success("Shared"); onClose(); }
    },
    onError: toast.error,
  });

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Share document</DialogTitle>
      <DialogContent dividers>
        <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
          <Tab value="USER" label="With a colleague" />
          <Tab value="LINK" label="External link" disabled={!canExternal} />
        </Tabs>
        {link ? (
          <Stack spacing={2}>
            <Alert severity="success">Link created. Copy it now — it is shown only once.</Alert>
            <TextField value={link} fullWidth size="small" InputProps={{ readOnly: true, endAdornment: (
              <InputAdornment position="end"><IconButton aria-label="Copy" onClick={() => { navigator.clipboard.writeText(link); toast.success("Copied"); }}><ContentCopy fontSize="small" /></IconButton></InputAdornment>
            ) }} />
          </Stack>
        ) : (
          <Stack spacing={2}>
            {tab === "USER" ? (
              <>
                <PrincipalPicker value={user} onChange={setUser} types={["USER"]} label="Person" />
                <TextField select size="small" label="Access" value={permission} onChange={(e) => setPermission(e.target.value)}>
                  <MenuItem value="READ">Can view</MenuItem>
                  <MenuItem value="WRITE">Can edit</MenuItem>
                </TextField>
              </>
            ) : (
              <>
                <Alert severity="warning" variant="outlined">Anyone with the link can view this document until it expires (max. 90 days).</Alert>
                <TextField size="small" type="password" label="Password (recommended)" value={password} onChange={(e) => setPassword(e.target.value)} />
                <FormControlLabel control={<Switch checked={allowDownload} onChange={(e) => setAllowDownload(e.target.checked)} />} label="Allow download" />
                <TextField size="small" type="number" label="Maximum downloads" value={maxDownloads} onChange={(e) => setMaxDownloads(e.target.value)} />
              </>
            )}
            <TextField size="small" type="date" label="Expires on" InputLabelProps={{ shrink: true }} value={expires} onChange={(e) => setExpires(e.target.value)} />
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{link ? "Done" : "Cancel"}</Button>
        {!link && <Button variant="contained" disabled={create.isPending || (tab === "USER" && !user)} onClick={() => create.mutate()}>Share</Button>}
      </DialogActions>
    </Dialog>
  );
}

export function SubmitWorkflowDialog({ documentId, onClose }: { documentId: string; onClose: () => void }) {
  const defs = useQuery({ queryKey: ["workflow-definitions"], queryFn: async () => (await api.GET("/api/v1/workflows")).data as DefinitionView[] });
  const [definition, setDefinition] = useState("");
  const [comment, setComment] = useState("");
  const submit = useMutation({
    mutationFn: () => api.POST("/api/v1/workflows/{id}/submit", { params: { path: { id: definition } }, body: { documentId, comment } }),
    onSuccess: () => { toast.success("Submitted for approval"); onClose(); },
    onError: toast.error,
  });
  const active = (defs.data ?? []).filter((d) => d.active);
  const selected = active.find((d) => d.id === definition);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Submit for approval</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          <TextField select size="small" label="Workflow" value={definition} onChange={(e) => setDefinition(e.target.value)}>
            {active.map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}
          </TextField>
          {selected && <Alert severity="info" variant="outlined">
            {selected.steps.map((s, i) => `${i + 1}. ${s.name}`).join(" → ")}
          </Alert>}
          <TextField size="small" multiline minRows={2} label="Message to reviewers" value={comment} onChange={(e) => setComment(e.target.value)} />
          <Alert severity="warning" variant="outlined">The document is locked for new versions while in review.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!definition || submit.isPending} onClick={() => submit.mutate()}>Submit</Button>
      </DialogActions>
    </Dialog>
  );
}
