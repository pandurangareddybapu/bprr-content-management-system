import Add from "@mui/icons-material/Add";
import DeleteOutline from "@mui/icons-material/DeleteOutline";
import DownloadOutlined from "@mui/icons-material/DownloadOutlined";
import EditOutlined from "@mui/icons-material/EditOutlined";
import ReplayOutlined from "@mui/icons-material/ReplayOutlined";
import {
  Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton,
  Link, MenuItem, Paper, Stack, Switch, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Tooltip, Typography,
} from "@mui/material";
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { AuditView, DefinitionView, FieldDef, HoldDocument, HoldView, PolicyView, SchemaView } from "@ecm/api-client";
import { formatDate, humanize, timeAgo } from "@ecm/shared";
import { useState } from "react";
import { Link as RouterLink } from "react-router-dom";
import { api, authFetch } from "../../api/client";
import { Loading, PageHeader, StatusChip } from "../../components/common";
import { type Principal, PrincipalPicker, useDirectory } from "../../components/pickers";
import { toast } from "../../components/toast";

// ------------------------------------------------------------------ metadata schemas

export function MetadataSchemasPage() {
  const qc = useQueryClient();
  const schemas = useQuery({ queryKey: ["metadata-schemas"], queryFn: async () => (await api.GET("/api/v1/metadata-schemas")).data as SchemaView[] });
  const [edit, setEdit] = useState<{ id?: string; name: string; description: string; fields: FieldDef[] } | null>(null);
  const save = useMutation({
    mutationFn: async () => {
      const body = { name: edit!.name, description: edit!.description, fields: edit!.fields };
      return edit!.id ? api.PUT("/api/v1/metadata-schemas/{id}", { params: { path: { id: edit!.id } }, body })
        : api.POST("/api/v1/metadata-schemas", { body });
    },
    onSuccess: () => { toast.success("Schema saved"); setEdit(null); qc.invalidateQueries({ queryKey: ["metadata-schemas"] }); },
    onError: toast.error,
  });
  const del = useMutation({ mutationFn: (id: string) => api.DELETE("/api/v1/metadata-schemas/{id}", { params: { path: { id } } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["metadata-schemas"] }), onError: toast.error });
  const setField = (i: number, patch: Partial<FieldDef>) => setEdit({ ...edit!, fields: edit!.fields.map((f, j) => (j === i ? { ...f, ...patch } : f)) });
  return (
    <>
      <PageHeader title="Metadata schemas" subtitle="Typed custom fields stored as validated JSONB and searchable"
        actions={<Button variant="contained" startIcon={<Add />} onClick={() => setEdit({ name: "", description: "", fields: [] })}>New schema</Button>} />
      <Stack spacing={2}>
        {(schemas.data ?? []).map((s) => (
          <Paper key={s.id} sx={{ p: 2 }}>
            <Stack direction="row" justifyContent="space-between">
              <Box><Typography fontWeight={600}>{s.name}</Typography><Typography variant="body2" color="text.secondary">{s.description}</Typography></Box>
              <Box>
                <IconButton aria-label="Edit" onClick={() => setEdit({ id: s.id, name: s.name, description: s.description ?? "", fields: s.fields as FieldDef[] })}><EditOutlined /></IconButton>
                <IconButton aria-label="Delete" onClick={() => del.mutate(s.id)}><DeleteOutline /></IconButton>
              </Box>
            </Stack>
            <Stack direction="row" gap={0.5} flexWrap="wrap" sx={{ mt: 1 }}>
              {s.fields.map((f) => <Chip key={f.key} size="small" variant="outlined" label={`${f.label} · ${f.type}${f.required ? " *" : ""}`} />)}
            </Stack>
          </Paper>
        ))}
      </Stack>
      {edit && (
        <Dialog open onClose={() => setEdit(null)} fullWidth maxWidth="md">
          <DialogTitle>{edit.id ? "Edit schema" : "New schema"}</DialogTitle>
          <DialogContent dividers>
            <Stack spacing={2}>
              <TextField size="small" label="Name" value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} />
              <TextField size="small" label="Description" value={edit.description} onChange={(e) => setEdit({ ...edit, description: e.target.value })} />
              {edit.fields.map((f, i) => (
                <Stack key={i} direction={{ xs: "column", md: "row" }} spacing={1} alignItems={{ md: "center" }}>
                  <TextField size="small" label="Key" value={f.key} onChange={(e) => setField(i, { key: e.target.value })} />
                  <TextField size="small" label="Label" value={f.label} onChange={(e) => setField(i, { label: e.target.value })} />
                  <TextField select size="small" label="Type" value={f.type} sx={{ minWidth: 110 }} onChange={(e) => setField(i, { type: e.target.value })}>
                    {["text", "number", "date", "boolean", "select"].map((t) => <MenuItem key={t} value={t}>{t}</MenuItem>)}
                  </TextField>
                  {f.type === "select" && <TextField size="small" label="Options (comma separated)" value={(f.options ?? []).join(",")}
                    onChange={(e) => setField(i, { options: e.target.value.split(",").map((x) => x.trim()).filter(Boolean) })} />}
                  <FormControlLabel control={<Checkbox checked={f.required} onChange={(e) => setField(i, { required: e.target.checked })} />} label="Required" />
                  <IconButton aria-label="Remove field" onClick={() => setEdit({ ...edit, fields: edit.fields.filter((_, j) => j !== i) })}><DeleteOutline /></IconButton>
                </Stack>
              ))}
              <Box><Button startIcon={<Add />} onClick={() => setEdit({ ...edit, fields: [...edit.fields, { key: "", label: "", type: "text", required: false, options: [] }] })}>Add field</Button></Box>
            </Stack>
          </DialogContent>
          <DialogActions><Button onClick={() => setEdit(null)}>Cancel</Button><Button variant="contained" disabled={!edit.name} onClick={() => save.mutate()}>Save</Button></DialogActions>
        </Dialog>
      )}
    </>
  );
}

