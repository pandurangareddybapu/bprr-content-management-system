import { Box, Stack, Tooltip, Typography } from "@mui/material";

/**
 * Minimal single-series charts: one hue (magnitude, not identity), thin marks with
 * rounded data ends, values in text ink, hover tooltips, and the numbers always
 * printed so the chart doubles as its own table view.
 */
export function BarList({ data, format = (v) => v.toLocaleString(), label }: {
  data: { label: string; value: number; hint?: string }[];
  format?: (v: number) => string;
  label: string;
}) {
  const max = Math.max(1, ...data.map((d) => d.value));
  if (data.length === 0) return <Typography variant="body2" color="text.secondary">No data</Typography>;
  return (
    <Stack spacing={1} role="list" aria-label={label}>
      {data.map((d) => (
        <Tooltip key={d.label} title={`${d.label}: ${format(d.value)}${d.hint ? ` · ${d.hint}` : ""}`} placement="top" arrow>
          <Box role="listitem" sx={{ display: "grid", gridTemplateColumns: "minmax(90px, 160px) 1fr auto", gap: 1.5, alignItems: "center", py: 0.25 }}>
            <Typography variant="body2" noWrap title={d.label}>{d.label}</Typography>
            <Box sx={{ height: 10, bgcolor: "grey.100", borderRadius: "0 4px 4px 0" }}>
              <Box sx={{ height: "100%", width: `${Math.max(1, (d.value / max) * 100)}%`, bgcolor: "primary.main", borderRadius: "0 4px 4px 0" }} />
            </Box>
            <Typography variant="body2" color="text.secondary" sx={{ minWidth: 64, textAlign: "right", fontVariantNumeric: "tabular-nums" }}>
              {format(d.value)}
            </Typography>
          </Box>
        </Tooltip>
      ))}
    </Stack>
  );
}

/** Daily column chart (one series, shared baseline). */
export function DailyColumns({ data, format = (v) => v.toLocaleString(), label }: {
  data: { day: string; value: number }[];
  format?: (v: number) => string;
  label: string;
}) {
  const max = Math.max(1, ...data.map((d) => d.value));
  if (data.length === 0) return <Typography variant="body2" color="text.secondary">No uploads in the last 30 days</Typography>;
  return (
    <Box>
      <Box role="img" aria-label={label} sx={{ display: "flex", alignItems: "flex-end", justifyContent: "flex-end", gap: "2px", height: 120, borderBottom: 1, borderColor: "divider" }}>
        {data.map((d) => (
          <Tooltip key={d.day} title={`${d.day}: ${format(d.value)}`} arrow>
            <Box sx={{ flex: 1, maxWidth: 28, height: "100%", display: "flex", alignItems: "flex-end", cursor: "default" }}>
              <Box sx={{ width: "100%", height: `${Math.max(2, (d.value / max) * 100)}%`, bgcolor: "primary.main", borderRadius: "4px 4px 0 0" }} />
            </Box>
          </Tooltip>
        ))}
      </Box>
      <Stack direction="row" justifyContent="space-between" sx={{ mt: 0.5 }}>
        <Typography variant="caption" color="text.secondary">{data[0].day}</Typography>
        <Typography variant="caption" color="text.secondary">peak {format(max)}</Typography>
        <Typography variant="caption" color="text.secondary">{data[data.length - 1].day}</Typography>
      </Stack>
    </Box>
  );
}
