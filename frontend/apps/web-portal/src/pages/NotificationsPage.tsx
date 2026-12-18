import DoneAll from "@mui/icons-material/DoneAll";
import { Box, Button, Divider, List, ListItemButton, ListItemText, Paper, Popover, Stack, Typography } from "@mui/material";
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { NotificationView } from "@ecm/api-client";
import { timeAgo } from "@ecm/shared";
import { useNavigate } from "react-router-dom";
import { api } from "../api/client";
import { EmptyState, Loading, PageHeader } from "../components/common";

function useMarkRead() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id?: string) => id
      ? api.POST("/api/v1/notifications/{id}/read", { params: { path: { id } } })
      : api.POST("/api/v1/notifications/read-all"),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["notifications"] }),
  });
}

function NotificationItem({ n, onOpen }: { n: NotificationView; onOpen: (n: NotificationView) => void }) {
  return (
    <ListItemButton onClick={() => onOpen(n)} sx={{ bgcolor: n.readAt ? undefined : "rgba(31,75,153,0.05)", alignItems: "flex-start" }}>
      <ListItemText
        primary={<Stack direction="row" justifyContent="space-between" spacing={1}>
          <Typography variant="body2" fontWeight={n.readAt ? 400 : 600}>{n.title}</Typography>
          <Typography variant="caption" color="text.secondary" noWrap>{timeAgo(n.createdAt)}</Typography>
        </Stack>}
        secondary={n.body} />
    </ListItemButton>
  );
}

export function NotificationsPopover({ anchor, onClose }: { anchor: HTMLElement | null; onClose: () => void }) {
  const navigate = useNavigate();
  const mark = useMarkRead();
  const list = useQuery({
    queryKey: ["notifications", "latest"],
    enabled: !!anchor,
    queryFn: async () => (await api.GET("/api/v1/notifications", { params: { query: { limit: 8 } } })).data!.items as NotificationView[],
  });
  const open = (n: NotificationView) => {
    if (!n.readAt) mark.mutate(n.id);
    onClose();
    if (n.link) navigate(n.link.startsWith("/documents/") ? n.link.replace("/documents/", "/documents/view/") : n.link);
  };
  return (
    <Popover open={!!anchor} anchorEl={anchor} onClose={onClose} anchorOrigin={{ vertical: "bottom", horizontal: "right" }}
      transformOrigin={{ vertical: "top", horizontal: "right" }}>
      <Box sx={{ width: 380 }}>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ px: 2, py: 1 }}>
          <Typography fontWeight={600}>Notifications</Typography>
          <Button size="small" startIcon={<DoneAll />} onClick={() => mark.mutate(undefined)}>Mark all read</Button>
        </Stack>
        <Divider />
        {list.isLoading ? <Loading /> : (
          <List dense disablePadding sx={{ maxHeight: 420, overflow: "auto" }}>
            {(list.data ?? []).map((n) => <NotificationItem key={n.id} n={n} onOpen={open} />)}
            {list.data?.length === 0 && <Typography sx={{ p: 2 }} color="text.secondary">No notifications</Typography>}
          </List>
        )}
        <Divider />
        <Button fullWidth onClick={() => { onClose(); navigate("/notifications"); }}>View all</Button>
      </Box>
    </Popover>
  );
}

export function NotificationsPage() {
  const navigate = useNavigate();
  const mark = useMarkRead();
  const q = useInfiniteQuery({
    queryKey: ["notifications", "all"],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/notifications", { params: { query: { cursor: pageParam, limit: 50 } } })).data!,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
  });
  const items = (q.data?.pages ?? []).flatMap((p) => p.items ?? []) as NotificationView[];
  return (
    <>
      <PageHeader title="Notifications" actions={<Button startIcon={<DoneAll />} onClick={() => mark.mutate(undefined)}>Mark all read</Button>} />
      {q.isLoading ? <Loading /> : items.length === 0 ? <EmptyState title="No notifications" /> : (
        <Paper>
          <List disablePadding>
            {items.map((n) => <NotificationItem key={n.id} n={n} onOpen={(x) => {
              if (!x.readAt) mark.mutate(x.id);
              if (x.link) navigate(x.link.startsWith("/documents/") ? x.link.replace("/documents/", "/documents/view/") : x.link);
            }} />)}
          </List>
          {q.hasNextPage && <Button fullWidth onClick={() => q.fetchNextPage()}>Load more</Button>}
        </Paper>
      )}
    </>
  );
}
