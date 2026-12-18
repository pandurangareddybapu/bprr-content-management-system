import type { NativeStackScreenProps } from "@react-navigation/native-stack";
import { useMutation, useQuery } from "@tanstack/react-query";
import type { AccessUrl, DocumentDetail, VersionView } from "@ecm/api-client";
import { formatBytes, formatDate, humanize } from "@ecm/shared";
import * as DocumentPicker from "expo-document-picker";
import * as WebBrowser from "expo-web-browser";
import { Alert, Image, ScrollView, Text, View } from "react-native";
import { api } from "../lib/api";
import { uploads } from "../lib/uploads";
import { Badge, Button, Loading, colors, styles } from "../lib/ui";
import type { RootStack } from "./types";

type Props = NativeStackScreenProps<RootStack, "Document">;

/** Document details. Viewing and downloading use short-lived signed URLs (HTTP Range for media). */
export function DocumentScreen({ route, navigation }: Props) {
  const { id } = route.params;
  const doc = useQuery({ queryKey: ["document", id],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}", { params: { path: { id } } })).data as DocumentDetail });
  const versions = useQuery({ queryKey: ["versions", id],
    queryFn: async () => (await api.GET("/api/v1/documents/{id}/versions", { params: { path: { id } } })).data as VersionView[] });
  const open = useMutation({
    mutationFn: async (kind: "preview" | "download") => {
      const res = kind === "preview"
        ? await api.GET("/api/v1/documents/{id}/preview", { params: { path: { id } } })
        : await api.GET("/api/v1/documents/{id}/download", { params: { path: { id } } });
      await WebBrowser.openBrowserAsync((res.data as AccessUrl).url);
    },
    onError: (e) => Alert.alert("Unable to open", e instanceof Error ? e.message : String(e)),
  });
  const newVersion = async () => {
    const r = await DocumentPicker.getDocumentAsync({ copyToCacheDirectory: true });
    if (r.canceled) return;
    const a = r.assets[0];
    await uploads.enqueue({ uri: a.uri, name: a.name, size: a.size ?? 0, type: a.mimeType ?? "application/octet-stream", documentId: id });
    navigation.navigate("Tabs", { screen: "Uploads" } as never);
  };

  if (doc.isLoading || !doc.data) return <Loading />;
  const d = doc.data;
  const canWrite = ["WRITE", "MANAGE"].includes(d.permission);
  return (
    <ScrollView style={{ backgroundColor: colors.bg }}>
      <View style={styles.card}>
        {d.thumbnailUrl && <Image source={{ uri: d.thumbnailUrl }} style={{ width: "100%", height: 180, borderRadius: 8, marginBottom: 12 }} resizeMode="cover" />}
        <Text style={[styles.title, { fontSize: 20 }]}>{d.name}</Text>
        <View style={{ flexDirection: "row", marginTop: 6, flexWrap: "wrap", gap: 4 }}>
          <Badge label={humanize(d.status)} />
          {d.currentVersion && <Badge label={`v${d.currentVersion.versionNumber}`} />}
          {d.legalHold && <Badge label="Legal hold" />}
        </View>
        <Text style={styles.subtitle}>{formatBytes(d.sizeBytes)} · {d.ownerName} · {formatDate(d.updatedAt)}</Text>
        {d.description ? <Text style={{ marginTop: 8, color: colors.text }}>{d.description}</Text> : null}
        <View style={{ gap: 8, marginTop: 16 }}>
          <Button title="Open" onPress={() => open.mutate("preview")} />
          <Button title="Download" variant="outline" onPress={() => open.mutate("download")} />
          {canWrite && <Button title="Upload new version" variant="outline" onPress={newVersion} disabled={d.legalHold || d.status === "IN_REVIEW"} />}
        </View>
      </View>
      {d.tags.length > 0 && (
        <View style={styles.card}><Text style={styles.title}>Tags</Text><Text style={styles.subtitle}>{d.tags.join(" · ")}</Text></View>
      )}
      <View style={styles.card}>
        <Text style={styles.title}>Versions</Text>
        {(versions.data ?? []).map((v) => (
          <View key={v.id} style={{ paddingVertical: 8, borderBottomWidth: 1, borderColor: colors.border }}>
            <Text style={{ fontWeight: "600" }}>Version {v.versionNumber}{v.current ? " (current)" : ""}</Text>
            <Text style={styles.subtitle}>{v.createdByName} · {formatDate(v.createdAt)} · {humanize(v.processingStatus)}</Text>
            {v.comment ? <Text style={styles.subtitle}>{v.comment}</Text> : null}
          </View>
        ))}
      </View>
    </ScrollView>
  );
}
