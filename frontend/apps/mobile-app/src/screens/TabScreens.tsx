import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { MeView, SearchResponse, TaskView } from "@ecm/api-client";
import { formatBytes, humanize, timeAgo } from "@ecm/shared";
import { useNavigation } from "@react-navigation/native";
import { useState } from "react";
import { Alert, FlatList, Pressable, Text, TextInput, View } from "react-native";
import { api } from "../lib/api";
import { session } from "../lib/session";
import { queueIdFor, uploads, useUploadQueue } from "../lib/uploads";
import { Button, Empty, Loading, Screen, colors, styles } from "../lib/ui";

type Nav = { push: (screen: "Document", params: { id: string }) => void };

export function SearchScreen() {
  const navigation = useNavigation() as unknown as Nav;
  const [q, setQ] = useState("");
  const [submitted, setSubmitted] = useState("");
  const results = useQuery({
    queryKey: ["search", submitted],
    enabled: !!submitted,
    queryFn: async () => (await api.POST("/api/v1/search/advanced", { body: { query: submitted, limit: 30 } })).data as SearchResponse,
  });
  return (
    <Screen>
      <View style={{ padding: 12 }}>
        <TextInput style={styles.input} placeholder="Search documents and content" value={q} onChangeText={setQ}
          returnKeyType="search" onSubmitEditing={() => setSubmitted(q.trim())} />
      </View>
      {results.isLoading ? <Loading /> : (
        <FlatList data={results.data?.items ?? []} keyExtractor={(i) => i.document.id}
          ListEmptyComponent={submitted ? <Empty text="No matching documents you can access" /> : null}
          renderItem={({ item }) => (
            <Pressable style={styles.row} onPress={() => navigation.push("Document", { id: item.document.id })}>
              <View style={{ flex: 1 }}>
                <Text style={styles.title} numberOfLines={1}>{item.document.name}</Text>
                {item.snippet ? <Text style={styles.subtitle} numberOfLines={2}>{item.snippet.replace(/<\/?mark>/g, "")}</Text> : null}
                <Text style={styles.subtitle}>{item.document.ownerName} · {formatBytes(item.document.sizeBytes)}</Text>
              </View>
            </Pressable>
          )} />
      )}
    </Screen>
  );
}

export function ApprovalsScreen() {
  const qc = useQueryClient();
  const navigation = useNavigation() as unknown as Nav;
  const inbox = useQuery({ queryKey: ["inbox"], queryFn: async () => (await api.GET("/api/v1/workflow-tasks/inbox", {})).data as TaskView[] });
  const decide = useMutation({
    mutationFn: async (v: { id: string; approve: boolean; comment?: string }) => v.approve
      ? api.POST("/api/v1/workflow-tasks/{id}/approve", { params: { path: { id: v.id } }, body: { comment: v.comment } })
      : api.POST("/api/v1/workflow-tasks/{id}/reject", { params: { path: { id: v.id } }, body: { comment: v.comment } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["inbox"] }),
    onError: (e) => Alert.alert("Failed", e instanceof Error ? e.message : String(e)),
  });
  if (inbox.isLoading) return <Loading />;
  return (
    <Screen>
      <FlatList data={inbox.data ?? []} keyExtractor={(t) => t.id} onRefresh={() => inbox.refetch()} refreshing={inbox.isRefetching}
        ListEmptyComponent={<Empty text="No pending approvals" />}
        renderItem={({ item }) => (
          <View style={styles.card}>
            <Pressable onPress={() => navigation.push("Document", { id: item.documentId })}>
              <Text style={styles.title}>{item.documentName}</Text>
            </Pressable>
            <Text style={styles.subtitle}>{item.workflowName} · {item.stepName}</Text>
            <Text style={styles.subtitle}>Submitted by {item.startedByName} · {timeAgo(item.createdAt)}</Text>
            <View style={{ flexDirection: "row", gap: 8, marginTop: 12 }}>
              <View style={{ flex: 1 }}><Button title="Approve" onPress={() => decide.mutate({ id: item.id, approve: true })} /></View>
              <View style={{ flex: 1 }}><Button title="Reject" variant="danger" onPress={() =>
                Alert.prompt ? Alert.prompt("Reject", "Reason", (c) => c && decide.mutate({ id: item.id, approve: false, comment: c }))
                  : decide.mutate({ id: item.id, approve: false, comment: "Rejected from mobile" })} /></View>
            </View>
          </View>
        )} />
    </Screen>
  );
}

export function UploadsScreen() {
  const queue = useUploadQueue();
  return (
    <Screen>
      <FlatList data={queue} keyExtractor={(s) => s.id} ListEmptyComponent={<Empty text="Use Upload in a folder to add files" />}
        renderItem={({ item }) => {
          const pct = item.size ? Math.round((item.uploaded / item.size) * 100) : 0;
          const qid = queueIdFor(item);
          return (
            <View style={styles.card}>
              <Text style={styles.title} numberOfLines={1}>{item.fileName}</Text>
              <View style={{ height: 6, backgroundColor: colors.border, borderRadius: 3, marginVertical: 8 }}>
                <View style={{ height: 6, width: `${pct}%`, backgroundColor: item.state === "error" ? colors.danger : colors.primary, borderRadius: 3 }} />
              </View>
              <Text style={styles.subtitle}>{item.error ?? `${formatBytes(item.uploaded)} / ${formatBytes(item.size)} · ${humanize(item.state)}`}</Text>
              {qid && (item.state === "error" || item.state === "paused") && <Button title="Retry" variant="outline" onPress={() => uploads.retry(qid)} />}
              {qid && !["done", "cancelled"].includes(item.state) && <Pressable onPress={() => uploads.cancel(qid)}><Text style={{ color: colors.danger, marginTop: 8 }}>Cancel</Text></Pressable>}
            </View>
          );
        }} />
    </Screen>
  );
}

export function AccountScreen() {
  const qc = useQueryClient();
  const me = useQuery({ queryKey: ["me"], queryFn: async () => (await api.GET("/api/v1/users/me")).data as MeView });
  if (!me.data) return <Loading />;
  return (
    <Screen>
      <View style={styles.card}>
        <Text style={styles.title}>{me.data.displayName}</Text>
        <Text style={styles.subtitle}>{me.data.email ?? me.data.username}</Text>
        <Text style={[styles.subtitle, { marginTop: 8 }]}>Organization</Text>
        {me.data.tenants.map((t) => (
          <Pressable key={t.tenantId} style={{ paddingVertical: 6 }} onPress={async () => { await session.set({ tenantId: t.tenantId }); qc.clear(); }}>
            <Text style={{ color: t.tenantId === me.data.tenantId ? colors.primary : colors.text, fontWeight: t.tenantId === me.data.tenantId ? "700" : "400" }}>
              {t.tenantName}
            </Text>
          </Pressable>
        ))}
      </View>
      <View style={{ padding: 12 }}><Button title="Sign out" variant="danger" onPress={async () => { await session.clear(); qc.clear(); }} /></View>
    </Screen>
  );
}
