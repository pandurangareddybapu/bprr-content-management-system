import { CssBaseline, ThemeProvider } from "@mui/material";
import { QueryClientProvider } from "@tanstack/react-query";
import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { queryClient } from "./api/client";
import { LoginPage, OidcCallbackPage } from "./auth/LoginPage";
import { RequireAuth, RequirePermission } from "./auth/RequireAuth";
import { Toaster } from "./components/toast";
import { AppLayout } from "./layout/AppLayout";
import { AdminOverviewPage } from "./pages/admin/AdminOverviewPage";
import { DepartmentsPage, RolesPage, TenantsPage, UsersPage } from "./pages/admin/DirectoryPages";
import { AuditPage, MetadataSchemasPage, ProcessingPage, RetentionPage, WorkflowsAdminPage } from "./pages/admin/GovernancePages";
import { ApprovalsPage } from "./pages/ApprovalsPage";
import { BrowsePage } from "./pages/BrowsePage";
import { DashboardPage } from "./pages/DashboardPage";
import { DocumentListPage } from "./pages/DocumentListPage";
import { DocumentPage } from "./pages/DocumentPage";
import { MediaLibraryPage } from "./pages/MediaLibraryPage";
import { NotificationsPage } from "./pages/NotificationsPage";
import { PublicSharePage } from "./pages/PublicSharePage";
import { SearchPage } from "./pages/SearchPage";
import { SettingsPage } from "./pages/SettingsPage";
import { UploadsPage } from "./pages/UploadsPage";
import { theme } from "./theme";

export function App() {
  return (
    <ThemeProvider theme={theme}>
      <CssBaseline />
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/auth/callback" element={<OidcCallbackPage />} />
            <Route path="/s/:token" element={<PublicSharePage />} />
            <Route element={<RequireAuth><AppLayout /></RequireAuth>}>
              <Route index element={<DashboardPage />} />
              <Route path="browse" element={<BrowsePage />} />
              <Route path="browse/:folderId" element={<BrowsePage />} />
              <Route path="documents/view/:id" element={<DocumentPage />} />
              <Route path="documents/:view" element={<DocumentListPage />} />
              <Route path="media" element={<MediaLibraryPage />} />
              <Route path="search" element={<SearchPage />} />
              <Route path="uploads" element={<UploadsPage />} />
              <Route path="approvals" element={<ApprovalsPage />} />
              <Route path="notifications" element={<NotificationsPage />} />
              <Route path="settings" element={<SettingsPage />} />
              <Route path="admin" element={<RequirePermission permission={["AUDIT_READ", "PROCESSING_MANAGE"]}><AdminOverviewPage /></RequirePermission>} />
              <Route path="admin/users" element={<RequirePermission permission="USER_MANAGE"><UsersPage /></RequirePermission>} />
              <Route path="admin/departments" element={<RequirePermission permission="USER_MANAGE"><DepartmentsPage /></RequirePermission>} />
              <Route path="admin/roles" element={<RequirePermission permission="USER_MANAGE"><RolesPage /></RequirePermission>} />
              <Route path="admin/metadata" element={<RequirePermission permission="METADATA_MANAGE"><MetadataSchemasPage /></RequirePermission>} />
              <Route path="admin/workflows" element={<RequirePermission permission="WORKFLOW_MANAGE"><WorkflowsAdminPage /></RequirePermission>} />
              <Route path="admin/retention" element={<RequirePermission permission="RETENTION_MANAGE"><RetentionPage /></RequirePermission>} />
              <Route path="admin/audit" element={<RequirePermission permission="AUDIT_READ"><AuditPage /></RequirePermission>} />
              <Route path="admin/processing" element={<RequirePermission permission="PROCESSING_MANAGE"><ProcessingPage /></RequirePermission>} />
              <Route path="admin/tenants" element={<TenantsPage />} />
              <Route path="*" element={<Navigate to="/" replace />} />
            </Route>
          </Routes>
        </BrowserRouter>
        <Toaster />
      </QueryClientProvider>
    </ThemeProvider>
  );
}
