import type { NativeStackScreenProps } from "@react-navigation/native-stack";
import { useInfiniteQuery } from "@tanstack/react-query";
import type { FolderListing } from "@ecm/api-client";
import { formatBytes, timeAgo } from "@ecm/shared";
import * as DocumentPicker from "expo-document-picker";
import { useLayoutEffect } from "react";
import { FlatList, Image, Pressable, RefreshControl, Text, View } from "react-native";
import { api } from "../lib/api";
import { uploads } from "../lib/uploads";
import { Badge, Empty, Loading, Screen, colors, styles } from "../lib/ui";
import type { RootStack } from "./types";

type Props = NativeStackScreenProps<RootStack, "Browse">;
type Item = { kind: "folder"; id: string; name: string; sub: string } | { kind: "document"; id: string; name: string; sub: string; thumb?: string; status: string };

/** Folder explorer with cursor pagination (virtualized FlatList). */
export function BrowseScreen({ route, navigation }: Props) {
  const folderId = route.params?.folderId;
  const q = useInfiniteQuery({
    queryKey: ["folder", folderId ?? "root"],
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam }) => (await api.GET("/api/v1/folders/{id}/children", {
      params: { path: { id: folderId ?? "root" }, query: { cursor: pageParam, limit: 50 } },
    })).data as FolderListing,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
  });
  const first = q.data?.pages[0];
  const canWrite = !folderId || ["WRITE", "MANAGE"].includes(first?.folder?.permission ?? "");

  useLayoutEffect(() => {
    navigation.setOptions({
      title: route.params?.name ?? "Folders",
      headerRight: () => canWrite ? (
        <Pressable accessibilityRole="button" onPress={pick}><Text style={{ color: colors.primary, fontWeight: "600" }}>Upload</Text></Pressable>
      ) : null,
    });
  });

  const pick = async () => {
    const result = await DocumentPicker.getDocumentAsync({ multiple: true, copyToCacheDirectory: true });
    if (result.canceled) return;
    for (const a of result.assets) {
      await uploads.enqueue({ uri: a.uri, name: a.name, size: a.size ?? 0, type: a.mimeType ?? "application/octet-stream", folderId: folderId ?? null });
    }
    navigation.navigate("Tabs", { screen: "Uploads" } as never);
  };

  const items: Item[] = [
    ...(first?.folders ?? []).map((f) => ({ kind: "folder" as const, id: f.id, name: f.name, sub: `Folder · ${f.ownerName}` })),
    ...(q.data?.pages ?? []).flatMap((p) => p.documents).map((d) => ({
      kind: "document" as const, id: d.id, name: d.name, sub: `${formatBytes(d.sizeBytes)} · ${timeAgo(d.updatedAt)}`, thumb: d.thumbnailUrl, status: d.status,
    })),
  ];

  if (q.isLoading) return <Loading />;
  return (
    <Screen>
      <FlatList
        data={items}
        keyExtractor={(i) => i.kind + i.id}
        refreshControl={<RefreshControl refreshing={q.isRefetching} onRefresh={() => q.refetch()} />}
        onEndReached={() => q.hasNextPage && !q.isFetchingNextPage && q.fetchNextPage()}
        ListEmptyComponent={<Empty text="This folder is empty" />}
        renderItem={({ item }) => (
          <Pressable style={styles.row} onPress={() => item.kind === "folder"
            ? navigation.push("Browse", { folderId: item.id, name: item.name })
            : navigation.push("Document", { id: item.id })}>
            {item.kind === "document" && item.thumb
              ? <Image source={{ uri: item.thumb }} style={{ width: 36, height: 36, borderRadius: 4, marginRight: 12 }} />
              : <Text style={{ fontSize: 24, marginRight: 12 }}>{item.kind === "folder" ? "📁" : "📄"}</Text>}
            <View style={{ flex: 1 }}>
              <Text style={styles.title} numberOfLines={1}>{item.name}</Text>
              <Text style={styles.subtitle}>{item.sub}</Text>
            </View>
            {item.kind === "document" && item.status !== "ACTIVE" && <Badge label={item.status} />}
          </Pressable>
        )}
      />
    </Screen>
  );
}
