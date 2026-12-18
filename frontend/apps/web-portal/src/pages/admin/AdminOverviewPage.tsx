import { Grid, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from "@mui/material";
import { useQuery } from "@tanstack/react-query";
import { formatBytes, humanize } from "@ecm/shared";
import type { ReactNode } from "react";
import { api } from "../../api/client";
import { BarList, DailyColumns } from "../../components/charts";
import { ErrorState, Loading, PageHeader, StatusChip } from "../../components/common";

type Row = Record<string, unknown>;
interface Stats {
  documents: { live: number; trashed: number; purged: number; on_hold: number; retained: number; bytes: number };
  storageByArea: Row[];
  byCategory: Row[];
  byDepartment: Row[];
  byStatus: Row[];
  processing: Row[];
  approvalBacklog: number;
  uploadsPerDay: Row[];
  activeUsers30d: number;
  deniedAccess7d: number;
  outboxBacklog: number;
}

export function AdminOverviewPage() {
  const q = useQuery({ queryKey: ["admin-stats"], refetchInterval: 30_000,
    queryFn: async () => (await api.GET("/api/v1/admin/stats")).data as unknown as Stats });
  if (q.isLoading) return <Loading />;
  if (q.error || !q.data) return <ErrorState error={q.error} />;
  const s = q.data;
  return (
    <>
      <PageHeader title="Administration overview" subtitle="Usage, governance and processing health for this organization" />
      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Kpi label="Live documents" value={s.documents.live.toLocaleString()} hint={formatBytes(s.documents.bytes)} />
        <Kpi label="Active users (30 d)" value={s.activeUsers30d.toLocaleString()} />
        <Kpi label="Approval backlog" value={s.approvalBacklog.toLocaleString()} />
        <Kpi label="Under legal hold" value={s.documents.on_hold.toLocaleString()} hint={`${s.documents.retained} retained`} />
        <Kpi label="Denied access (7 d)" value={s.deniedAccess7d.toLocaleString()} />
        <Kpi label="Event backlog" value={s.outboxBacklog.toLocaleString()} hint="unpublished outbox events" />
      </Grid>
      <Grid container spacing={2}>
        <Panel title="Storage by department" size={6}>
          <BarList label="Storage by department" format={formatBytes}
            data={s.byDepartment.map((r) => ({ label: String(r.department), value: Number(r.bytes), hint: `${r.documents} documents` }))} />
        </Panel>
        <Panel title="Documents by type" size={6}>
          <BarList label="Documents by type"
            data={s.byCategory.map((r) => ({ label: humanize(String(r.category)), value: Number(r.documents), hint: formatBytes(Number(r.bytes)) }))} />
        </Panel>
        <Panel title="Uploads per day (30 days)" size={6}>
          <DailyColumns label="Versions uploaded per day" data={s.uploadsPerDay.map((r) => ({ day: String(r.day), value: Number(r.versions) }))} />
        </Panel>
        <Panel title="Documents by lifecycle status" size={6}>
          <BarList label="Documents by status" data={s.byStatus.map((r) => ({ label: humanize(String(r.status)), value: Number(r.documents) }))} />
        </Panel>
        <Panel title="Processing jobs" size={6}>
          <Table size="small">
            <TableHead><TableRow><TableCell>Job</TableCell><TableCell>Status</TableCell><TableCell align="right">Jobs</TableCell></TableRow></TableHead>
            <TableBody>
              {s.processing.map((r, i) => (
                <TableRow key={i}><TableCell>{humanize(String(r.job_type))}</TableCell><TableCell><StatusChip status={String(r.status)} /></TableCell>
                  <TableCell align="right">{Number(r.jobs).toLocaleString()}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        </Panel>
        <Panel title="Object storage areas" size={6}>
          <Table size="small">
            <TableHead><TableRow><TableCell>Bucket</TableCell><TableCell>State</TableCell><TableCell align="right">Objects</TableCell><TableCell align="right">Size</TableCell></TableRow></TableHead>
            <TableBody>
              {s.storageByArea.map((r, i) => (
                <TableRow key={i}><TableCell>{String(r.bucket)}</TableCell><TableCell><StatusChip status={String(r.state)} /></TableCell>
                  <TableCell align="right">{Number(r.objects).toLocaleString()}</TableCell><TableCell align="right">{formatBytes(Number(r.bytes))}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        </Panel>
      </Grid>
    </>
  );
}

function Kpi({ label, value, hint }: { label: string; value: string; hint?: string }) {
  return (
    <Grid size={{ xs: 6, md: 4, lg: 2 }}>
      <Paper sx={{ p: 2, height: "100%" }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant="h5" sx={{ fontVariantNumeric: "tabular-nums" }}>{value}</Typography>
        {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
      </Paper>
    </Grid>
  );
}

function Panel({ title, size, children }: { title: string; size: number; children: ReactNode }) {
  return (
    <Grid size={{ xs: 12, lg: size }}>
      <Paper sx={{ p: 2, height: "100%" }}>
        <Stack spacing={1.5}>
          <Typography variant="subtitle1" fontWeight={600}>{title}</Typography>
          {children}
        </Stack>
      </Paper>
    </Grid>
  );
}
