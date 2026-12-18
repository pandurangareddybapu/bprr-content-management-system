import DeleteOutline from "@mui/icons-material/DeleteOutline";
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem,
  Select, Stack, Switch, Table, TableBody, TableCell, TableHead, TableRow, Typography,
} from "@mui/material";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { AclEntryInput, AclView } from "@ecm/api-client";
import { humanize } from "@ecm/shared";
import { useEffect, useState } from "react";
import { api } from "../api/client";
import { Loading } from "./common";
import { type Principal, PrincipalPicker } from "./pickers";
import { toast } from "./toast";

interface Entry extends AclEntryInput {
  label: string;
}

/** Edits the direct ACL of a folder or document and shows inherited entries. */
export function AclDialog({ open, onClose, resource, id, name, canManage }: {
  open: boolean; onClose: () => void; resource: "folders" | "documents"; id: string; name: string; canManage: boolean;
}) {
  const qc = useQueryClient();
  const acl = useQuery({
    queryKey: ["acl", resource, id],
    enabled: open,
    queryFn: async () => (resource === "folders"
      ? await api.GET("/api/v1/folders/{id}/acl", { params: { path: { id } } })
      : await api.GET("/api/v1/documents/{id}/acl", { params: { path: { id } } })).data as AclView,
  });
  const [entries, setEntries] = useState<Entry[]>([]);
  const [inherit, setInherit] = useState(true);
  const [principal, setPrincipal] = useState<Principal | null>(null);
  const [permission, setPermission] = useState("READ");

  useEffect(() => {
    if (acl.data) {
      setInherit(acl.data.inheritAcl);
      setEntries(acl.data.entries.filter((e) => !e.inherited).map((e) => ({
        principalType: e.principalType, principalId: e.principalId, permission: e.permission, label: e.principalName,
      })));
    }
  }, [acl.data]);

  const save = useMutation({
    mutationFn: async () => {
      const body = { inheritAcl: inherit, entries: entries.map(({ principalType, principalId, permission: p }) => ({ principalType, principalId, permission: p })) };
      return resource === "folders"
        ? api.PUT("/api/v1/folders/{id}/acl", { params: { path: { id } }, body })
        : api.PUT("/api/v1/documents/{id}/acl", { params: { path: { id } }, body });
    },
    onSuccess: () => {
      toast.success("Permissions updated");
      qc.invalidateQueries({ queryKey: ["acl", resource, id] });
      qc.invalidateQueries({ queryKey: [resource === "folders" ? "folder" : "document"] });
      onClose();
    },
    onError: toast.error,
  });

  const inherited = (acl.data?.entries ?? []).filter((e) => e.inherited);

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Permissions · {name}</DialogTitle>
      <DialogContent dividers>
        {acl.isLoading ? <Loading /> : (
          <Stack spacing={2}>
            <Alert severity="info" variant="outlined">
              READ allows viewing and downloading; WRITE adds editing and new versions; MANAGE adds sharing, deletion and
              permission changes. Owners and tenant administrators always have MANAGE.
            </Alert>
            <FormControlLabel control={<Switch checked={inherit} disabled={!canManage} onChange={(e) => setInherit(e.target.checked)} />}
              label="Inherit permissions from parent folders" />
            <Table size="small">
              <TableHead><TableRow><TableCell>Principal</TableCell><TableCell>Type</TableCell><TableCell>Permission</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {entries.map((e, i) => (
                  <TableRow key={e.principalType + e.principalId}>
                    <TableCell>{e.label}</TableCell>
                    <TableCell><Chip size="small" label={humanize(e.principalType)} /></TableCell>
                    <TableCell>
                      <Select size="small" value={e.permission} disabled={!canManage}
                        onChange={(ev) => setEntries(entries.map((x, j) => (j === i ? { ...x, permission: ev.target.value } : x)))}>
                        {["READ", "WRITE", "MANAGE"].map((p) => <MenuItem key={p} value={p}>{p}</MenuItem>)}
                      </Select>
                    </TableCell>
                    <TableCell align="right">
                      {canManage && <IconButton aria-label="Remove" onClick={() => setEntries(entries.filter((_, j) => j !== i))}><DeleteOutline /></IconButton>}
                    </TableCell>
                  </TableRow>
                ))}
                {inherit && inherited.map((e) => (
                  <TableRow key={e.id} sx={{ opacity: 0.7 }}>
                    <TableCell>{e.principalName}</TableCell>
                    <TableCell><Chip size="small" label={humanize(e.principalType)} /></TableCell>
                    <TableCell>{e.permission}</TableCell>
                    <TableCell align="right"><Typography variant="caption">inherited from {e.sourceName}</Typography></TableCell>
                  </TableRow>
                ))}
                {entries.length === 0 && (!inherit || inherited.length === 0) && (
                  <TableRow><TableCell colSpan={4}><Typography variant="body2" color="text.secondary">Only the owner and administrators have access.</Typography></TableCell></TableRow>
                )}
              </TableBody>
            </Table>
            {canManage && (
              <Box sx={{ display: "flex", gap: 1, flexWrap: "wrap", alignItems: "center" }}>
                <PrincipalPicker value={principal} onChange={setPrincipal} />
                <Select size="small" value={permission} onChange={(e) => setPermission(e.target.value)}>
                  {["READ", "WRITE", "MANAGE"].map((p) => <MenuItem key={p} value={p}>{p}</MenuItem>)}
                </Select>
                <Button variant="outlined" disabled={!principal || entries.some((e) => e.principalId === principal?.id)}
                  onClick={() => {
                    if (!principal) return;
                    setEntries([...entries, { principalType: principal.type, principalId: principal.id, permission, label: principal.label }]);
                    setPrincipal(null);
                  }}>Add</Button>
              </Box>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {canManage && <Button variant="contained" onClick={() => save.mutate()} disabled={save.isPending}>Save</Button>}
      </DialogActions>
    </Dialog>
  );
}
