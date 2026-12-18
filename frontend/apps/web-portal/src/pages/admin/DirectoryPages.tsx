import Add from "@mui/icons-material/Add";
import DeleteOutline from "@mui/icons-material/DeleteOutline";
import EditOutlined from "@mui/icons-material/EditOutlined";
import {
  Autocomplete, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton,
  MenuItem, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from "@mui/material";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { DepartmentView, PermissionView, RoleView, TenantView, UserView } from "@ecm/api-client";
import { formatBytes, formatDate, humanize, timeAgo } from "@ecm/shared";
import { useState } from "react";
import { api } from "../../api/client";
import { ConfirmDialog, Loading, PageHeader, StatusChip } from "../../components/common";
import { toast } from "../../components/toast";
import { useDirectory } from "../../components/pickers";

// ------------------------------------------------------------------ users

export function UsersPage() {
  const qc = useQueryClient();
  const [q, setQ] = useState("");
  const [edit, setEdit] = useState<UserView | "new" | null>(null);
  const users = useQuery({ queryKey: ["users", q], queryFn: async () => (await api.GET("/api/v1/users", { params: { query: { q: q || undefined } } })).data as UserView[] });
  return (
    <>
      <PageHeader title="Users" subtitle="Members of this organization, their department and roles"
        actions={<><TextField size="small" placeholder="Filter…" value={q} onChange={(e) => setQ(e.target.value)} />
          <Button variant="contained" startIcon={<Add />} onClick={() => setEdit("new")}>Add user</Button></>} />
      {users.isLoading ? <Loading /> : (
        <Paper>
          <Table size="small">
            <TableHead><TableRow><TableCell>User</TableCell><TableCell>Department</TableCell><TableCell>Roles</TableCell><TableCell>Status</TableCell><TableCell>Last sign-in</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {(users.data ?? []).map((u) => (
                <TableRow key={u.id} hover>
                  <TableCell><Typography fontWeight={500}>{u.displayName}</Typography><Typography variant="caption" color="text.secondary">{u.username} · {u.email}</Typography></TableCell>
                  <TableCell>{u.departmentName ?? "—"}</TableCell>
                  <TableCell><Stack direction="row" gap={0.5} flexWrap="wrap">{u.roles.map((r) => <Chip key={r.id} size="small" label={r.name} />)}</Stack></TableCell>
                  <TableCell><StatusChip status={u.membershipStatus} /></TableCell>
                  <TableCell>{u.lastLoginAt ? timeAgo(u.lastLoginAt) : "never"}</TableCell>
                  <TableCell align="right"><IconButton size="small" aria-label="Edit" onClick={() => setEdit(u)}><EditOutlined fontSize="small" /></IconButton></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Paper>
      )}
      {edit && <UserDialog user={edit === "new" ? null : edit} onClose={() => { setEdit(null); qc.invalidateQueries({ queryKey: ["users"] }); }} />}
    </>
  );
}

function UserDialog({ user, onClose }: { user: UserView | null; onClose: () => void }) {
  const { roles, departments } = useDirectory();
  const [username, setUsername] = useState(user?.username ?? "");
  const [displayName, setDisplayName] = useState(user?.displayName ?? "");
  const [email, setEmail] = useState(user?.email ?? "");
  const [password, setPassword] = useState("");
  const [departmentId, setDepartmentId] = useState(user?.departmentId ?? "");
  const [roleIds, setRoleIds] = useState<string[]>(user?.roles.map((r) => r.id) ?? []);
  const [status, setStatus] = useState(user?.membershipStatus ?? "ACTIVE");
  const save = useMutation({
    mutationFn: async () => user
      ? api.PATCH("/api/v1/users/{id}", { params: { path: { id: user.id } }, body: {
          displayName, roleIds, departmentId: departmentId || undefined, clearDepartment: !departmentId,
          status: status !== user.membershipStatus ? status : undefined } })
      : api.POST("/api/v1/users", { body: { username, displayName, email, password: password || undefined, departmentId: departmentId || undefined, roleIds } }),
    onSuccess: () => { toast.success("User saved"); onClose(); },
    onError: toast.error,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{user ? `Edit ${user.displayName}` : "Add user"}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          <TextField size="small" label="Username" value={username} disabled={!!user} onChange={(e) => setUsername(e.target.value)} />
          <TextField size="small" label="Display name" value={displayName} onChange={(e) => setDisplayName(e.target.value)} />
          {!user && <TextField size="small" label="E-mail" value={email} onChange={(e) => setEmail(e.target.value)} />}
          {!user && <TextField size="small" type="password" label="Initial password (local accounts)" helperText="Leave empty for SSO-only users" value={password} onChange={(e) => setPassword(e.target.value)} />}
          <TextField select size="small" label="Department" value={departmentId} onChange={(e) => setDepartmentId(e.target.value)}>
            <MenuItem value="">None</MenuItem>
            {departments.map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}
          </TextField>
          <Autocomplete multiple size="small" options={roles.map((r) => r.id)} value={roleIds} onChange={(_, v) => setRoleIds(v)}
            getOptionLabel={(id) => roles.find((r) => r.id === id)?.name ?? id} renderInput={(p) => <TextField {...p} label="Roles" />} />
          {user && <TextField select size="small" label="Membership" value={status} onChange={(e) => setStatus(e.target.value)}>
            <MenuItem value="ACTIVE">Active</MenuItem><MenuItem value="SUSPENDED">Suspended</MenuItem>
          </TextField>}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!username || save.isPending} onClick={() => save.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ departments

export function DepartmentsPage() {
  const qc = useQueryClient();
  const deps = useQuery({ queryKey: ["departments"], queryFn: async () => (await api.GET("/api/v1/departments")).data as DepartmentView[] });
  const [name, setName] = useState("");
  const [parentId, setParentId] = useState("");
  const [remove, setRemove] = useState<DepartmentView | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ["departments"] });
  const create = useMutation({ mutationFn: () => api.POST("/api/v1/departments", { body: { name, parentId: parentId || undefined } }),
    onSuccess: () => { setName(""); refresh(); toast.success("Department created"); }, onError: toast.error });
  const del = useMutation({ mutationFn: (id: string) => api.DELETE("/api/v1/departments/{id}", { params: { path: { id } } }),
    onSuccess: () => { setRemove(null); refresh(); toast.success("Department deleted"); }, onError: toast.error });
  const list = deps.data ?? [];
  return (
    <>
      <PageHeader title="Departments" subtitle="Departments group users for permissions, workflow routing and reporting" />
      <Paper sx={{ p: 2, mb: 2 }}>
        <Stack direction={{ xs: "column", sm: "row" }} spacing={1}>
          <TextField size="small" label="New department" value={name} onChange={(e) => setName(e.target.value)} />
          <TextField select size="small" label="Parent" value={parentId} onChange={(e) => setParentId(e.target.value)} sx={{ minWidth: 200 }}>
            <MenuItem value="">None</MenuItem>{list.map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}
          </TextField>
          <Button variant="contained" disabled={!name.trim()} onClick={() => create.mutate()}>Add</Button>
        </Stack>
      </Paper>
      <Paper>
        <Table size="small">
          <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Parent</TableCell><TableCell align="right">Members</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>{list.map((d) => (
            <TableRow key={d.id}><TableCell>{d.name}</TableCell><TableCell>{list.find((p) => p.id === d.parentId)?.name ?? "—"}</TableCell>
              <TableCell align="right">{d.memberCount}</TableCell>
              <TableCell align="right"><IconButton size="small" aria-label="Delete" onClick={() => setRemove(d)}><DeleteOutline fontSize="small" /></IconButton></TableCell></TableRow>
          ))}</TableBody>
        </Table>
      </Paper>
      <ConfirmDialog open={!!remove} danger title="Delete department" message={`Delete “${remove?.name}”? It must have no members, children or content.`}
        onClose={() => setRemove(null)} onConfirm={() => remove && del.mutate(remove.id)} />
    </>
  );
}

// ------------------------------------------------------------------ roles

export function RolesPage() {
  const qc = useQueryClient();
  const roles = useQuery({ queryKey: ["roles"], queryFn: async () => (await api.GET("/api/v1/roles")).data as RoleView[] });
  const perms = useQuery({ queryKey: ["permissions"], queryFn: async () => (await api.GET("/api/v1/permissions")).data as PermissionView[] });
  const [edit, setEdit] = useState<{ id?: string; name: string; description: string; permissions: string[] } | null>(null);
  const save = useMutation({
    mutationFn: async () => edit!.id
      ? api.PUT("/api/v1/roles/{id}", { params: { path: { id: edit!.id } }, body: edit! })
      : api.POST("/api/v1/roles", { body: edit! }),
    onSuccess: () => { toast.success("Role saved"); setEdit(null); qc.invalidateQueries({ queryKey: ["roles"] }); },
    onError: toast.error,
  });
  const del = useMutation({ mutationFn: (id: string) => api.DELETE("/api/v1/roles/{id}", { params: { path: { id } } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["roles"] }), onError: toast.error });
  return (
    <>
      <PageHeader title="Roles" subtitle="Tenant permissions (RBAC). Document access is granted separately via folder and document ACLs."
        actions={<Button variant="contained" startIcon={<Add />} onClick={() => setEdit({ name: "", description: "", permissions: [] })}>New role</Button>} />
      <Paper>
        <Table size="small">
          <TableHead><TableRow><TableCell>Role</TableCell><TableCell>Permissions</TableCell><TableCell align="right">Members</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>{(roles.data ?? []).map((r) => (
            <TableRow key={r.id} hover>
              <TableCell><Typography fontWeight={500}>{r.name}</Typography><Typography variant="caption" color="text.secondary">{r.systemRole ? "Built-in" : r.description}</Typography></TableCell>
              <TableCell><Stack direction="row" gap={0.5} flexWrap="wrap">{r.permissions.map((p) => <Chip key={p} size="small" variant="outlined" label={humanize(p)} />)}</Stack></TableCell>
              <TableCell align="right">{r.memberCount}</TableCell>
              <TableCell align="right">
                <IconButton size="small" aria-label="Edit" onClick={() => setEdit({ id: r.id, name: r.name, description: r.description ?? "", permissions: r.permissions })}><EditOutlined fontSize="small" /></IconButton>
                {!r.systemRole && <IconButton size="small" aria-label="Delete" onClick={() => del.mutate(r.id)}><DeleteOutline fontSize="small" /></IconButton>}
              </TableCell>
            </TableRow>
          ))}</TableBody>
        </Table>
      </Paper>
      {edit && (
        <Dialog open onClose={() => setEdit(null)} fullWidth maxWidth="sm">
          <DialogTitle>{edit.id ? "Edit role" : "New role"}</DialogTitle>
          <DialogContent dividers>
            <Stack spacing={1.5}>
              <TextField size="small" label="Name" value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} />
              <TextField size="small" label="Description" value={edit.description} onChange={(e) => setEdit({ ...edit, description: e.target.value })} />
              {(perms.data ?? []).map((p) => (
                <FormControlLabel key={p.code} control={<Checkbox checked={edit.permissions.includes(p.code)}
                  onChange={(e) => setEdit({ ...edit, permissions: e.target.checked ? [...edit.permissions, p.code] : edit.permissions.filter((x) => x !== p.code) })} />}
                  label={<><Typography variant="body2" fontWeight={500}>{humanize(p.code)}</Typography><Typography variant="caption" color="text.secondary">{p.description}</Typography></>} />
              ))}
            </Stack>
          </DialogContent>
          <DialogActions><Button onClick={() => setEdit(null)}>Cancel</Button><Button variant="contained" disabled={!edit.name} onClick={() => save.mutate()}>Save</Button></DialogActions>
        </Dialog>
      )}
    </>
  );
}

// ------------------------------------------------------------------ tenants (platform admin)

export function TenantsPage() {
  const qc = useQueryClient();
  const tenants = useQuery({ queryKey: ["tenants"], queryFn: async () => (await api.GET("/api/v1/tenants")).data as TenantView[] });
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [quotaGb, setQuotaGb] = useState("");
  const create = useMutation({
    mutationFn: () => api.POST("/api/v1/tenants", { body: { name, slug, storageQuotaBytes: quotaGb ? Number(quotaGb) * 1024 ** 3 : undefined } }),
    onSuccess: () => { toast.success("Tenant created — you are its first administrator"); setName(""); setSlug(""); qc.invalidateQueries({ queryKey: ["tenants"] }); qc.invalidateQueries({ queryKey: ["me"] }); },
    onError: toast.error,
  });
  const update = useMutation({
    mutationFn: (v: { id: string; status: string }) => api.PATCH("/api/v1/tenants/{id}", { params: { path: { id: v.id } }, body: { status: v.status } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["tenants"] }), onError: toast.error,
  });
  return (
    <>
      <PageHeader title="Tenants" subtitle="Platform administration: isolated organizations sharing the platform" />
      <Paper sx={{ p: 2, mb: 2 }}>
        <Stack direction={{ xs: "column", sm: "row" }} spacing={1}>
          <TextField size="small" label="Organization name" value={name} onChange={(e) => { setName(e.target.value); setSlug(e.target.value.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "")); }} />
          <TextField size="small" label="Slug" value={slug} onChange={(e) => setSlug(e.target.value)} />
          <TextField size="small" type="number" label="Quota (GB)" value={quotaGb} onChange={(e) => setQuotaGb(e.target.value)} />
          <Button variant="contained" disabled={!name || !slug} onClick={() => create.mutate()}>Create tenant</Button>
        </Stack>
      </Paper>
      <Paper>
        <Table size="small">
          <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Slug</TableCell><TableCell>Quota</TableCell><TableCell>Created</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
          <TableBody>{(tenants.data ?? []).map((t) => (
            <TableRow key={t.id}><TableCell>{t.name}</TableCell><TableCell>{t.slug}</TableCell>
              <TableCell>{t.storageQuotaBytes ? formatBytes(t.storageQuotaBytes) : "Unlimited"}</TableCell><TableCell>{formatDate(t.createdAt, false)}</TableCell>
              <TableCell><TextField select size="small" value={t.status} onChange={(e) => update.mutate({ id: t.id, status: e.target.value })}>
                {["ACTIVE", "SUSPENDED", "DECOMMISSIONED"].map((s) => <MenuItem key={s} value={s}>{humanize(s)}</MenuItem>)}
              </TextField></TableCell></TableRow>
          ))}</TableBody>
        </Table>
      </Paper>
    </>
  );
}
