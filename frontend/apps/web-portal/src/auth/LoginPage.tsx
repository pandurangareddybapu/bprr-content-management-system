import { zodResolver } from "@hookform/resolvers/zod";
import LockOutlined from "@mui/icons-material/LockOutlined";
import { Alert, Box, Button, CircularProgress, Paper, Stack, TextField, Typography } from "@mui/material";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { Navigate, useLocation, useNavigate } from "react-router-dom";
import { z } from "zod";
import { api } from "../api/client";
import { errorMessage } from "../components/toast";
import { isSessionValid, useAuth } from "./authStore";
import { oidcManager } from "./oidc";
import { useAuthConfig } from "./session";

const schema = z.object({
  username: z.string().min(1, "Username is required"),
  password: z.string().min(1, "Password is required"),
});
type Form = z.infer<typeof schema>;

export function LoginPage() {
  const config = useAuthConfig();
  const auth = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState } = useForm<Form>({ resolver: zodResolver(schema) });
  const from = (location.state as { from?: string } | null)?.from ?? "/";

  if (isSessionValid(auth)) return <Navigate to={from} replace />;

  const onSubmit = async (values: Form) => {
    setError(null);
    try {
      const res = await api.POST("/api/v1/auth/login", { body: values });
      auth.setSession(res.data!.accessToken!, res.data!.expiresAt ?? null);
      navigate(from, { replace: true });
    } catch (e) {
      setError(errorMessage(e));
    }
  };

  return (
    <Box sx={{ minHeight: "100vh", display: "grid", placeItems: "center", bgcolor: "background.default", p: 2 }}>
      <Paper sx={{ p: 4, width: "100%", maxWidth: 400 }}>
        <Stack spacing={3}>
          <Stack direction="row" spacing={1.5} alignItems="center">
            <Box component="img" src="/favicon.svg" alt="" sx={{ width: 40, height: 40 }} />
            <Box>
              <Typography variant="h6">BPRR Content Platform</Typography>
              <Typography variant="body2" color="text.secondary">Enterprise document & content management</Typography>
            </Box>
          </Stack>
          {config.isLoading ? (
            <CircularProgress sx={{ alignSelf: "center" }} />
          ) : config.data?.mode === "oidc" ? (
            <Button variant="contained" size="large" startIcon={<LockOutlined />}
              onClick={() => oidcManager(config.data!.issuer, config.data!.clientId).signinRedirect({ state: { from } })}>
              Sign in with company account
            </Button>
          ) : (
            <Stack component="form" spacing={2} onSubmit={handleSubmit(onSubmit)} noValidate>
              {error && <Alert severity="error">{error}</Alert>}
              <TextField label="Username" autoComplete="username" autoFocus {...register("username")}
                error={!!formState.errors.username} helperText={formState.errors.username?.message} />
              <TextField label="Password" type="password" autoComplete="current-password" {...register("password")}
                error={!!formState.errors.password} helperText={formState.errors.password?.message} />
              <Button type="submit" variant="contained" size="large" disabled={formState.isSubmitting}>
                {formState.isSubmitting ? "Signing in…" : "Sign in"}
              </Button>
              <Typography variant="caption" color="text.secondary">
                Demo accounts: admin / admin123 · alice, bob, carol, dave, erin / Passw0rd!
              </Typography>
            </Stack>
          )}
        </Stack>
      </Paper>
    </Box>
  );
}

export function OidcCallbackPage() {
  const config = useAuthConfig();
  const auth = useAuth();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  if (config.data && !error && !auth.token) {
    oidcManager(config.data.issuer, config.data.clientId).signinRedirectCallback()
      .then((user) => {
        auth.setSession(user.access_token, user.expires_at ? new Date(user.expires_at * 1000).toISOString() : null);
        navigate(((user.state as { from?: string }) ?? {}).from ?? "/", { replace: true });
      })
      .catch((e) => setError(errorMessage(e)));
  }
  return (
    <Box sx={{ p: 6, textAlign: "center" }}>
      {error ? <Alert severity="error">{error}</Alert> : <CircularProgress />}
    </Box>
  );
}
