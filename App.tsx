import { useCallback, useEffect, useState } from 'react';
import {
  ActivityIndicator,
  AppState,
  Pressable,
  StatusBar,
  StyleSheet,
  Text,
  useColorScheme,
  View,
} from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import AdBlocker from './specs/NativeAdBlocker';

const lightColors = {
  background: '#F4F6F8',
  text: '#14181F',
  muted: '#5B6573',
  on: '#1E9E5A',
  off: '#9AA4B2',
  buttonText: '#FFFFFF',
  error: '#C62828',
};

const darkColors = {
  background: '#0F1318',
  text: '#EEF1F5',
  muted: '#9AA4B2',
  on: '#2FBF71',
  off: '#465161',
  buttonText: '#FFFFFF',
  error: '#FF6B6B',
};

function App() {
  const isDarkMode = useColorScheme() === 'dark';

  return (
    <SafeAreaProvider>
      <StatusBar barStyle={isDarkMode ? 'light-content' : 'dark-content'} />
      <HomeScreen colors={isDarkMode ? darkColors : lightColors} />
    </SafeAreaProvider>
  );
}

function HomeScreen({ colors }: { colors: typeof lightColors }) {
  const [running, setRunning] = useState(() => AdBlocker.isRunning());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // The VPN can be switched off from Android settings, so re-check when the app comes back.
  useEffect(() => {
    const subscription = AppState.addEventListener('change', state => {
      if (state === 'active') {
        setRunning(AdBlocker.isRunning());
      }
    });
    return () => subscription.remove();
  }, []);

  const toggle = useCallback(async () => {
    setError(null);
    setBusy(true);
    try {
      if (running) {
        AdBlocker.stop();
        setRunning(false);
      } else {
        const started = await AdBlocker.start();
        setRunning(started);
        if (!started) {
          setError('Ad blocking needs VPN permission to work.');
        }
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }, [running]);

  const accent = running ? colors.on : colors.off;

  return (
    <SafeAreaView style={[styles.screen, { backgroundColor: colors.background }]}>
      <Text style={[styles.title, { color: colors.text }]}>Ad Blocker</Text>

      <View style={styles.center}>
        <Pressable
          accessibilityRole="switch"
          accessibilityState={{ checked: running, busy }}
          accessibilityLabel="Ad blocking"
          disabled={busy}
          onPress={toggle}
          style={({ pressed }) => [
            styles.button,
            { backgroundColor: accent, opacity: pressed ? 0.85 : 1 },
          ]}
        >
          {busy ? (
            <ActivityIndicator color={colors.buttonText} size="large" />
          ) : (
            <Text style={[styles.buttonText, { color: colors.buttonText }]}>
              {running ? 'ON' : 'OFF'}
            </Text>
          )}
        </Pressable>

        <Text style={[styles.status, { color: colors.text }]}>
          {running ? 'Blocking ads' : 'Not blocking'}
        </Text>
        <Text style={[styles.hint, { color: colors.muted }]}>
          {running
            ? 'Ads are blocked in all apps and browsers. A key icon shows while it is on.'
            : 'Tap to block ads across your phone using a local VPN. Your traffic stays on this device.'}
        </Text>
        {error ? (
          <Text style={[styles.hint, { color: colors.error }]}>{error}</Text>
        ) : null}
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  screen: {
    flex: 1,
    paddingHorizontal: 24,
  },
  title: {
    fontSize: 28,
    fontWeight: '700',
    marginTop: 24,
  },
  center: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 16,
    paddingBottom: 64,
  },
  button: {
    width: 180,
    height: 180,
    borderRadius: 90,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 4,
  },
  buttonText: {
    fontSize: 40,
    fontWeight: '800',
    letterSpacing: 2,
  },
  status: {
    fontSize: 22,
    fontWeight: '600',
    marginTop: 8,
  },
  hint: {
    fontSize: 15,
    lineHeight: 21,
    textAlign: 'center',
    maxWidth: 320,
  },
});

export default App;
