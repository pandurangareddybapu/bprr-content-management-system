import AccountTreeOutlined from "@mui/icons-material/AccountTreeOutlined";
import AdminPanelSettingsOutlined from "@mui/icons-material/AdminPanelSettingsOutlined";
import ApartmentOutlined from "@mui/icons-material/ApartmentOutlined";
import AssignmentTurnedInOutlined from "@mui/icons-material/AssignmentTurnedInOutlined";
import CloudUploadOutlined from "@mui/icons-material/CloudUploadOutlined";
import DashboardOutlined from "@mui/icons-material/DashboardOutlined";
import DeleteOutline from "@mui/icons-material/DeleteOutline";
import DescriptionOutlined from "@mui/icons-material/DescriptionOutlined";
import FolderOpenOutlined from "@mui/icons-material/FolderOpenOutlined";
import GavelOutlined from "@mui/icons-material/GavelOutlined";
import GroupOutlined from "@mui/icons-material/GroupOutlined";
import HistoryOutlined from "@mui/icons-material/HistoryOutlined";
import Logout from "@mui/icons-material/Logout";
import ManageSearchOutlined from "@mui/icons-material/ManageSearchOutlined";
import MenuIcon from "@mui/icons-material/Menu";
import NotificationsOutlined from "@mui/icons-material/NotificationsOutlined";
import PeopleAltOutlined from "@mui/icons-material/PeopleAltOutlined";
import PermMediaOutlined from "@mui/icons-material/PermMediaOutlined";
import PolicyOutlined from "@mui/icons-material/PolicyOutlined";
import QueryStatsOutlined from "@mui/icons-material/QueryStatsOutlined";
import RouteOutlined from "@mui/icons-material/RouteOutlined";
import SearchIcon from "@mui/icons-material/Search";
import SecurityOutlined from "@mui/icons-material/SecurityOutlined";
import SettingsSuggestOutlined from "@mui/icons-material/SettingsSuggestOutlined";
import ShareOutlined from "@mui/icons-material/ShareOutlined";
import StorageOutlined from "@mui/icons-material/StorageOutlined";
import TuneOutlined from "@mui/icons-material/TuneOutlined";
import {
  AppBar, Avatar, Badge, Box, Divider, Drawer, IconButton, InputAdornment, List, ListItemButton, ListItemIcon,
  ListItemText, ListSubheader, Menu, MenuItem, Select, TextField, Toolbar, Tooltip, Typography, useMediaQuery,
} from "@mui/material";
import { useTheme } from "@mui/material/styles";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { hasTenantPermission } from "@ecm/shared";
import { type ReactNode, useState } from "react";
import { NavLink, Outlet, useLocation, useNavigate } from "react-router-dom";
import { api } from "../api/client";
import { useAuth } from "../auth/authStore";
import { useMe } from "../auth/session";
import { NotificationsPopover } from "../pages/NotificationsPage";
import { useUploads } from "../uploads/uploadStore";

const DRAWER = 248;

interface NavItem {
  to: string;
  label: string;
  icon: ReactNode;
  permission?: string[];
  badge?: number;
}

