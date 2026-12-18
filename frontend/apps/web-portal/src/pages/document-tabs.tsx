import DownloadOutlined from "@mui/icons-material/DownloadOutlined";
import RestoreOutlined from "@mui/icons-material/RestoreOutlined";
import {
  Alert, Autocomplete, Box, Button, Checkbox, Chip, FormControlLabel, IconButton, List, ListItem, ListItemText,
  MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Tooltip, Typography,
} from "@mui/material";
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type {
  AccessUrl, AuditView, CommentView, DocumentDetail, FieldDef, InstanceView, SchemaView, ShareView, TagView, VersionView,
} from "@ecm/api-client";
import { formatBytes, formatDate, humanize, timeAgo } from "@ecm/shared";
import { useEffect, useState } from "react";
import { Controller, useForm } from "react-hook-form";
import { api } from "../api/client";
import { ConfirmDialog, Loading, StatusChip } from "../components/common";
import { toast } from "../components/toast";

// ------------------------------------------------------------------ details & metadata

interface DetailsForm {
  name: string;
  description: string;
  tags: string[];
  metadataSchemaId: string;
  metadata: Record<string, unknown>;
}

export function DetailsTab({ doc, canWrite, onSaved }: { doc: DocumentDetail; canWrite: boolean; onSaved: () => void }) {
  const schemas = useQuery({ queryKey: ["metadata-schemas"], queryFn: async () => (await api.GET("/api/v1/metadata-schemas")).data as SchemaView[] });
  const tags = useQuery({ queryKey: ["tags"], queryFn: async () => (await api.GET("/api/v1/tags", { params: { query: {} } })).data as TagView[] });
  const form = useForm<DetailsForm>({
    values: {
      name: doc.name, description: doc.description ?? "", tags: doc.tags ?? [],
      metadataSchemaId: doc.metadataSchemaId ?? "", metadata: (doc.metadata ?? {}) as Record<string, unknown>,
    },
  });
  const schemaId = form.watch("metadataSchemaId");
  const schema = schemas.data?.find((s) => s.id === schemaId);
  const save = useMutation({
    mutationFn: (v: DetailsForm) => api.PATCH("/api/v1/documents/{id}", {
      params: { path: { id: doc.id }, header: { "If-Match": doc.etag } },
      body: { name: v.name, description: v.description, tags: v.tags, metadataSchemaId: v.metadataSchemaId || undefined, metadata: v.metadata },
    }),
    onSuccess: () => { toast.success("Saved"); onSaved(); },
    onError: toast.error,
  });
  return (
    <Stack component="form" spacing={2} onSubmit={form.handleSubmit((v) => save.mutate(v))}>
      <TextField label="Name" size="small" disabled={!canWrite} {...form.register("name", { required: true })} />
      <TextField label="Description" size="small" multiline minRows={2} disabled={!canWrite} {...form.register("description")} />
      <Controller control={form.control} name="tags" render={({ field }) => (
        <Autocomplete multiple freeSolo size="small" disabled={!canWrite} options={(tags.data ?? []).map((t) => t.name)}
          value={field.value} onChange={(_, v) => field.onChange(v)}
          renderInput={(p) => <TextField {...p} label="Tags" placeholder="Add tag" />} />
      )} />
      <TextField select size="small" label="Metadata schema" disabled={!canWrite} value={schemaId}
        onChange={(e) => form.setValue("metadataSchemaId", e.target.value)}>
        <MenuItem value="">None (free-form)</MenuItem>
        {(schemas.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
      </TextField>
      {schema?.fields.map((f) => <MetadataField key={f.key} field={f as FieldDef} form={form} disabled={!canWrite} />)}
      {!schema && Object.keys(doc.metadata ?? {}).length > 0 && (
        <Table size="small"><TableBody>
          {Object.entries(doc.metadata ?? {}).map(([k, v]) => <TableRow key={k}><TableCell>{k}</TableCell><TableCell>{String(v)}</TableCell></TableRow>)}
        </TableBody></Table>
      )}
      <Table size="small">
        <TableBody>
          <Info label="Type" value={doc.mimeType} />
          <Info label="Owner" value={doc.ownerName} />
          <Info label="Created" value={formatDate(doc.createdAt)} />
          <Info label="Checksum (SHA-256)" value={<Typography variant="caption" sx={{ wordBreak: "break-all" }}>{doc.currentVersion?.checksumSha256 ?? "—"}</Typography>} />
          <Info label="Retention" value={doc.retainUntil ? `Until ${formatDate(doc.retainUntil, false)}` : "None"} />
        </TableBody>
      </Table>
      {canWrite && <Box><Button type="submit" variant="contained" disabled={save.isPending || !form.formState.isDirty}>Save changes</Button></Box>}
    </Stack>
  );
}

function Info({ label, value }: { label: string; value: React.ReactNode }) {
  return <TableRow><TableCell sx={{ color: "text.secondary", width: 160 }}>{label}</TableCell><TableCell>{value ?? "—"}</TableCell></TableRow>;
}

function MetadataField({ field, form, disabled }: { field: FieldDef; form: ReturnType<typeof useForm<DetailsForm>>; disabled: boolean }) {
  const name = `metadata.${field.key}` as const;
  const label = field.label + (field.required ? " *" : "");
  if (field.type === "boolean") {
    return <Controller control={form.control} name={name} render={({ field: f }) => (
      <FormControlLabel control={<Checkbox checked={!!f.value} disabled={disabled} onChange={(e) => f.onChange(e.target.checked)} />} label={label} />
    )} />;
  }
  if (field.type === "select") {
    return <Controller control={form.control} name={name} render={({ field: f }) => (
      <TextField select size="small" label={label} disabled={disabled} value={(f.value as string) ?? ""} onChange={f.onChange}>
        <MenuItem value="">—</MenuItem>
        {(field.options ?? []).map((o) => <MenuItem key={o} value={o}>{o}</MenuItem>)}
      </TextField>
    )} />;
  }
  return <Controller control={form.control} name={name} render={({ field: f }) => (
    <TextField size="small" label={label} disabled={disabled} type={field.type === "number" ? "number" : field.type === "date" ? "date" : "text"}
      InputLabelProps={field.type === "date" ? { shrink: true } : undefined} value={(f.value as string) ?? ""} onChange={f.onChange} />
  )} />;
}

// ------------------------------------------------------------------ versions

export function VersionsTab({ doc, canWrite, onChanged }: { doc: DocumentDetail; canWrite: boolean; onChanged: () => void }) {
  const versions = useQuery({ queryKey: ["versions", doc.id, doc.currentVersion?.id],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}/versions", { params: { path: { id: doc.id } } })).data as VersionView[] });
  const [restore, setRestore] = useState<VersionView | null>(null);
  const doRestore = useMutation({
    mutationFn: (v: VersionView) => api.POST("/api/v1/documents/{id}/restore", { params: { path: { id: doc.id } }, body: { versionId: v.id } }),
    onSuccess: () => { toast.success("Version restored as a new version"); setRestore(null); onChanged(); versions.refetch(); },
    onError: toast.error,
  });
  const download = async (v: VersionView) => {
    try {
      const r = (await api.GET("/api/v1/documents/{id}/download", { params: { path: { id: doc.id }, query: { versionId: v.id } } })).data as AccessUrl;
      window.location.assign(r.url);
    } catch (e) {
      toast.error(e);
    }
  };
  if (versions.isLoading) return <Loading />;
  return (
    <>
      <List dense disablePadding>
        {(versions.data ?? []).map((v) => (
          <ListItem key={v.id} divider secondaryAction={<Stack direction="row">
            <Tooltip title="Download this version"><span><IconButton size="small" disabled={v.processingStatus === "INFECTED"} onClick={() => download(v)}><DownloadOutlined fontSize="small" /></IconButton></span></Tooltip>
            {canWrite && !v.current && <Tooltip title="Restore this version"><span><IconButton size="small" disabled={v.processingStatus !== "READY"} onClick={() => setRestore(v)}><RestoreOutlined fontSize="small" /></IconButton></span></Tooltip>}
          </Stack>}>
            <ListItemText
              primary={<Stack direction="row" spacing={1} alignItems="center">
                <Typography fontWeight={600}>Version {v.versionNumber}</Typography>
                {v.current && <Chip size="small" color="primary" label="Current" />}
                <StatusChip status={v.processingStatus} />
              </Stack>}
              secondary={<>{v.createdByName} · {formatDate(v.createdAt)} · {formatBytes(v.sizeBytes)}{v.comment ? ` — ${v.comment}` : ""}</>} />
          </ListItem>
        ))}
      </List>
      <ConfirmDialog open={!!restore} title="Restore version" confirmLabel="Restore"
        message={`Create a new version from version ${restore?.versionNumber}? History is preserved; nothing is overwritten.`}
        onClose={() => setRestore(null)} onConfirm={() => restore && doRestore.mutate(restore)} busy={doRestore.isPending} />
    </>
  );
}

// ------------------------------------------------------------------ workflow

export function WorkflowTab({ doc, onChanged }: { doc: DocumentDetail; onChanged: () => void }) {
  const qc = useQueryClient();
  const instances = useQuery({ queryKey: ["workflows", doc.id, doc.status],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}/workflows", { params: { path: { id: doc.id } } })).data as InstanceView[] });
  const cancel = useMutation({
    mutationFn: (id: string) => api.POST("/api/v1/workflow-instances/{id}/cancel", { params: { path: { id } } }),
    onSuccess: () => { toast.success("Workflow cancelled"); onChanged(); qc.invalidateQueries({ queryKey: ["workflows", doc.id] }); },
    onError: toast.error,
  });
  if (instances.isLoading) return <Loading />;
  if (!instances.data?.length) return <Typography color="text.secondary">No review workflows yet. Use “Submit for approval” from the actions menu.</Typography>;
  return (
    <Stack spacing={2}>
      {instances.data.map((i) => (
        <Box key={i.id} sx={{ border: 1, borderColor: "divider", borderRadius: 2, p: 1.5 }}>
          <Stack direction="row" justifyContent="space-between" alignItems="center">
            <Box>
              <Typography fontWeight={600}>{i.definitionName}</Typography>
              <Typography variant="caption" color="text.secondary">Submitted by {i.startedByName} · {formatDate(i.startedAt)}</Typography>
            </Box>
            <Stack direction="row" spacing={1} alignItems="center">
              <StatusChip status={i.status} />
              {i.status === "IN_PROGRESS" && <Button size="small" onClick={() => cancel.mutate(i.id)}>Cancel</Button>}
            </Stack>
          </Stack>
          <List dense>
            {i.tasks.map((t) => (
              <ListItem key={t.id} disableGutters>
                <ListItemText primary={<>{t.stepIndex + 1}. {t.stepName} <StatusChip status={t.status} /></>}
                  secondary={t.decidedAt ? `${t.decidedByName} · ${formatDate(t.decidedAt)}${t.comment ? ` — “${t.comment}”` : ""}` : `Assigned to ${t.assigneeName}`} />
              </ListItem>
            ))}
          </List>
        </Box>
      ))}
    </Stack>
  );
}

// ------------------------------------------------------------------ comments

export function CommentsTab({ documentId }: { documentId: string }) {
  const comments = useQuery({ queryKey: ["comments", documentId],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}/comments", { params: { path: { id: documentId } } })).data as CommentView[] });
  const [body, setBody] = useState("");
  const add = useMutation({
    mutationFn: () => api.POST("/api/v1/documents/{id}/comments", { params: { path: { id: documentId } }, body: { body } }),
    onSuccess: () => { setBody(""); comments.refetch(); },
    onError: toast.error,
  });
  return (
    <Stack spacing={2}>
      {(comments.data ?? []).map((c) => (
        <Box key={c.id}>
          <Typography variant="body2"><b>{c.authorName}</b> <Typography component="span" variant="caption" color="text.secondary">{timeAgo(c.createdAt)}</Typography></Typography>
          <Typography variant="body2" sx={{ whiteSpace: "pre-wrap" }}>{c.body}</Typography>
        </Box>
      ))}
      {comments.data?.length === 0 && <Typography color="text.secondary">No comments yet.</Typography>}
      <TextField multiline minRows={2} size="small" placeholder="Add a comment…" value={body} onChange={(e) => setBody(e.target.value)} />
      <Box><Button variant="contained" disabled={!body.trim() || add.isPending} onClick={() => add.mutate()}>Comment</Button></Box>
    </Stack>
  );
}

// ------------------------------------------------------------------ sharing

export function SharingTab({ documentId }: { documentId: string }) {
  const shares = useQuery({ queryKey: ["shares", documentId],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}/shares", { params: { path: { id: documentId } } })).data as ShareView[] });
  const revoke = useMutation({
    mutationFn: (id: string) => api.DELETE("/api/v1/shares/{id}", { params: { path: { id } } }),
    onSuccess: () => { toast.success("Share revoked"); shares.refetch(); },
    onError: toast.error,
  });
  if (shares.isLoading) return <Loading />;
  const active = (shares.data ?? []).filter((s) => !s.revokedAt);
  return (
    <Table size="small">
      <TableHead><TableRow><TableCell>Shared with</TableCell><TableCell>Access</TableCell><TableCell>Expires</TableCell><TableCell /></TableRow></TableHead>
      <TableBody>
        {active.map((s) => (
          <TableRow key={s.id}>
            <TableCell>{s.type === "LINK" ? <>Public link{s.passwordProtected ? " 🔒" : ""} <Typography variant="caption" color="text.secondary">({s.downloadCount}{s.maxDownloads ? `/${s.maxDownloads}` : ""} downloads)</Typography></> : s.sharedWithName}</TableCell>
            <TableCell>{s.permission}</TableCell>
            <TableCell>{s.expiresAt ? formatDate(s.expiresAt, false) : "Never"}</TableCell>
            <TableCell align="right"><Button size="small" color="error" onClick={() => revoke.mutate(s.id)}>Revoke</Button></TableCell>
          </TableRow>
        ))}
        {active.length === 0 && <TableRow><TableCell colSpan={4}><Typography color="text.secondary" variant="body2">Not shared.</Typography></TableCell></TableRow>}
      </TableBody>
    </Table>
  );
}

// ------------------------------------------------------------------ activity

export function ActivityTab({ documentId }: { documentId: string }) {
  const q = useInfiniteQuery({
    queryKey: ["audit", documentId],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/documents/{id}/audit", {
      params: { path: { id: documentId }, query: { cursor: pageParam, limit: 50 } },
    })).data!,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
    retry: false,
  });
  if (q.isLoading) return <Loading />;
  if (q.error) return <Alert severity="info">Activity is visible to document managers and auditors.</Alert>;
  const items = (q.data?.pages ?? []).flatMap((p) => p.items ?? []) as AuditView[];
  return (
    <>
      <List dense disablePadding>
        {items.map((a) => (
          <ListItem key={a.id} divider disableGutters>
            <ListItemText primary={<>{humanize(a.action)} {a.outcome !== "SUCCESS" && <StatusChip status={a.outcome} />}</>}
              secondary={`${a.actorName ?? "system"} · ${formatDate(a.occurredAt)}${a.clientIp ? ` · ${a.clientIp}` : ""}`} />
          </ListItem>
        ))}
      </List>
      {q.hasNextPage && <Button onClick={() => q.fetchNextPage()}>Load more</Button>}
    </>
  );
}

// ------------------------------------------------------------------ processing

interface Job { id: string; job_type: string; status: string; attempts: number; max_attempts: number; last_error?: string; updated_at: string }

export function ProcessingTab({ documentId }: { documentId: string }) {
  const jobs = useQuery({ queryKey: ["processing", documentId], refetchInterval: 4000,
    queryFn: async () => (await api.GET("/api/v1/documents/{id}/processing", { params: { path: { id: documentId } } })).data as unknown as Job[] });
  useEffect(() => undefined, []);
  if (jobs.isLoading) return <Loading />;
  return (
    <Table size="small">
      <TableHead><TableRow><TableCell>Step</TableCell><TableCell>Status</TableCell><TableCell>Attempts</TableCell><TableCell>Updated</TableCell></TableRow></TableHead>
      <TableBody>
        {(jobs.data ?? []).map((j) => (
          <TableRow key={j.id}>
            <TableCell>{humanize(j.job_type)}</TableCell>
            <TableCell><Tooltip title={j.last_error ?? ""}><span><StatusChip status={j.status} /></span></Tooltip></TableCell>
            <TableCell>{j.attempts}/{j.max_attempts}</TableCell>
            <TableCell>{timeAgo(j.updated_at)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
