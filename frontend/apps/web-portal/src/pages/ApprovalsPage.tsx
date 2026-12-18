import CheckCircleOutline from "@mui/icons-material/CheckCircleOutline";
import HighlightOff from "@mui/icons-material/HighlightOff";
import {
  Button, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Link, Paper, Stack, Switch, Table,
  TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from "@mui/material";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { TaskView } from "@ecm/api-client";
import { formatDate, timeAgo } from "@ecm/shared";
import { useState } from "react";
import { Link as RouterLink } from "react-router-dom";
import { api } from "../api/client";
import { EmptyState, Loading, PageHeader, StatusChip } from "../components/common";
import { toast } from "../components/toast";

export function ApprovalsPage() {
  const qc = useQueryClient();
  const [history, setHistory] = useState(false);
  const [decision, setDecision] = useState<{ task: TaskView; approve: boolean } | null>(null);
  const [comment, setComment] = useState("");
  const inbox = useQuery({ queryKey: ["inbox", history],
    queryFn: async () => (await api.GET("/api/v1/workflow-tasks/inbox", { params: { query: { includeClosed: history } } })).data as TaskView[] });
  const decide = useMutation({
    mutationFn: async () => decision!.approve
      ? api.POST("/api/v1/workflow-tasks/{id}/approve", { params: { path: { id: decision!.task.id } }, body: { comment } })
      : api.POST("/api/v1/workflow-tasks/{id}/reject", { params: { path: { id: decision!.task.id } }, body: { comment } }),
    onSuccess: () => {
      toast.success(decision!.approve ? "Approved" : "Rejected");
      setDecision(null);
      setComment("");
      qc.invalidateQueries({ queryKey: ["inbox"] });
      qc.invalidateQueries({ queryKey: ["dashboard"] });
    },
    onError: toast.error,
  });
  return (
    <>
      <PageHeader title="Approvals" subtitle="Review tasks assigned to you, your roles or your department"
        actions={<FormControlLabel control={<Switch checked={history} onChange={(e) => setHistory(e.target.checked)} />} label="Include my decisions" />} />
      {inbox.isLoading ? <Loading /> : (inbox.data ?? []).length === 0 ? (
        <EmptyState icon={<CheckCircleOutline sx={{ fontSize: 48 }} />} title="You're all caught up" />
      ) : (
        <Paper>
          <Table>
            <TableHead><TableRow>
              <TableCell>Document</TableCell><TableCell>Workflow · step</TableCell><TableCell>Submitted by</TableCell>
              <TableCell>Due</TableCell><TableCell>Status</TableCell><TableCell align="right">Decision</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {(inbox.data ?? []).map((t) => (
                <TableRow key={t.id} hover>
                  <TableCell><Link component={RouterLink} to={`/documents/view/${t.documentId}`} fontWeight={500}>{t.documentName}</Link></TableCell>
                  <TableCell>{t.workflowName}<Typography variant="body2" color="text.secondary">{t.stepName} · {t.assigneeName}</Typography></TableCell>
                  <TableCell>{t.startedByName}<Typography variant="body2" color="text.secondary">{timeAgo(t.createdAt)}</Typography></TableCell>
                  <TableCell>{t.dueAt ? formatDate(t.dueAt, false) : "—"}</TableCell>
                  <TableCell><StatusChip status={t.status} /></TableCell>
                  <TableCell align="right">
                    {t.status === "PENDING" ? (
                      <Stack direction="row" spacing={1} justifyContent="flex-end">
                        <Button size="small" variant="contained" color="success" startIcon={<CheckCircleOutline />} onClick={() => setDecision({ task: t, approve: true })}>Approve</Button>
                        <Button size="small" variant="outlined" color="error" startIcon={<HighlightOff />} onClick={() => setDecision({ task: t, approve: false })}>Reject</Button>
                      </Stack>
                    ) : <Typography variant="body2" color="text.secondary">{t.comment}</Typography>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Paper>
      )}
      <Dialog open={!!decision} onClose={() => setDecision(null)} fullWidth maxWidth="sm">
        <DialogTitle>{decision?.approve ? "Approve" : "Reject"} “{decision?.task.documentName}”</DialogTitle>
        <DialogContent>
          <TextField fullWidth multiline minRows={3} sx={{ mt: 1 }} label={decision?.approve ? "Comment (optional)" : "Reason (required)"}
            value={comment} onChange={(e) => setComment(e.target.value)} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setDecision(null)}>Cancel</Button>
          <Button variant="contained" color={decision?.approve ? "success" : "error"} disabled={decide.isPending || (!decision?.approve && !comment.trim())}
            onClick={() => decide.mutate()}>{decision?.approve ? "Approve" : "Reject"}</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}
