import { createBottomTabNavigator } from "@react-navigation/bottom-tabs";
import { NavigationContainer } from "@react-navigation/native";
import { createNativeStackNavigator } from "@react-navigation/native-stack";
import { QueryClientProvider } from "@tanstack/react-query";
import { StatusBar } from "expo-status-bar";
import { useEffect, useState } from "react";
import { Text } from "react-native";
import { SafeAreaProvider } from "react-native-safe-area-context";
import { queryClient } from "./src/lib/api";
import { session, useSession } from "./src/lib/session";
import { uploads } from "./src/lib/uploads";
import { Loading } from "./src/lib/ui";
import { BrowseScreen } from "./src/screens/BrowseScreen";
import { DocumentScreen } from "./src/screens/DocumentScreen";
import { LoginScreen } from "./src/screens/LoginScreen";
import { AccountScreen, ApprovalsScreen, SearchScreen, UploadsScreen } from "./src/screens/TabScreens";
import type { RootStack } from "./src/screens/types";

const Stack = createNativeStackNavigator<RootStack>();
const Tabs = createBottomTabNavigator();

const icon = (glyph: string) => () => <Text style={{ fontSize: 18 }}>{glyph}</Text>;

function MainTabs() {
  return (
    <Tabs.Navigator>
      <Tabs.Screen name="Home" component={BrowseScreen as never} options={{ title: "Folders", tabBarIcon: icon("📁") }} />
      <Tabs.Screen name="Search" component={SearchScreen} options={{ tabBarIcon: icon("🔍") }} />
      <Tabs.Screen name="Approvals" component={ApprovalsScreen} options={{ tabBarIcon: icon("✅") }} />
      <Tabs.Screen name="Uploads" component={UploadsScreen} options={{ tabBarIcon: icon("⬆️") }} />
      <Tabs.Screen name="Account" component={AccountScreen} options={{ tabBarIcon: icon("👤") }} />
    </Tabs.Navigator>
  );
}

export default function App() {
  const [ready, setReady] = useState(false);
  const { token } = useSession();
  useEffect(() => {
    session.load().finally(() => setReady(true));
  }, []);
  useEffect(() => {
    if (token) void uploads.restore();
  }, [token]);
  return (
    <SafeAreaProvider>
      <QueryClientProvider client={queryClient}>
        <StatusBar style="dark" />
        {!ready ? <Loading /> : !token ? <LoginScreen /> : (
          <NavigationContainer>
            <Stack.Navigator>
              <Stack.Screen name="Tabs" component={MainTabs} options={{ headerShown: false }} />
              <Stack.Screen name="Browse" component={BrowseScreen} />
              <Stack.Screen name="Document" component={DocumentScreen} options={{ title: "Document" }} />
            </Stack.Navigator>
          </NavigationContainer>
        )}
      </QueryClientProvider>
    </SafeAreaProvider>
  );
}
