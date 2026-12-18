import { Box, CircularProgress } from "@mui/material";
import type { ReactNode } from "react";
import { Navigate, useLocation } from "react-router-dom";
import { isSessionValid, useAuth } from "./authStore";
import { useMe } from "./session";

export function RequireAuth({ children }: { children: ReactNode }) {
  const auth = useAuth();
  const location = useLocation();
  const me = useMe();
  if (!isSessionValid(auth)) {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  }
  if (me.isLoading) {
    return (
      <Box sx={{ display: "grid", placeItems: "center", height: "100vh" }}>
        <CircularProgress />
      </Box>
    );
  }
  return <>{children}</>;
}

export function RequirePermission({ permission, children }: { permission: string | string[]; children: ReactNode }) {
  const me = useMe();
  const perms = (me.data?.permissions ?? []) as string[];
  const needed = Array.isArray(permission) ? permission : [permission];
  const allowed = perms.includes("TENANT_ADMIN") || needed.some((p) => perms.includes(p));
  return allowed ? <>{children}</> : <Navigate to="/" replace />;
}