// ------------------------------------------------------------------ workflow definitions

interface StepDraft { name: string; principal: Principal | null; dueDays: string }

export function WorkflowsAdminPage() {
  const qc = useQueryClient();
  const { users, roles, departments } = useDirectory();
  const defs = useQuery({ queryKey: ["workflow-definitions"], queryFn: async () => (await api.GET("/api/v1/workflows")).data as DefinitionView[] });
  const [edit, setEdit] = useState<{ id?: string; name: string; description: string; active: boolean; steps: StepDraft[] } | null>(null);
  const nameOf = (type: string, id: string) => (type === "USER" ? users.find((u) => u.id === id)?.displayName
    : type === "ROLE" ? roles.find((r) => r.id === id)?.name : departments.find((d) => d.id === id)?.name) ?? id;
  const save = useMutation({
    mutationFn: async () => {
      const body = { name: edit!.name, description: edit!.description, active: edit!.active,
        steps: edit!.steps.map((s) => ({ name: s.name, assigneeType: s.principal!.type, assigneeId: s.principal!.id, dueDays: s.dueDays ? Number(s.dueDays) : undefined })) };
      return edit!.id ? api.PUT("/api/v1/workflows/{id}", { params: { path: { id: edit!.id } }, body }) : api.POST("/api/v1/workflows", { body });
    },
    onSuccess: () => { toast.success("Workflow saved"); setEdit(null); qc.invalidateQueries({ queryKey: ["workflow-definitions"] }); },
    onError: toast.error,
  });
  return (
    <>
      <PageHeader title="Workflows" subtitle="Sequential review and approval chains assigned to users, roles or departments"
        actions={<Button variant="contained" startIcon={<Add />} onClick={() => setEdit({ name: "", description: "", active: true, steps: [{ name: "Review", principal: null, dueDays: "" }] })}>New workflow</Button>} />
      <Stack spacing={2}>
        {(defs.data ?? []).map((d) => (
          <Paper key={d.id} sx={{ p: 2 }}>
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Box><Typography fontWeight={600}>{d.name} {!d.active && <Chip size="small" label="Inactive" />}</Typography>
                <Typography variant="body2" color="text.secondary">{d.description}</Typography></Box>
              <IconButton aria-label="Edit" onClick={() => setEdit({ id: d.id, name: d.name, description: d.description ?? "", active: d.active,
                steps: d.steps.map((s) => ({ name: s.name, dueDays: s.dueDays ? String(s.dueDays) : "",
                  principal: { type: s.assigneeType as Principal["type"], id: s.assigneeId, label: nameOf(s.assigneeType, s.assigneeId) } })) })}><EditOutlined /></IconButton>
            </Stack>
            <Typography variant="body2" sx={{ mt: 1 }}>
              {d.steps.map((s, i) => `${i + 1}. ${s.name} (${humanize(s.assigneeType)}: ${nameOf(s.assigneeType, s.assigneeId)})`).join("  →  ")}
            </Typography>
          </Paper>
        ))}
      </Stack>
      {edit && (
        <Dialog open onClose={() => setEdit(null)} fullWidth maxWidth="md">
          <DialogTitle>{edit.id ? "Edit workflow" : "New workflow"}</DialogTitle>
          <DialogContent dividers>
            <Stack spacing={2}>
              <TextField size="small" label="Name" value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} />
              <TextField size="small" label="Description" value={edit.description} onChange={(e) => setEdit({ ...edit, description: e.target.value })} />
              <FormControlLabel control={<Switch checked={edit.active} onChange={(e) => setEdit({ ...edit, active: e.target.checked })} />} label="Active" />
              {edit.steps.map((s, i) => (
                <Stack key={i} direction={{ xs: "column", md: "row" }} spacing={1} alignItems={{ md: "center" }}>
                  <Typography sx={{ minWidth: 24 }}>{i + 1}.</Typography>
                  <TextField size="small" label="Step" value={s.name} onChange={(e) => setEdit({ ...edit, steps: edit.steps.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })} />
                  <PrincipalPicker types={["USER", "ROLE", "DEPARTMENT"]} label="Assignee" value={s.principal}
                    onChange={(p) => setEdit({ ...edit, steps: edit.steps.map((x, j) => (j === i ? { ...x, principal: p } : x)) })} />
                  <TextField size="small" type="number" label="Due (days)" sx={{ width: 110 }} value={s.dueDays}
                    onChange={(e) => setEdit({ ...edit, steps: edit.steps.map((x, j) => (j === i ? { ...x, dueDays: e.target.value } : x)) })} />
                  <IconButton aria-label="Remove step" disabled={edit.steps.length === 1} onClick={() => setEdit({ ...edit, steps: edit.steps.filter((_, j) => j !== i) })}><DeleteOutline /></IconButton>
                </Stack>
              ))}
              <Box><Button startIcon={<Add />} onClick={() => setEdit({ ...edit, steps: [...edit.steps, { name: "", principal: null, dueDays: "" }] })}>Add step</Button></Box>
            </Stack>
          </DialogContent>
          <DialogActions><Button onClick={() => setEdit(null)}>Cancel</Button>
            <Button variant="contained" disabled={!edit.name || edit.steps.some((s) => !s.name || !s.principal)} onClick={() => save.mutate()}>Save</Button></DialogActions>
        </Dialog>
      )}
    </>
  );
}

