export type RootStack = {
  Tabs: undefined;
  Browse: { folderId?: string; name?: string } | undefined;
  Document: { id: string };
};
