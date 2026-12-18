import PlayCircleOutline from "@mui/icons-material/PlayCircleOutline";
import { Box, Card, CardActionArea, CardContent, CardMedia, Grid, Stack, ToggleButton, ToggleButtonGroup, Typography } from "@mui/material";
import { useInfiniteQuery } from "@tanstack/react-query";
import type { DocumentSummary } from "@ecm/api-client";
import { formatBytes, timeAgo } from "@ecm/shared";
import { useEffect, useRef, useState } from "react";
import { Link as RouterLink } from "react-router-dom";
import { api } from "../api/client";
import { EmptyState, FileIcon, Loading, PageHeader } from "../components/common";

/** Image, audio and video library with lazy thumbnails and infinite scrolling. */
export function MediaLibraryPage() {
  const [category, setCategory] = useState<string>("");
  const q = useInfiniteQuery({
    queryKey: ["documents", "media", category],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/documents", {
      params: { query: { view: "media", category: category || undefined, cursor: pageParam, limit: 60 } },
    })).data!,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
  });
  const items = (q.data?.pages ?? []).flatMap((p) => p.items ?? []) as DocumentSummary[];
  const sentinel = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = sentinel.current;
    if (!el) return;
    const obs = new IntersectionObserver((e) => e[0].isIntersecting && q.hasNextPage && !q.isFetchingNextPage && q.fetchNextPage());
    obs.observe(el);
    return () => obs.disconnect();
  }, [q]);

  return (
    <>
      <PageHeader title="Media library" subtitle="Images, audio and video across folders you can access" actions={
        <ToggleButtonGroup size="small" exclusive value={category} onChange={(_, v) => setCategory(v ?? "")}>
          <ToggleButton value="">All</ToggleButton>
          <ToggleButton value="IMAGE">Images</ToggleButton>
          <ToggleButton value="VIDEO">Video</ToggleButton>
          <ToggleButton value="AUDIO">Audio</ToggleButton>
        </ToggleButtonGroup>
      } />
      {q.isLoading ? <Loading /> : items.length === 0 ? <EmptyState title="No media yet" description="Upload images, audio or video to see them here." /> : (
        <Grid container spacing={2}>
          {items.map((d) => (
            <Grid key={d.id} size={{ xs: 6, sm: 4, md: 3, xl: 2 }}>
              <Card>
                <CardActionArea component={RouterLink} to={`/documents/view/${d.id}`}>
                  {d.thumbnailUrl ? (
                    <Box sx={{ position: "relative" }}>
                      <CardMedia component="img" image={d.thumbnailUrl} loading="lazy" alt="" sx={{ height: 150, objectFit: "cover" }} />
                      {d.category === "VIDEO" && <PlayCircleOutline sx={{ position: "absolute", inset: 0, m: "auto", fontSize: 48, color: "white", opacity: 0.85 }} />}
                    </Box>
                  ) : (
                    <Stack sx={{ height: 150, bgcolor: "grey.100" }} alignItems="center" justifyContent="center">
                      <FileIcon category={d.category} size="large" />
                    </Stack>
                  )}
                  <CardContent sx={{ py: 1 }}>
                    <Typography variant="body2" noWrap fontWeight={500} title={d.name}>{d.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{formatBytes(d.sizeBytes)} · {timeAgo(d.updatedAt)}</Typography>
                  </CardContent>
                </CardActionArea>
              </Card>
            </Grid>
          ))}
        </Grid>
      )}
      <div ref={sentinel} style={{ height: 1 }} />
    </>
  );
}