export function AppLayout() {
  const theme = useTheme();
  const mobile = useMediaQuery(theme.breakpoints.down("md"));
  const [open, setOpen] = useState(false);
  const me = useMe();
  const perms = (me.data?.permissions ?? []) as string[];
  const can = (codes?: string[]) => !codes || codes.some((c) => hasTenantPermission(perms, c));
  const activeUploads = useUploads((s) => s.tasks.filter((t) => ["uploading", "hashing", "completing", "queued"].includes(t.state)).length);
  const dashboard = useQuery({
    queryKey: ["dashboard"],
    queryFn: async () => (await api.GET("/api/v1/dashboard")).data as Record<string, unknown>,
    enabled: !!me.data?.tenantId,
    refetchInterval: 60_000,
  });
  const pending = Number(dashboard.data?.pendingApprovals ?? 0);

  const main: NavItem[] = [
    { to: "/", label: "Dashboard", icon: <DashboardOutlined /> },
    { to: "/browse", label: "Folders", icon: <FolderOpenOutlined /> },
    { to: "/documents/mine", label: "My documents", icon: <DescriptionOutlined /> },
    { to: "/documents/shared", label: "Shared with me", icon: <ShareOutlined /> },
    { to: "/documents/department", label: "Department library", icon: <ApartmentOutlined /> },
    { to: "/documents/recent", label: "Recent", icon: <HistoryOutlined /> },
    { to: "/media", label: "Media library", icon: <PermMediaOutlined /> },
    { to: "/search", label: "Advanced search", icon: <ManageSearchOutlined /> },
    { to: "/uploads", label: "Uploads", icon: <CloudUploadOutlined />, badge: activeUploads },
    { to: "/approvals", label: "Approvals", icon: <AssignmentTurnedInOutlined />, badge: pending },
    { to: "/documents/trash", label: "Trash", icon: <DeleteOutline /> },
  ];
  const admin: NavItem[] = [
    { to: "/admin", label: "Overview", icon: <QueryStatsOutlined />, permission: ["AUDIT_READ", "PROCESSING_MANAGE"] },
    { to: "/admin/users", label: "Users", icon: <PeopleAltOutlined />, permission: ["USER_MANAGE"] },
    { to: "/admin/departments", label: "Departments", icon: <AccountTreeOutlined />, permission: ["USER_MANAGE"] },
    { to: "/admin/roles", label: "Roles", icon: <SecurityOutlined />, permission: ["USER_MANAGE"] },
    { to: "/admin/metadata", label: "Metadata schemas", icon: <TuneOutlined />, permission: ["METADATA_MANAGE"] },
    { to: "/admin/workflows", label: "Workflows", icon: <RouteOutlined />, permission: ["WORKFLOW_MANAGE"] },
    { to: "/admin/retention", label: "Retention & holds", icon: <GavelOutlined />, permission: ["RETENTION_MANAGE"] },
    { to: "/admin/audit", label: "Audit trail", icon: <PolicyOutlined />, permission: ["AUDIT_READ"] },
    { to: "/admin/processing", label: "Processing", icon: <SettingsSuggestOutlined />, permission: ["PROCESSING_MANAGE"] },
  ].filter((i) => can(i.permission));
  if (me.data?.platformAdmin) admin.push({ to: "/admin/tenants", label: "Tenants", icon: <StorageOutlined /> });

  const drawer = (
    <Box sx={{ height: "100%", display: "flex", flexDirection: "column" }} onClick={() => mobile && setOpen(false)}>
      <Toolbar sx={{ gap: 1.5 }}>
        <Box component="img" src="/favicon.svg" alt="" sx={{ width: 30, height: 30 }} />
        <Box>
          <Typography variant="subtitle1" fontWeight={700} lineHeight={1.1}>BPRR Content</Typography>
          <Typography variant="caption" color="text.secondary">DMS · ECM</Typography>
        </Box>
      </Toolbar>
      <Divider />
      <Box sx={{ overflowY: "auto", flex: 1 }}>
        <NavList items={main} />
        {admin.length > 0 && (
          <NavList items={admin} title={<><AdminPanelSettingsOutlined fontSize="inherit" /> Administration</>} />
        )}
      </Box>
    </Box>
  );

  return (
    <Box sx={{ display: "flex", minHeight: "100vh" }}>
      <AppBar position="fixed" color="inherit" elevation={0}
        sx={{ borderBottom: 1, borderColor: "divider", width: { md: `calc(100% - ${DRAWER}px)` }, ml: { md: `${DRAWER}px` } }}>
        <Toolbar sx={{ gap: 1 }}>
          {mobile && <IconButton onClick={() => setOpen(true)} aria-label="Open navigation"><MenuIcon /></IconButton>}
          <GlobalSearch />
          <Box sx={{ flex: 1 }} />
          <TenantSwitcher />
          <NotificationsBell />
          <UserMenu />
        </Toolbar>
      </AppBar>
      <Box component="nav" sx={{ width: { md: DRAWER }, flexShrink: { md: 0 } }}>
        <Drawer variant={mobile ? "temporary" : "permanent"} open={mobile ? open : true} onClose={() => setOpen(false)}
          sx={{ "& .MuiDrawer-paper": { width: DRAWER, boxSizing: "border-box" } }}>
          {drawer}
        </Drawer>
      </Box>
      <Box component="main" sx={{ flex: 1, minWidth: 0, p: { xs: 2, md: 3 }, mt: 8 }}>
        <Outlet />
      </Box>
    </Box>
  );
}

