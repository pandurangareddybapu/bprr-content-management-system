import AssignmentTurnedInOutlined from "@mui/icons-material/AssignmentTurnedInOutlined";
import DescriptionOutlined from "@mui/icons-material/DescriptionOutlined";
import NotificationsOutlined from "@mui/icons-material/NotificationsOutlined";
import ShareOutlined from "@mui/icons-material/ShareOutlined";
import { Box, Card, CardActionArea, CardContent, Grid, LinearProgress, Link, List, ListItem, ListItemIcon, ListItemText, Paper, Stack, Typography } from "@mui/material";
import { useQuery } from "@tanstack/react-query";
import type { DocumentSummary } from "@ecm/api-client";
import { formatBytes, humanize, timeAgo } from "@ecm/shared";
import type { ReactNode } from "react";
import { Link as RouterLink } from "react-router-dom";
import { api } from "../api/client";
import { useMe } from "../auth/session";
import { FileIcon, Loading, PageHeader } from "../components/common";

interface Dashboard {
  myDocuments: number;
  myStorageBytes: number;
  sharedWithMe: number;
  unreadNotifications: number;
  pendingApprovals: number;
  myActivity: { occurred_at: string; action: string; document_id?: string; document_name?: string }[];
  tenantUsage: { name: string; quota?: number; used: number };
}

export function DashboardPage() {
  const me = useMe();
  const dash = useQuery({ queryKey: ["dashboard"], queryFn: async () => (await api.GET("/api/v1/dashboard")).data as unknown as Dashboard });
  const recent = useQuery({
    queryKey: ["documents", "recent", "dashboard"],
    queryFn: async () => (await api.GET("/api/v1/documents", { params: { query: { view: "recent", limit: 8 } } })).data!.items as DocumentSummary[],
  });
  if (dash.isLoading) return <Loading />;
  const d = dash.data;
  const usage = d?.tenantUsage;
  return (
    <>
      <PageHeader title={`Welcome, ${me.data?.displayName?.split(" ")[0] ?? ""}`} subtitle={usage?.name} />
      <Grid container spacing={2} sx={{ mb: 3 }}>
        <Stat icon={<DescriptionOutlined color="primary" />} label="My documents" value={d?.myDocuments ?? 0}
          hint={formatBytes(d?.myStorageBytes)} to="/documents/mine" />
        <Stat icon={<ShareOutlined color="primary" />} label="Shared with me" value={d?.sharedWithMe ?? 0} to="/documents/shared" />
        <Stat icon={<AssignmentTurnedInOutlined color="primary" />} label="Pending approvals" value={d?.pendingApprovals ?? 0} to="/approvals" />
        <Stat icon={<NotificationsOutlined color="primary" />} label="Unread notifications" value={d?.unreadNotifications ?? 0} to="/notifications" />
      </Grid>
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, lg: 7 }}>
          <Paper sx={{ p: 2 }}>
            <Typography variant="subtitle1" fontWeight={600} gutterBottom>Recently updated</Typography>
            {recent.isLoading ? <Loading /> : (
              <List dense>
                {(recent.data ?? []).map((doc) => (
                  <ListItem key={doc.id} disableGutters secondaryAction={<Typography variant="caption" color="text.secondary">{timeAgo(doc.updatedAt)}</Typography>}>
                    <ListItemIcon sx={{ minWidth: 36 }}><FileIcon category={doc.category} mimeType={doc.mimeType} /></ListItemIcon>
                    <ListItemText
                      primary={<Link component={RouterLink} to={`/documents/view/${doc.id}`} underline="hover">{doc.name}</Link>}
                      secondary={`${doc.ownerName} · ${formatBytes(doc.sizeBytes)}`} />
                  </ListItem>
                ))}
                {recent.data?.length === 0 && <Typography color="text.secondary">No documents yet — upload one from Folders.</Typography>}
              </List>
            )}
          </Paper>
        </Grid>
        <Grid size={{ xs: 12, lg: 5 }}>
          <Stack spacing={2}>
            {usage && (
              <Paper sx={{ p: 2 }}>
                <Typography variant="subtitle1" fontWeight={600}>Organization storage</Typography>
                <Typography variant="h6" sx={{ mt: 1 }}>{formatBytes(usage.used)}
                  <Typography component="span" color="text.secondary" variant="body2"> of {usage.quota ? formatBytes(usage.quota) : "unlimited"}</Typography>
                </Typography>
                {usage.quota ? <LinearProgress variant="determinate" value={Math.min(100, (usage.used / usage.quota) * 100)} sx={{ mt: 1, height: 8, borderRadius: 4 }} /> : null}
              </Paper>
            )}
            <Paper sx={{ p: 2 }}>
              <Typography variant="subtitle1" fontWeight={600} gutterBottom>My recent activity</Typography>
              <List dense>
                {(d?.myActivity ?? []).map((a, i) => (
                  <ListItem key={i} disableGutters>
                    <ListItemText primary={humanize(a.action)}
                      secondary={<>{a.document_name ? (
                        <Link component={RouterLink} to={`/documents/view/${a.document_id}`}>{a.document_name}</Link>
                      ) : null} {timeAgo(a.occurred_at)}</>} />
                  </ListItem>
                ))}
                {(d?.myActivity ?? []).length === 0 && <Typography variant="body2" color="text.secondary">No activity in the last 30 days.</Typography>}
              </List>
            </Paper>
          </Stack>
        </Grid>
      </Grid>
    </>
  );
}

function Stat({ icon, label, value, hint, to }: { icon: ReactNode; label: string; value: number; hint?: string; to: string }) {
  return (
    <Grid size={{ xs: 6, md: 3 }}>
      <Card>
        <CardActionArea component={RouterLink} to={to}>
          <CardContent>
            <Stack direction="row" spacing={1.5} alignItems="center">
              <Box sx={{ p: 1, bgcolor: "rgba(31,75,153,0.08)", borderRadius: 2, display: "flex" }}>{icon}</Box>
              <Box>
                <Typography variant="h5">{value.toLocaleString()}</Typography>
                <Typography variant="body2" color="text.secondary">{label}{hint ? ` · ${hint}` : ""}</Typography>
              </Box>
            </Stack>
          </CardContent>
        </CardActionArea>
      </Card>
    </Grid>
  );
}
