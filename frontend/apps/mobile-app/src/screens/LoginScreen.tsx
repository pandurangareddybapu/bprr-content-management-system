import { useState } from "react";
import { KeyboardAvoidingView, Platform, Text, TextInput, View } from "react-native";
import { api } from "../lib/api";
import { session } from "../lib/session";
import { Button, colors, styles } from "../lib/ui";

/** Local-mode sign in. For Keycloak (OIDC) deployments use expo-auth-session with PKCE against the same realm. */
export function LoginScreen() {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      const res = await api.POST("/api/v1/auth/login", { body: { username, password } });
      await session.set({ token: res.data!.accessToken! });
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };
  return (
    <KeyboardAvoidingView behavior={Platform.OS === "ios" ? "padding" : undefined} style={{ flex: 1, justifyContent: "center", padding: 24, backgroundColor: colors.bg }}>
      <Text style={{ fontSize: 26, fontWeight: "700", color: colors.primary }}>BPRR Content</Text>
      <Text style={[styles.subtitle, { marginBottom: 24 }]}>Enterprise documents on the go</Text>
      <View style={{ gap: 12 }}>
        <TextInput style={styles.input} placeholder="Username" autoCapitalize="none" autoComplete="username" value={username} onChangeText={setUsername} />
        <TextInput style={styles.input} placeholder="Password" secureTextEntry autoComplete="password" value={password} onChangeText={setPassword} onSubmitEditing={submit} />
        {error && <Text style={{ color: colors.danger }}>{error}</Text>}
        <Button title={busy ? "Signing in…" : "Sign in"} onPress={submit} disabled={busy || !username || !password} />
      </View>
    </KeyboardAvoidingView>
  );
}
