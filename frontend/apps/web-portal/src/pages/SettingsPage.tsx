import { Chip, Paper, Stack, Table, TableBody, TableCell, TableRow, Typography } from "@mui/material";
import { humanize } from "@ecm/shared";
import { useMe } from "../auth/session";
import { useDirectory } from "../components/pickers";
import { PageHeader } from "../components/common";

/** Shows the signed-in user's tenant, department, roles and effective permissions. */
export function SettingsPage() {
  const me = useMe();
  const { roles, departments } = useDirectory();
  const d = me.data;
  if (!d) return null;
  return (
    <>
      <PageHeader title="My access" subtitle="What you can do in the current organization" />
      <Paper sx={{ p: 2, maxWidth: 760 }}>
        <Table size="small">
          <TableBody>
            <TableRow><TableCell>Name</TableCell><TableCell>{d.displayName} ({d.username})</TableCell></TableRow>
            <TableRow><TableCell>E-mail</TableCell><TableCell>{d.email ?? "—"}</TableCell></TableRow>
            <TableRow><TableCell>Organization</TableCell><TableCell>{d.tenants.find((t) => t.tenantId === d.tenantId)?.tenantName ?? "—"}</TableCell></TableRow>
            <TableRow><TableCell>Department</TableCell><TableCell>{departments.find((x) => x.id === d.departmentId)?.name ?? "—"}</TableCell></TableRow>
            <TableRow><TableCell>Roles</TableCell><TableCell>
              <Stack direction="row" gap={0.5} flexWrap="wrap">{(d.roleIds ?? []).map((r) => <Chip key={r} size="small" label={roles.find((x) => x.id === r)?.name ?? r} />)}</Stack>
            </TableCell></TableRow>
            <TableRow><TableCell>Permissions</TableCell><TableCell>
              <Stack direction="row" gap={0.5} flexWrap="wrap">{(d.permissions ?? []).map((p) => <Chip key={p} size="small" color="primary" variant="outlined" label={humanize(p)} />)}</Stack>
              {(d.permissions ?? []).length === 0 && <Typography variant="body2" color="text.secondary">Document access is granted per folder and document.</Typography>}
            </TableCell></TableRow>
            {d.platformAdmin && <TableRow><TableCell>Platform</TableCell><TableCell><Chip size="small" color="secondary" label="Platform administrator" /></TableCell></TableRow>}
          </TableBody>
        </Table>
      </Paper>
    </>
  );
}
