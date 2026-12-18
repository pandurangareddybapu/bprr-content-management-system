import FolderIcon from "@mui/icons-material/Folder";
import {
  Autocomplete, Breadcrumbs, Button, Dialog, DialogActions, DialogContent, DialogTitle, Link, List, ListItemButton,
  ListItemIcon, ListItemText, TextField,
} from "@mui/material";
import { useQuery } from "@tanstack/react-query";
import type { DepartmentView, FolderListing, RoleView, UserView } from "@ecm/api-client";
import { useState } from "react";
import { api } from "../api/client";
import { useMe } from "../auth/session";
import { Loading } from "./common";

export interface Principal {
  type: "USER" | "ROLE" | "DEPARTMENT" | "TENANT";
  id: string;
  label: string;
}

export function useDirectory() {
  const users = useQuery({ queryKey: ["users"], queryFn: async () => (await api.GET("/api/v1/users", {})).data as UserView[] });
  const roles = useQuery({ queryKey: ["roles"], queryFn: async () => (await api.GET("/api/v1/roles")).data as RoleView[] });
  const departments = useQuery({ queryKey: ["departments"],
    queryFn: async () => (await api.GET("/api/v1/departments")).data as DepartmentView[] });
  return { users: users.data ?? [], roles: roles.data ?? [], departments: departments.data ?? [] };
}

/** Picks a user, role, department or the whole tenant as an ACL / workflow principal. */
export function PrincipalPicker({ value, onChange, types = ["USER", "ROLE", "DEPARTMENT", "TENANT"], label = "User, role or department" }: {
  value: Principal | null;
  onChange: (p: Principal | null) => void;
  types?: Principal["type"][];
  label?: string;
}) {
  const me = useMe();
  const { users, roles, departments } = useDirectory();
  const options: Principal[] = [
    ...(types.includes("TENANT") && me.data?.tenantId ? [{ type: "TENANT" as const, id: me.data.tenantId, label: "Everyone in the organization" }] : []),
    ...(types.includes("DEPARTMENT") ? departments.map((d) => ({ type: "DEPARTMENT" as const, id: d.id, label: d.name })) : []),
    ...(types.includes("ROLE") ? roles.map((r) => ({ type: "ROLE" as const, id: r.id, label: r.name })) : []),
    ...(types.includes("USER") ? users.map((u) => ({ type: "USER" as const, id: u.id, label: `${u.displayName} (${u.username})` })) : []),
  ];
  const groupLabel: Record<string, string> = { TENANT: "Organization", DEPARTMENT: "Departments", ROLE: "Roles", USER: "Users" };
  return (
    <Autocomplete
      options={options}
      groupBy={(o) => groupLabel[o.type]}
      getOptionLabel={(o) => o.label}
      isOptionEqualToValue={(a, b) => a.type === b.type && a.id === b.id}
      value={value}
      onChange={(_, v) => onChange(v)}
      renderInput={(params) => <TextField {...params} label={label} size="small" />}
      sx={{ minWidth: 280 }}
    />
  );
}

/** Folder chooser used by move and upload dialogs. Returns null for the top level. */
export function FolderPickerDialog({ open, title, onClose, onPick, excludeId }: {
  open: boolean; title: string; onClose: () => void; onPick: (folderId: string | null, name: string) => void; excludeId?: string;
}) {
  const [current, setCurrent] = useState<{ id: string | null; name: string }>({ id: null, name: "Top level" });
  const listing = useQuery({
    queryKey: ["folder-picker", current.id],
    enabled: open,
    queryFn: async () => (await api.GET("/api/v1/folders/{id}/children", {
      params: { path: { id: current.id ?? "root" }, query: { limit: 1 } },
    })).data as FolderListing,
  });
  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent dividers>
        <Breadcrumbs sx={{ mb: 1 }}>
          <Link component="button" onClick={() => setCurrent({ id: null, name: "Top level" })}>Top level</Link>
          {(listing.data?.path ?? []).map((p) => (
            <Link key={p.id} component="button" onClick={() => setCurrent({ id: p.id, name: p.name })}>{p.name}</Link>
          ))}
        </Breadcrumbs>
        {listing.isLoading ? <Loading /> : (
          <List dense>
            {(listing.data?.folders ?? []).filter((f) => f.id !== excludeId).map((f) => (
              <ListItemButton key={f.id} onClick={() => setCurrent({ id: f.id, name: f.name })}>
                <ListItemIcon><FolderIcon sx={{ color: "#e3a008" }} /></ListItemIcon>
                <ListItemText primary={f.name} />
              </ListItemButton>
            ))}
            {listing.data?.folders.length === 0 && <ListItemText sx={{ px: 2, color: "text.secondary" }} primary="No subfolders" />}
          </List>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={() => onPick(current.id, current.name)}>Select “{current.name}”</Button>
      </DialogActions>
    </Dialog>
  );
}