// ------------------------------------------------------------------ retention & legal holds

export function RetentionPage() {
  const qc = useQueryClient();
  const [tab, setTab] = useState("policies");
  const policies = useQuery({ queryKey: ["retention-policies"], queryFn: async () => (await api.GET("/api/v1/retention-policies")).data as PolicyView[] });
  const holds = useQuery({ queryKey: ["legal-holds"], queryFn: async () => (await api.GET("/api/v1/legal-holds")).data as HoldView[] });
  const [policy, setPolicy] = useState<{ id?: string; name: string; description: string; retentionDays: string; triggerEvent: string; disposition: string } | null>(null);
  const [apply, setApply] = useState<PolicyView | null>(null);
  const [hold, setHold] = useState<{ name: string; reason: string; matterRef: string } | null>(null);
  const [openHold, setOpenHold] = useState<HoldView | null>(null);
  const refresh = () => { qc.invalidateQueries({ queryKey: ["retention-policies"] }); qc.invalidateQueries({ queryKey: ["legal-holds"] }); };

  const savePolicy = useMutation({
    mutationFn: async () => {
      const body = { name: policy!.name, description: policy!.description, retentionDays: Number(policy!.retentionDays), triggerEvent: policy!.triggerEvent, disposition: policy!.disposition };
      return policy!.id ? api.PUT("/api/v1/retention-policies/{id}", { params: { path: { id: policy!.id } }, body }) : api.POST("/api/v1/retention-policies", { body });
    },
    onSuccess: () => { toast.success("Policy saved"); setPolicy(null); refresh(); }, onError: toast.error,
  });
  const createHold = useMutation({ mutationFn: () => api.POST("/api/v1/legal-holds", { body: hold! }),
    onSuccess: () => { toast.success("Legal hold created"); setHold(null); refresh(); }, onError: toast.error });
  const release = useMutation({ mutationFn: (id: string) => api.POST("/api/v1/legal-holds/{id}/release", { params: { path: { id } } }),
    onSuccess: () => { toast.success("Hold released"); refresh(); }, onError: toast.error });
  const run = useMutation({ mutationFn: async () => (await api.POST("/api/v1/retention/run")).data,
    onSuccess: (r) => toast.success(`Disposition run: ${JSON.stringify(r)}`), onError: toast.error });

  return (
    <>
      <PageHeader title="Retention & legal holds" subtitle="Records management: controlled disposition and preservation"
        actions={<>
          <Button onClick={() => run.mutate()}>Run disposition now</Button>
          {tab === "policies"
            ? <Button variant="contained" startIcon={<Add />} onClick={() => setPolicy({ name: "", description: "", retentionDays: "365", triggerEvent: "CREATED", disposition: "REVIEW" })}>New policy</Button>
            : <Button variant="contained" startIcon={<Add />} onClick={() => setHold({ name: "", reason: "", matterRef: "" })}>New legal hold</Button>}
        </>} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}><Tab value="policies" label="Retention policies" /><Tab value="holds" label="Legal holds" /></Tabs>
      {tab === "policies" ? (
        <Paper>
          <Table size="small">
            <TableHead><TableRow><TableCell>Policy</TableCell><TableCell>Period</TableCell><TableCell>From</TableCell><TableCell>Disposition</TableCell><TableCell align="right">Documents</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{(policies.data ?? []).map((p) => (
              <TableRow key={p.id} hover>
                <TableCell><Typography fontWeight={500}>{p.name}</Typography><Typography variant="caption" color="text.secondary">{p.description}</Typography></TableCell>
                <TableCell>{p.retentionDays} days</TableCell><TableCell>{humanize(p.triggerEvent)}</TableCell><TableCell>{humanize(p.disposition)}</TableCell>
                <TableCell align="right">{p.documentCount}</TableCell>
                <TableCell align="right">
                  <Button size="small" onClick={() => setApply(p)}>Apply</Button>
                  <IconButton size="small" aria-label="Edit" onClick={() => setPolicy({ id: p.id, name: p.name, description: p.description ?? "", retentionDays: String(p.retentionDays), triggerEvent: p.triggerEvent, disposition: p.disposition })}><EditOutlined fontSize="small" /></IconButton>
                </TableCell>
              </TableRow>
            ))}</TableBody>
          </Table>
        </Paper>
      ) : (
        <Paper>
          <Table size="small">
            <TableHead><TableRow><TableCell>Hold</TableCell><TableCell>Matter</TableCell><TableCell>Status</TableCell><TableCell>Created</TableCell><TableCell align="right">Documents</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{(holds.data ?? []).map((h) => (
              <TableRow key={h.id} hover>
                <TableCell><Link component="button" onClick={() => setOpenHold(h)} fontWeight={500}>{h.name}</Link><Typography variant="caption" display="block" color="text.secondary">{h.reason}</Typography></TableCell>
                <TableCell>{h.matterRef ?? "—"}</TableCell><TableCell><StatusChip status={h.status} /></TableCell>
                <TableCell>{h.createdByName} · {formatDate(h.createdAt, false)}</TableCell><TableCell align="right">{h.documentCount}</TableCell>
                <TableCell align="right">{h.status === "ACTIVE" && <Button size="small" color="error" onClick={() => release.mutate(h.id)}>Release</Button>}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table>
        </Paper>
      )}

      {policy && (
        <Dialog open onClose={() => setPolicy(null)} fullWidth maxWidth="sm">
          <DialogTitle>{policy.id ? "Edit policy" : "New retention policy"}</DialogTitle>
          <DialogContent dividers><Stack spacing={2}>
            <TextField size="small" label="Name" value={policy.name} onChange={(e) => setPolicy({ ...policy, name: e.target.value })} />
            <TextField size="small" label="Description" value={policy.description} onChange={(e) => setPolicy({ ...policy, description: e.target.value })} />
            <TextField size="small" type="number" label="Retention (days)" value={policy.retentionDays} onChange={(e) => setPolicy({ ...policy, retentionDays: e.target.value })} />
            <TextField select size="small" label="Counted from" value={policy.triggerEvent} onChange={(e) => setPolicy({ ...policy, triggerEvent: e.target.value })}>
              <MenuItem value="CREATED">Creation date</MenuItem><MenuItem value="MODIFIED">Last modification</MenuItem></TextField>
            <TextField select size="small" label="At the end of the period" value={policy.disposition} onChange={(e) => setPolicy({ ...policy, disposition: e.target.value })}>
              <MenuItem value="REVIEW">Notify owner for review</MenuItem><MenuItem value="ARCHIVE">Archive (read-only)</MenuItem><MenuItem value="DELETE">Destroy (purge)</MenuItem></TextField>
            {policy.id && <Alert severity="info" variant="outlined">Changing the period recalculates retain-until dates of governed documents.</Alert>}
          </Stack></DialogContent>
          <DialogActions><Button onClick={() => setPolicy(null)}>Cancel</Button><Button variant="contained" disabled={!policy.name} onClick={() => savePolicy.mutate()}>Save</Button></DialogActions>
        </Dialog>
      )}
      {apply && <ApplyPolicyDialog policy={apply} onClose={() => { setApply(null); refresh(); }} />}
      {hold && (
        <Dialog open onClose={() => setHold(null)} fullWidth maxWidth="sm">
          <DialogTitle>New legal hold</DialogTitle>
          <DialogContent dividers><Stack spacing={2}>
            <TextField size="small" label="Name" value={hold.name} onChange={(e) => setHold({ ...hold, name: e.target.value })} />
            <TextField size="small" label="Matter reference" value={hold.matterRef} onChange={(e) => setHold({ ...hold, matterRef: e.target.value })} />
            <TextField size="small" multiline minRows={2} label="Reason" value={hold.reason} onChange={(e) => setHold({ ...hold, reason: e.target.value })} />
          </Stack></DialogContent>
          <DialogActions><Button onClick={() => setHold(null)}>Cancel</Button><Button variant="contained" disabled={!hold.name} onClick={() => createHold.mutate()}>Create</Button></DialogActions>
        </Dialog>
      )}
      {openHold && <HoldDocumentsDialog hold={openHold} onClose={() => { setOpenHold(null); refresh(); }} />}
    </>
  );
}

function ApplyPolicyDialog({ policy, onClose }: { policy: PolicyView; onClose: () => void }) {
  const [ids, setIds] = useState("");
  const mutation = useMutation({
    mutationFn: async () => (await api.POST("/api/v1/retention-policies/{id}/apply", { params: { path: { id: policy.id } },
      body: { documentIds: ids.split(/[\s,]+/).filter(Boolean) } })).data as { applied: number },
    onSuccess: (r) => { toast.success(`Applied to ${r.applied} document(s)`); onClose(); }, onError: toast.error,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Apply “{policy.name}”</DialogTitle>
      <DialogContent dividers>
        <TextField fullWidth multiline minRows={3} label="Document IDs" helperText="Paste document IDs separated by commas or new lines" value={ids} onChange={(e) => setIds(e.target.value)} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={!ids.trim()} onClick={() => mutation.mutate()}>Apply</Button></DialogActions>
    </Dialog>
  );
}

function HoldDocumentsDialog({ hold, onClose }: { hold: HoldView; onClose: () => void }) {
  const docs = useQuery({ queryKey: ["hold-docs", hold.id], queryFn: async () => (await api.GET("/api/v1/legal-holds/{id}/documents", { params: { path: { id: hold.id } } })).data as HoldDocument[] });
  const [ids, setIds] = useState("");
  const add = useMutation({
    mutationFn: () => api.POST("/api/v1/legal-holds/{id}/documents", { params: { path: { id: hold.id } }, body: { documentIds: ids.split(/[\s,]+/).filter(Boolean) } }),
    onSuccess: () => { setIds(""); docs.refetch(); toast.success("Documents placed on hold"); }, onError: toast.error,
  });
  const remove = useMutation({
    mutationFn: (documentId: string) => api.DELETE("/api/v1/legal-holds/{id}/documents/{documentId}", { params: { path: { id: hold.id, documentId } } }),
    onSuccess: () => docs.refetch(), onError: toast.error,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{hold.name}</DialogTitle>
      <DialogContent dividers>
        {hold.status === "ACTIVE" && (
          <Stack direction="row" spacing={1} sx={{ mb: 2 }}>
            <TextField fullWidth size="small" label="Add document IDs" value={ids} onChange={(e) => setIds(e.target.value)} />
            <Button variant="contained" disabled={!ids.trim()} onClick={() => add.mutate()}>Add</Button>
          </Stack>
        )}
        <Table size="small"><TableBody>
          {(docs.data ?? []).map((d) => (
            <TableRow key={d.documentId}>
              <TableCell><Link component={RouterLink} to={`/documents/view/${d.documentId}`}>{d.name}</Link></TableCell>
              <TableCell><StatusChip status={d.status} /></TableCell><TableCell>{formatDate(d.addedAt)}</TableCell>
              <TableCell align="right">{hold.status === "ACTIVE" && <Button size="small" onClick={() => remove.mutate(d.documentId)}>Remove</Button>}</TableCell>
            </TableRow>
          ))}
          {docs.data?.length === 0 && <TableRow><TableCell>No documents on this hold.</TableCell></TableRow>}
        </TableBody></Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ audit

export function AuditPage() {
  const [action, setAction] = useState("");
  const [outcome, setOutcome] = useState("");
  const [from, setFrom] = useState("");
  const q = useInfiniteQuery({
    queryKey: ["audit-all", action, outcome, from],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/audit", { params: { query: {
      action: action || undefined, outcome: outcome || undefined, from: from ? new Date(from).toISOString() : undefined, cursor: pageParam, limit: 100,
    } } })).data!,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
  });
  const items = (q.data?.pages ?? []).flatMap((p) => p.items ?? []) as AuditView[];
  const exportAudit = async () => {
    try {
      const res = await authFetch(`/api/v1/audit/export${from ? `?from=${encodeURIComponent(new Date(from).toISOString())}` : ""}`);
      const url = URL.createObjectURL(await res.blob());
      const a = document.createElement("a");
      a.href = url;
      a.download = `audit-${new Date().toISOString().slice(0, 10)}.ndjson`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      toast.error(e);
    }
  };
  return (
    <>
      <PageHeader title="Audit trail" subtitle="Append-only record of access and changes; exports are hash-chained (tamper-evident)"
        actions={<Button variant="outlined" startIcon={<DownloadOutlined />} onClick={exportAudit}>Export (NDJSON)</Button>} />
      <Paper sx={{ p: 2, mb: 2 }}>
        <Stack direction={{ xs: "column", sm: "row" }} spacing={1}>
          <TextField size="small" label="Action (e.g. DOCUMENT_DOWNLOADED)" value={action} onChange={(e) => setAction(e.target.value.toUpperCase())} />
          <TextField select size="small" label="Outcome" value={outcome} onChange={(e) => setOutcome(e.target.value)} sx={{ minWidth: 140 }}>
            <MenuItem value="">Any</MenuItem><MenuItem value="SUCCESS">Success</MenuItem><MenuItem value="DENIED">Denied</MenuItem></TextField>
          <TextField size="small" type="date" label="From" InputLabelProps={{ shrink: true }} value={from} onChange={(e) => setFrom(e.target.value)} />
        </Stack>
      </Paper>
      {q.isLoading ? <Loading /> : (
        <Paper>
          <Table size="small">
            <TableHead><TableRow><TableCell>When</TableCell><TableCell>Actor</TableCell><TableCell>Action</TableCell><TableCell>Resource</TableCell><TableCell>Outcome</TableCell><TableCell>Client</TableCell></TableRow></TableHead>
            <TableBody>{items.map((a) => (
              <TableRow key={a.id} hover>
                <TableCell><Tooltip title={formatDate(a.occurredAt)}><span>{timeAgo(a.occurredAt)}</span></Tooltip></TableCell>
                <TableCell>{a.actorName}</TableCell>
                <TableCell><Tooltip title={JSON.stringify(a.details)}><span>{humanize(a.action)}</span></Tooltip></TableCell>
                <TableCell>{a.documentId ? <Link component={RouterLink} to={`/documents/view/${a.documentId}`}>{humanize(a.resourceType)}</Link> : humanize(a.resourceType)}</TableCell>
                <TableCell><StatusChip status={a.outcome} /></TableCell>
                <TableCell><Typography variant="caption">{a.clientIp}</Typography></TableCell>
              </TableRow>
            ))}</TableBody>
          </Table>
          {q.hasNextPage && <Button fullWidth onClick={() => q.fetchNextPage()}>Load more</Button>}
        </Paper>
      )}
    </>
  );
}

// ------------------------------------------------------------------ processing

interface Job { id: string; document_id: string; document_name: string; job_type: string; status: string; attempts: number; max_attempts: number; last_error?: string; updated_at: string }

export function ProcessingPage() {
  const qc = useQueryClient();
  const [status, setStatus] = useState("");
  const jobs = useQuery({ queryKey: ["admin-jobs", status], refetchInterval: 5000,
    queryFn: async () => (await api.GET("/api/v1/admin/processing-jobs", { params: { query: { status: status || undefined } } })).data as unknown as Job[] });
  const retry = useMutation({ mutationFn: (id: string) => api.POST("/api/v1/admin/processing-jobs/{id}/retry", { params: { path: { id } } }),
    onSuccess: () => { toast.success("Job re-queued"); qc.invalidateQueries({ queryKey: ["admin-jobs"] }); }, onError: toast.error });
  const reindex = useMutation({ mutationFn: async () => (await api.POST("/api/v1/admin/search/reindex")).data as { reindexed: number },
    onSuccess: (r) => toast.success(`Re-indexed ${r.reindexed} documents`), onError: toast.error });
  return (
    <>
      <PageHeader title="Processing" subtitle="Scanning, extraction, OCR, media and indexing jobs with retry and dead-letter handling"
        actions={<>
          <TextField select size="small" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 150 }} SelectProps={{ displayEmpty: true }}>
            <MenuItem value="">All statuses</MenuItem>
            {["PENDING", "RUNNING", "SUCCEEDED", "FAILED", "DEAD", "SKIPPED"].map((s) => <MenuItem key={s} value={s}>{humanize(s)}</MenuItem>)}
          </TextField>
          <Button variant="outlined" onClick={() => reindex.mutate()} disabled={reindex.isPending}>Rebuild search index</Button>
        </>} />
      {jobs.isLoading ? <Loading /> : (
        <Paper>
          <Table size="small">
            <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Job</TableCell><TableCell>Status</TableCell><TableCell>Attempts</TableCell><TableCell>Error</TableCell><TableCell>Updated</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{(jobs.data ?? []).map((j) => (
              <TableRow key={j.id} hover>
                <TableCell><Link component={RouterLink} to={`/documents/view/${j.document_id}`}>{j.document_name}</Link></TableCell>
                <TableCell>{humanize(j.job_type)}</TableCell><TableCell><StatusChip status={j.status} /></TableCell>
                <TableCell>{j.attempts}/{j.max_attempts}</TableCell>
                <TableCell sx={{ maxWidth: 320 }}><Typography variant="caption" noWrap display="block" title={j.last_error}>{j.last_error ?? ""}</Typography></TableCell>
                <TableCell>{timeAgo(j.updated_at)}</TableCell>
                <TableCell align="right">{["FAILED", "DEAD", "SKIPPED"].includes(j.status) && <Tooltip title="Retry"><IconButton size="small" onClick={() => retry.mutate(j.id)}><ReplayOutlined fontSize="small" /></IconButton></Tooltip>}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table>
        </Paper>
      )}
    </>
  );
}