function NavList({ items, title }: { items: NavItem[]; title?: ReactNode }) {
  const location = useLocation();
  return (
    <List dense subheader={title ? <ListSubheader sx={{ display: "flex", gap: 0.5, alignItems: "center", lineHeight: "36px" }}>{title}</ListSubheader> : undefined}>
      {items.map((i) => {
        const selected = i.to === "/" || i.to === "/admin" ? location.pathname === i.to : location.pathname.startsWith(i.to);
        return (
          <ListItemButton key={i.to} component={NavLink} to={i.to} selected={selected} sx={{ mx: 1, borderRadius: 1.5 }}>
            <ListItemIcon sx={{ minWidth: 36 }}>
              <Badge badgeContent={i.badge} color="primary" max={99}>{i.icon}</Badge>
            </ListItemIcon>
            <ListItemText primary={i.label} />
          </ListItemButton>
        );
      })}
    </List>
  );
}

function GlobalSearch() {
  const navigate = useNavigate();
  const [q, setQ] = useState("");
  return (
    <Box component="form" sx={{ width: { xs: "100%", sm: 420 } }}
      onSubmit={(e) => {
        e.preventDefault();
        navigate(`/search?q=${encodeURIComponent(q)}`);
      }}>
      <TextField size="small" fullWidth placeholder="Search documents and content…" value={q}
        onChange={(e) => setQ(e.target.value)} inputProps={{ "aria-label": "Search" }}
        InputProps={{ startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> }} />
    </Box>
  );
}

function TenantSwitcher() {
  const me = useMe();
  const setTenant = useAuth((s) => s.setTenant);
  const qc = useQueryClient();
  const tenants = me.data?.tenants ?? [];
  if (tenants.length < 2) return null;
  return (
    <Select size="small" value={me.data?.tenantId ?? ""} sx={{ minWidth: 170, display: { xs: "none", sm: "flex" } }}
      inputProps={{ "aria-label": "Tenant" }}
      onChange={(e) => {
        setTenant(e.target.value as string);
        qc.clear();
      }}>
      {tenants.map((t) => <MenuItem key={t.tenantId} value={t.tenantId}>{t.tenantName}</MenuItem>)}
    </Select>
  );
}

function NotificationsBell() {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const unread = useQuery({
    queryKey: ["notifications", "unread"],
    queryFn: async () => ((await api.GET("/api/v1/notifications/unread-count")).data as { count: number }).count,
    refetchInterval: 30_000,
  });
  return (
    <>
      <Tooltip title="Notifications">
        <IconButton onClick={(e) => setAnchor(e.currentTarget)} aria-label="Notifications">
          <Badge badgeContent={unread.data} color="error" max={99}><NotificationsOutlined /></Badge>
        </IconButton>
      </Tooltip>
      <NotificationsPopover anchor={anchor} onClose={() => setAnchor(null)} />
    </>
  );
}

function UserMenu() {
  const me = useMe();
  const logout = useAuth((s) => s.logout);
  const qc = useQueryClient();
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const name = me.data?.displayName ?? "";
  return (
    <>
      <IconButton onClick={(e) => setAnchor(e.currentTarget)} aria-label="Account">
        <Avatar sx={{ width: 32, height: 32, bgcolor: "primary.main", fontSize: 14 }}>
          {name.split(" ").map((p) => p[0]).slice(0, 2).join("")}
        </Avatar>
      </IconButton>
      <Menu anchorEl={anchor} open={!!anchor} onClose={() => setAnchor(null)}>
        <Box sx={{ px: 2, py: 1 }}>
          <Typography fontWeight={600}>{name}</Typography>
          <Typography variant="body2" color="text.secondary">{me.data?.email ?? me.data?.username}</Typography>
        </Box>
        <Divider />
        <MenuItem component={NavLink} to="/settings" onClick={() => setAnchor(null)}>
          <ListItemIcon><GroupOutlined fontSize="small" /></ListItemIcon>My access
        </MenuItem>
        <MenuItem onClick={() => { logout(); qc.clear(); }}>
          <ListItemIcon><Logout fontSize="small" /></ListItemIcon>Sign out
        </MenuItem>
      </Menu>
    </>
  );
}
