import SearchIcon from "@mui/icons-material/Search";
import {
  Box, Button, Checkbox, Chip, Divider, FormControlLabel, Link, MenuItem, Paper, Stack, TextField, ToggleButton,
  ToggleButtonGroup, Typography,
} from "@mui/material";
import { useInfiniteQuery } from "@tanstack/react-query";
import type { SearchRequest, SearchResponse } from "@ecm/api-client";
import { formatBytes, formatDate, humanize } from "@ecm/shared";
import { useEffect, useState } from "react";
import { Link as RouterLink, useSearchParams } from "react-router-dom";
import { api } from "../api/client";
import { useDirectory } from "../components/pickers";
import { EmptyState, ErrorState, FileIcon, Loading, PageHeader, StatusChip } from "../components/common";

type Scope = "all" | "documents" | "content" | "media";

/** Advanced search: full text + metadata filters + facets, security-trimmed on the server. */
export function SearchPage() {
  const [params, setParams] = useSearchParams();
  const [query, setQuery] = useState(params.get("q") ?? "");
  const [scope, setScope] = useState<Scope>("all");
  const [categories, setCategories] = useState<string[]>([]);
  const [tags, setTags] = useState<string[]>([]);
  const [departmentId, setDepartmentId] = useState("");
  const [status, setStatus] = useState("");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [sort, setSort] = useState("relevance");
  const [submitted, setSubmitted] = useState<SearchRequest | null>(null);
  const { departments } = useDirectory();

  const build = (): SearchRequest => ({
    query: query || undefined, scope, categories: categories.length ? categories : undefined, tags: tags.length ? tags : undefined,
    departmentId: departmentId || undefined, statuses: status ? [status] : undefined,
    updatedFrom: from ? new Date(from).toISOString() : undefined, updatedTo: to ? new Date(to + "T23:59:59").toISOString() : undefined,
    sort: query ? sort : sort === "relevance" ? "updated" : sort, limit: 25,
  });
  useEffect(() => {
    setQuery(params.get("q") ?? "");
    setSubmitted({ ...build(), query: params.get("q") || undefined });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [params]);
  useEffect(() => {
    if (submitted) setSubmitted(build());
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [scope, categories, tags, departmentId, status, sort]);

  const results = useInfiniteQuery({
    queryKey: ["search", submitted],
    enabled: !!submitted,
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.POST("/api/v1/search/advanced", { body: { ...submitted!, cursor: pageParam } })).data as SearchResponse,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
  });
  const first = results.data?.pages[0];
  const items = (results.data?.pages ?? []).flatMap((p) => p.items);
  const facets = first?.facets ?? {};

  const toggle = (list: string[], set: (v: string[]) => void, v: string) => set(list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);

  return (
    <>
      <PageHeader title="Search" subtitle={first ? `${first.total ?? items.length} results · ${first.tookMs} ms · ${first.engine}` : "Find documents by name, content, metadata and more"} />
      <Paper component="form" sx={{ p: 2, mb: 2 }} onSubmit={(e) => { e.preventDefault(); setParams(query ? { q: query } : {}); setSubmitted(build()); }}>
        <Stack direction={{ xs: "column", md: "row" }} spacing={1.5}>
          <TextField fullWidth size="small" placeholder='Try: contract "liability cap" -draft' value={query} onChange={(e) => setQuery(e.target.value)} inputProps={{ "aria-label": "Search query" }} />
          <ToggleButtonGroup size="small" exclusive value={scope} onChange={(_, v) => v && setScope(v)}>
            <ToggleButton value="all">All</ToggleButton>
            <ToggleButton value="documents">Metadata</ToggleButton>
            <ToggleButton value="content">Full text</ToggleButton>
            <ToggleButton value="media">Media</ToggleButton>
          </ToggleButtonGroup>
          <Button type="submit" variant="contained" startIcon={<SearchIcon />}>Search</Button>
        </Stack>
      </Paper>
      <Box sx={{ display: "grid", gridTemplateColumns: { xs: "1fr", md: "260px 1fr" }, gap: 2 }}>
        <Paper sx={{ p: 2, alignSelf: "start" }}>
          <Typography variant="subtitle2" gutterBottom>Type</Typography>
          {Object.entries(facets.category ?? {}).map(([c, n]) => (
            <FormControlLabel key={c} sx={{ display: "flex" }} control={<Checkbox size="small" checked={categories.includes(c)} onChange={() => toggle(categories, setCategories, c)} />}
              label={`${humanize(c)} (${n})`} />
          ))}
          <Divider sx={{ my: 1.5 }} />
          <Typography variant="subtitle2" gutterBottom>Tags</Typography>
          <Stack direction="row" flexWrap="wrap" gap={0.5}>
            {Object.entries(facets.tags ?? {}).map(([t, n]) => (
              <Chip key={t} size="small" label={`${t} ${n}`} color={tags.includes(t) ? "primary" : "default"} onClick={() => toggle(tags, setTags, t)} />
            ))}
            {Object.keys(facets.tags ?? {}).length === 0 && <Typography variant="caption" color="text.secondary">—</Typography>}
          </Stack>
          <Divider sx={{ my: 1.5 }} />
          <Stack spacing={1.5}>
            <TextField select size="small" label="Department" value={departmentId} onChange={(e) => setDepartmentId(e.target.value)}>
              <MenuItem value="">Any</MenuItem>
              {departments.map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}
            </TextField>
            <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)}>
              <MenuItem value="">Any</MenuItem>
              {["ACTIVE", "IN_REVIEW", "APPROVED", "REJECTED", "ARCHIVED"].map((s) => <MenuItem key={s} value={s}>{humanize(s)}</MenuItem>)}
            </TextField>
            <TextField size="small" type="date" label="Modified from" InputLabelProps={{ shrink: true }} value={from} onChange={(e) => setFrom(e.target.value)} />
            <TextField size="small" type="date" label="Modified to" InputLabelProps={{ shrink: true }} value={to} onChange={(e) => setTo(e.target.value)} />
            <TextField select size="small" label="Sort by" value={sort} onChange={(e) => setSort(e.target.value)}>
              <MenuItem value="relevance">Relevance</MenuItem>
              <MenuItem value="updated">Last modified</MenuItem>
              <MenuItem value="created">Created</MenuItem>
              <MenuItem value="name">Name</MenuItem>
            </TextField>
            <Button size="small" onClick={() => setSubmitted(build())}>Apply filters</Button>
          </Stack>
        </Paper>
        <Box>
          {results.error ? <ErrorState error={results.error} /> : results.isLoading ? <Loading /> : !submitted ? null : items.length === 0 ? (
            <EmptyState icon={<SearchIcon sx={{ fontSize: 48 }} />} title="No matching documents" description="Results only include documents you have permission to view." />
          ) : (
            <Stack spacing={1}>
              {items.map(({ document: d, snippet }) => (
                <Paper key={d.id} sx={{ p: 1.5 }}>
                  <Stack direction="row" spacing={1.5}>
                    {d.thumbnailUrl ? <Box component="img" src={d.thumbnailUrl} alt="" sx={{ width: 56, height: 56, objectFit: "cover", borderRadius: 1 }} />
                      : <Box sx={{ pt: 0.5 }}><FileIcon category={d.category} mimeType={d.mimeType} /></Box>}
                    <Box sx={{ minWidth: 0, flex: 1 }}>
                      <Stack direction="row" spacing={1} alignItems="center">
                        <Link component={RouterLink} to={`/documents/view/${d.id}`} fontWeight={600} underline="hover" noWrap>{d.name}</Link>
                        <StatusChip status={d.status} />
                      </Stack>
                      {snippet && <Typography variant="body2" color="text.secondary" sx={{ "& mark": { bgcolor: "#fde68a", px: 0.25 } }}
                        dangerouslySetInnerHTML={{ __html: snippet }} />}
                      <Typography variant="caption" color="text.secondary">{d.ownerName} · {formatBytes(d.sizeBytes)} · modified {formatDate(d.updatedAt)}</Typography>
                    </Box>
                  </Stack>
                </Paper>
              ))}
              {results.hasNextPage && <Button onClick={() => results.fetchNextPage()} disabled={results.isFetchingNextPage}>Load more</Button>}
            </Stack>
          )}
        </Box>
      </Box>
    </>
  );
}
