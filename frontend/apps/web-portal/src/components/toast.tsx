import { Alert, Snackbar } from "@mui/material";
import { create } from "zustand";

interface Toast {
  id: number;
  message: string;
  severity: "success" | "info" | "warning" | "error";
}

interface ToastState {
  toasts: Toast[];
  push: (message: string, severity?: Toast["severity"]) => void;
  dismiss: (id: number) => void;
}

export const useToasts = create<ToastState>((set) => ({
  toasts: [],
  push: (message, severity = "success") =>
    set((s) => ({ toasts: [...s.toasts, { id: Date.now() + Math.random(), message, severity }] })),
  dismiss: (id) => set((s) => ({ toasts: s.toasts.filter((t) => t.id !== id) })),
}));

export const toast = {
  success: (m: string) => useToasts.getState().push(m, "success"),
  info: (m: string) => useToasts.getState().push(m, "info"),
  error: (e: unknown) => useToasts.getState().push(errorMessage(e), "error"),
};

export function errorMessage(e: unknown): string {
  if (e && typeof e === "object" && "message" in e) return String((e as { message: unknown }).message);
  return String(e);
}

export function Toaster() {
  const { toasts, dismiss } = useToasts();
  const current = toasts[0];
  return (
    <Snackbar
      open={!!current}
      key={current?.id}
      autoHideDuration={current?.severity === "error" ? 7000 : 3500}
      onClose={(_, reason) => reason !== "clickaway" && current && dismiss(current.id)}
      anchorOrigin={{ vertical: "bottom", horizontal: "center" }}
    >
      {current ? (
        <Alert severity={current.severity} variant="filled" onClose={() => dismiss(current.id)} sx={{ minWidth: 320 }}>
          {current.message}
        </Alert>
      ) : undefined}
    </Snackbar>
  );
}
