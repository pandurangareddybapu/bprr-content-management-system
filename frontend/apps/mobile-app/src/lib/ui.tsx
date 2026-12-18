import type { ReactNode } from "react";
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from "react-native";

export const colors = { primary: "#1f4b99", text: "#1a202c", muted: "#718096", border: "#e2e8f0", bg: "#f5f7fb", danger: "#c53030", success: "#2f855a" };

export function Screen({ children }: { children: ReactNode }) {
  return <View style={styles.screen}>{children}</View>;
}

export function Button({ title, onPress, variant = "primary", disabled }: {
  title: string; onPress: () => void; variant?: "primary" | "outline" | "danger"; disabled?: boolean;
}) {
  const bg = variant === "primary" ? colors.primary : variant === "danger" ? colors.danger : "transparent";
  return (
    <Pressable accessibilityRole="button" onPress={onPress} disabled={disabled}
      style={({ pressed }) => [styles.button, { backgroundColor: bg, borderColor: variant === "outline" ? colors.primary : bg, opacity: disabled ? 0.5 : pressed ? 0.8 : 1 }]}>
      <Text style={{ color: variant === "outline" ? colors.primary : "#fff", fontWeight: "600" }}>{title}</Text>
    </Pressable>
  );
}

export function Loading() {
  return <View style={{ padding: 32 }}><ActivityIndicator color={colors.primary} /></View>;
}

export function Empty({ text }: { text: string }) {
  return <Text style={{ padding: 24, color: colors.muted, textAlign: "center" }}>{text}</Text>;
}

export function Badge({ label }: { label: string }) {
  return <View style={styles.badge}><Text style={{ fontSize: 11, color: colors.primary, fontWeight: "600" }}>{label}</Text></View>;
}

export const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: colors.bg },
  button: { paddingVertical: 12, paddingHorizontal: 16, borderRadius: 8, borderWidth: 1, alignItems: "center" },
  row: { flexDirection: "row", alignItems: "center", paddingHorizontal: 16, paddingVertical: 12, backgroundColor: "#fff", borderBottomWidth: StyleSheet.hairlineWidth, borderColor: colors.border },
  title: { fontSize: 16, fontWeight: "600", color: colors.text },
  subtitle: { fontSize: 13, color: colors.muted, marginTop: 2 },
  input: { backgroundColor: "#fff", borderWidth: 1, borderColor: colors.border, borderRadius: 8, padding: 12, fontSize: 16 },
  card: { backgroundColor: "#fff", borderRadius: 10, padding: 16, margin: 12, borderWidth: StyleSheet.hairlineWidth, borderColor: colors.border },
  badge: { backgroundColor: "#e8eefa", borderRadius: 10, paddingHorizontal: 8, paddingVertical: 2, marginLeft: 6 },
});
