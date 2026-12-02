import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Animated,
  AppState,
  Image,
  Platform,
  Pressable,
  SafeAreaView,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import {
  MicGlyph,
  SlidersGlyph,
  StopCircleGlyph,
  WaveformGlyph,
} from './src/components/MinimalIcons';
import { PermissionsModal } from './src/components/PermissionsModal';
import { AssistMeBridge, AssistantStatus } from './src/native/AssistMeBridge';
import { VoiceAssistantBridge } from './src/native/VoiceAssistantBridge';
import { Colors } from './src/theme/colors';
import {
  getVoiceStageLabel,
  useVoiceAssistant,
} from './src/voice/useVoiceAssistant';

const INITIAL_STATUS: AssistantStatus = {
  assistantEnabled: false,
  phonePermissionGranted: false,
  accessibilityEnabled: false,
  guidanceVisible: false,
  messageCardVisible: false,
};

const ASSISTME_LOGO = require('./assets/assistme-logo.png');

export default function App() {
  const [status, setStatus] = useState<AssistantStatus>(INITIAL_STATUS);
  const [busyAction, setBusyAction] = useState<'start' | 'stop' | null>(null);
  const [setupHint, setSetupHint] = useState<string | null>(null);
  const [permissionsOpen, setPermissionsOpen] = useState(false);

  const voice = useVoiceAssistant();
  const haloAnim = useRef(new Animated.Value(0)).current;

  const refreshStatus = useCallback(async () => {
    try {
      const next = await AssistMeBridge.getStatus();
      setStatus(next);
    } catch {
      // Native bridge unavailable outside Android dev-client build
    }
  }, []);

  const refreshAll = useCallback(async () => {
    await Promise.all([refreshStatus(), voice.refreshPermissions()]);
  }, [refreshStatus, voice.refreshPermissions]);

  useEffect(() => {
    void refreshStatus();
    const unsubscribe = AssistMeBridge.subscribeToStatus((next) => {
      setStatus(next);
    });
    const appStateSub = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        void refreshStatus();
      }
    });
    return () => {
      unsubscribe();
      appStateSub.remove();
    };
  }, [refreshStatus]);

  useEffect(() => {
    const activePulse = voice.snapshot.isRecording || voice.snapshot.isPlaying;
    if (!activePulse) {
      haloAnim.stopAnimation();
      haloAnim.setValue(0);
      return;
    }

    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(haloAnim, {
          toValue: 1,
          duration: 850,
          useNativeDriver: true,
        }),
        Animated.timing(haloAnim, {
          toValue: 0,
          duration: 850,
          useNativeDriver: true,
        }),
      ]),
    );
    loop.start();
    return () => loop.stop();
  }, [haloAnim, voice.snapshot.isPlaying, voice.snapshot.isRecording]);

  const requiredPermissionsReady =
    status.phonePermissionGranted && status.accessibilityEnabled;

  useEffect(() => {
    if (requiredPermissionsReady && setupHint) {
      setSetupHint(null);
    }
  }, [requiredPermissionsReady, setupHint]);

  const allCorePermissionsReady =
    requiredPermissionsReady &&
    voice.snapshot.micPermissionGranted &&
    voice.bluetoothGranted &&
    voice.writeSettingsGranted;

  const handleStart = async () => {
    if (!requiredPermissionsReady) {
      setSetupHint('Enable Screen & Hover Access and Phone Call Access to start.');
      setPermissionsOpen(true);
      return;
    }
    setSetupHint(null);
    voice.clearFeedback();
    setBusyAction('start');
    try {
      const next = await AssistMeBridge.startAssistant();
      setStatus(next);
    } finally {
      setBusyAction(null);
    }
  };

  const handleStop = async () => {
    setSetupHint(null);
    setBusyAction('stop');
    try {
      await voice.handleCancel();
      voice.clearFeedback();
      const next = await AssistMeBridge.stopAssistant();
      setStatus(next);
    } finally {
      setBusyAction(null);
    }
  };

  const handleMicPress = () => {
    if (voice.isBusy) return;
    if (voice.snapshot.isRecording) {
      void voice.handleStopAndSend();
    } else if (voice.snapshot.isPlaying) {
      void voice.handleStopPlayback();
    } else {
      void voice.handleStartSpeaking();
    }
  };

  const topSafePadding =
    Platform.OS === 'android' ? (StatusBar.currentHeight ?? 24) + 14 : 16;

  const haloScale = haloAnim.interpolate({
    inputRange: [0, 1],
    outputRange: [1, 1.07],
  });

  const micAccessibilityLabel = voice.snapshot.isRecording
    ? 'Stop recording and send command'
    : voice.snapshot.isPlaying
      ? 'Stop speaking reply'
      : voice.isBusy
        ? 'Processing voice command'
        : 'Tap to speak in Malayalam';

  const activeStatusText = voice.snapshot.isRecording
    ? `Listening... (${voice.recordingSeconds}s)`
    : getVoiceStageLabel(voice.snapshot.state);

  const hasVoiceFeedback = Boolean(
    voice.errorBanner ||
      voice.transcript ||
      voice.responseMl ||
      voice.actionResult?.missing_permission ||
      voice.ttsNotice,
  );

  return (
    <SafeAreaView style={styles.safeArea}>
      <StatusBar barStyle="dark-content" />

      <View style={[styles.screen, { paddingTop: topSafePadding }]}>
        {/* Minimal Centered Logo Header + Easy Permissions Trigger */}
        <View style={styles.headerRow}>
          <View style={styles.headerSideSpacer} />
          <Image
            source={ASSISTME_LOGO}
            style={styles.logoImage}
            resizeMode="contain"
            accessibilityLabel="AssistMe"
          />
          <Pressable
            onPress={() => {
              void refreshAll();
              setPermissionsOpen(true);
            }}
            accessibilityRole="button"
            accessibilityLabel="Permissions and Settings"
            style={({ pressed }) => [
              styles.settingsBtn,
              pressed && styles.settingsBtnPressed,
            ]}
          >
            <SlidersGlyph size={19} color={Colors.brandPrimary} />
            {!allCorePermissionsReady ? (
              <View
                style={[
                  styles.statusDot,
                  !requiredPermissionsReady ? styles.statusDotAlert : styles.statusDotWarn,
                ]}
              />
            ) : null}
          </Pressable>
        </View>

        {/* Main Center Canvas */}
        <ScrollView
          contentContainerStyle={styles.centerScroll}
          showsVerticalScrollIndicator={false}
          bounces={false}
        >
          {!status.assistantEnabled ? (
            <View style={styles.idleWrap}>
              <View style={styles.idleCard}>
                <View style={styles.idleBadgeOuter}>
                  <View style={styles.idleBadgeInner}>
                    <WaveformGlyph color="#FFFFFF" barWidth={2.5} maxHeight={18} gap={2.5} />
                  </View>
                </View>

                <Text style={styles.idleTitle}>How can I help today?</Text>
                <Text style={styles.idleSubtitle}>
                  Tap Start Assistance for automatic call &amp; message help, or speak naturally anytime.
                </Text>
              </View>

              {setupHint ? (
                <Pressable
                  onPress={() => setPermissionsOpen(true)}
                  accessibilityRole="button"
                  style={styles.setupHintBanner}
                >
                  <Text style={styles.setupHintText}>{setupHint}</Text>
                  <Text style={styles.setupHintAction}>Open Permissions ›</Text>
                </Pressable>
              ) : null}
            </View>
          ) : (
            <View style={styles.activeWrap}>
              {/* Huge Centered Mic Orb with Soft Blue Concentric Halos */}
              <View style={styles.micStage}>
                <Animated.View
                  style={[
                    styles.haloOuter,
                    voice.snapshot.isRecording && styles.haloOuterRecording,
                    { transform: [{ scale: haloScale }] },
                  ]}
                >
                  <View
                    style={[
                      styles.haloInner,
                      voice.snapshot.isRecording && styles.haloInnerRecording,
                    ]}
                  >
                    <Pressable
                      onPress={handleMicPress}
                      disabled={voice.isBusy}
                      accessibilityRole="button"
                      accessibilityLabel={micAccessibilityLabel}
                      style={({ pressed }) => [
                        styles.micButton,
                        voice.snapshot.isRecording && styles.micButtonRecording,
                        pressed && !voice.isBusy && styles.micButtonPressed,
                      ]}
                    >
                      {voice.isBusy ? (
                        <ActivityIndicator size="large" color="#FFFFFF" />
                      ) : voice.snapshot.isRecording ? (
                        <View style={styles.stopSquare} />
                      ) : voice.snapshot.isPlaying ? (
                        <WaveformGlyph color="#FFFFFF" barWidth={5} maxHeight={42} gap={5} animated />
                      ) : (
                        <MicGlyph size={54} color="#FFFFFF" />
                      )}
                    </Pressable>
                  </View>
                </Animated.View>
              </View>

              {/* Waveform Bar */}
              <View style={styles.waveWrap}>
                <WaveformGlyph
                  color={voice.snapshot.isRecording ? Colors.warning : Colors.brandPrimary}
                  barWidth={4}
                  maxHeight={26}
                  gap={4}
                  animated={voice.snapshot.isRecording || voice.snapshot.isPlaying}
                />
              </View>

              {/* Clean White Status Pill */}
              <View style={styles.statusPill}>
                <Text
                  style={[
                    styles.statusPillText,
                    voice.snapshot.isRecording && styles.statusPillTextRecording,
                  ]}
                >
                  {activeStatusText}
                </Text>
              </View>

              {voice.snapshot.isRecording || voice.isBusy ? (
                <Pressable
                  onPress={() => void voice.handleCancel()}
                  accessibilityRole="button"
                  accessibilityLabel="Cancel voice request"
                  style={({ pressed }) => [
                    styles.cancelChip,
                    pressed && styles.cancelChipPressed,
                  ]}
                >
                  <Text style={styles.cancelChipText}>Cancel</Text>
                </Pressable>
              ) : (
                <Text style={styles.passiveHint}>
                  Call &amp; message guidance active in background
                </Text>
              )}

              {/* Compact Response / Error Card (only visible after a voice interaction or error) */}
              {hasVoiceFeedback ? (
                <View
                  style={[
                    styles.feedbackCard,
                    voice.errorBanner && styles.feedbackCardError,
                  ]}
                >
                  <View style={styles.feedbackHeader}>
                    <Text style={styles.feedbackTag}>
                      {voice.errorBanner ? 'NOTICE' : 'VOICE REPLY'}
                    </Text>
                    <Pressable
                      onPress={voice.clearFeedback}
                      hitSlop={10}
                      accessibilityRole="button"
                      accessibilityLabel="Dismiss reply"
                    >
                      <Text style={styles.dismissText}>✕</Text>
                    </Pressable>
                  </View>

                  {voice.errorBanner ? (
                    <Text style={styles.errorText}>{voice.errorBanner}</Text>
                  ) : null}

                  {voice.transcript ? (
                    <Text style={styles.transcriptLine}>“{voice.transcript}”</Text>
                  ) : null}

                  {voice.responseMl ? (
                    <Text style={styles.replyLine}>{voice.responseMl}</Text>
                  ) : null}

                  {voice.ttsNotice ? (
                    <Text style={styles.ttsNotice}>{voice.ttsNotice}</Text>
                  ) : null}

                  {voice.actionResult?.missing_permission === 'WRITE_SETTINGS' ? (
                    <Pressable
                      onPress={() => void VoiceAssistantBridge.openWriteSettingsPermission()}
                      style={styles.fixPermBtn}
                    >
                      <Text style={styles.fixPermBtnText}>Allow Modify System Settings</Text>
                    </Pressable>
                  ) : null}

                  {voice.actionResult?.missing_permission === 'BLUETOOTH_CONNECT' ? (
                    <Pressable
                      onPress={() =>
                        void VoiceAssistantBridge.requestBluetoothPermission().then(
                          voice.refreshPermissions,
                        )
                      }
                      style={styles.fixPermBtn}
                    >
                      <Text style={styles.fixPermBtnText}>Allow Bluetooth Access</Text>
                    </Pressable>
                  ) : null}

                  {voice.actionResult?.missing_permission === 'ACCESSIBILITY_SERVICE' ? (
                    <Pressable
                      onPress={() => void AssistMeBridge.openAccessibilitySettings()}
                      style={styles.fixPermBtn}
                    >
                      <Text style={styles.fixPermBtnText}>Enable Screen &amp; Hover Access</Text>
                    </Pressable>
                  ) : null}
                </View>
              ) : null}
            </View>
          )}
        </ScrollView>

        {/* Bottom-Pinned Single Primary Start / Stop CTA */}
        <View style={styles.footer}>
          {!status.assistantEnabled ? (
            <>
              <Pressable
                onPress={() => void handleStart()}
                disabled={busyAction !== null}
                accessibilityRole="button"
                accessibilityLabel="Start Assistance"
                style={({ pressed }) => [
                  styles.ctaButton,
                  styles.startButton,
                  pressed && styles.startButtonPressed,
                ]}
              >
                <MicGlyph size={19} color="#FFFFFF" />
                <Text style={styles.ctaText}>
                  {busyAction === 'start' ? 'Starting...' : 'Start Assistance'}
                </Text>
              </Pressable>
              <Text style={styles.footerCaption}>Call, message &amp; voice mode</Text>
            </>
          ) : (
            <>
              <Pressable
                onPress={() => void handleStop()}
                disabled={busyAction !== null}
                accessibilityRole="button"
                accessibilityLabel="Stop Assistance"
                style={({ pressed }) => [
                  styles.ctaButton,
                  styles.stopButton,
                  pressed && styles.stopButtonPressed,
                ]}
              >
                <StopCircleGlyph size={19} color="#FFFFFF" />
                <Text style={styles.ctaText}>
                  {busyAction === 'stop' ? 'Stopping...' : 'Stop Assistance'}
                </Text>
              </Pressable>
              <Text style={styles.footerCaption}>Tap to end assistance</Text>
            </>
          )}
        </View>
      </View>

      <PermissionsModal
        visible={permissionsOpen}
        onClose={() => setPermissionsOpen(false)}
        status={status}
        micGranted={voice.snapshot.micPermissionGranted}
        bluetoothGranted={voice.bluetoothGranted}
        writeSettingsGranted={voice.writeSettingsGranted}
        onRefreshAll={refreshAll}
        backendUrl={voice.backendUrl}
        onChangeBackendUrl={voice.setBackendUrl}
        sttMode={voice.sttMode}
        onChangeSttMode={voice.setSttMode}
        checkingHealth={voice.checkingHealth}
        healthStatus={voice.healthStatus}
        onCheckServer={voice.handleCheckServer}
      />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: Colors.background,
  },
  screen: {
    flex: 1,
    paddingHorizontal: 22,
    paddingBottom: 22,
  },
  headerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingTop: 8,
    paddingBottom: 6,
  },
  headerSideSpacer: {
    width: 42,
    height: 42,
  },
  logoImage: {
    width: 176,
    height: 34,
  },
  settingsBtn: {
    width: 42,
    height: 42,
    borderRadius: 21,
    backgroundColor: Colors.surface,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 2,
    shadowColor: Colors.brandPrimary,
    shadowOffset: { width: 0, height: 2 },
    shadowOpacity: 0.08,
    shadowRadius: 6,
  },
  settingsBtnPressed: {
    backgroundColor: Colors.brandTint,
  },
  statusDot: {
    position: 'absolute',
    top: 7,
    right: 7,
    width: 9,
    height: 9,
    borderRadius: 4.5,
    borderWidth: 1.5,
    borderColor: '#FFFFFF',
  },
  statusDotAlert: {
    backgroundColor: '#EF4444',
  },
  statusDotWarn: {
    backgroundColor: '#F59E0B',
  },
  centerScroll: {
    flexGrow: 1,
    justifyContent: 'center',
    paddingVertical: 16,
  },
  idleWrap: {
    alignItems: 'center',
    gap: 16,
  },
  idleCard: {
    width: '100%',
    backgroundColor: Colors.surface,
    borderRadius: 24,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingVertical: 30,
    paddingHorizontal: 24,
    alignItems: 'center',
    elevation: 3,
    shadowColor: Colors.brandPrimary,
    shadowOffset: { width: 0, height: 6 },
    shadowOpacity: 0.07,
    shadowRadius: 14,
  },
  idleBadgeOuter: {
    width: 68,
    height: 68,
    borderRadius: 34,
    backgroundColor: Colors.brandTint,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 18,
  },
  idleBadgeInner: {
    width: 50,
    height: 50,
    borderRadius: 25,
    backgroundColor: Colors.brandPrimary,
    alignItems: 'center',
    justifyContent: 'center',
  },
  idleTitle: {
    fontSize: 23,
    fontWeight: '700',
    color: Colors.brandPrimary,
    textAlign: 'center',
    marginBottom: 10,
  },
  idleSubtitle: {
    fontSize: 15,
    lineHeight: 22,
    color: Colors.textSecondary,
    textAlign: 'center',
  },
  setupHintBanner: {
    width: '100%',
    backgroundColor: Colors.warningSurface,
    borderColor: Colors.warningBorder,
    borderWidth: 1,
    borderRadius: 16,
    paddingHorizontal: 16,
    paddingVertical: 12,
    alignItems: 'center',
    gap: 4,
  },
  setupHintText: {
    fontSize: 14,
    fontWeight: '600',
    color: Colors.warning,
    textAlign: 'center',
  },
  setupHintAction: {
    fontSize: 13,
    fontWeight: '800',
    color: Colors.brandPrimary,
  },
  activeWrap: {
    alignItems: 'center',
    gap: 18,
  },
  micStage: {
    alignItems: 'center',
    justifyContent: 'center',
  },
  haloOuter: {
    width: 224,
    height: 224,
    borderRadius: 112,
    backgroundColor: Colors.brandHaloOuter,
    alignItems: 'center',
    justifyContent: 'center',
  },
  haloOuterRecording: {
    backgroundColor: '#FEE2E2',
  },
  haloInner: {
    width: 176,
    height: 176,
    borderRadius: 88,
    backgroundColor: Colors.brandHaloInner,
    alignItems: 'center',
    justifyContent: 'center',
  },
  haloInnerRecording: {
    backgroundColor: '#FECACA',
  },
  micButton: {
    width: 134,
    height: 134,
    borderRadius: 67,
    backgroundColor: Colors.brandPrimary,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 6,
    shadowColor: Colors.brandPrimary,
    shadowOffset: { width: 0, height: 8 },
    shadowOpacity: 0.25,
    shadowRadius: 14,
  },
  micButtonRecording: {
    backgroundColor: Colors.warning,
    shadowColor: Colors.warning,
  },
  micButtonPressed: {
    transform: [{ scale: 0.96 }],
  },
  stopSquare: {
    width: 34,
    height: 34,
    borderRadius: 7,
    backgroundColor: '#FFFFFF',
  },
  waveWrap: {
    height: 28,
    alignItems: 'center',
    justifyContent: 'center',
  },
  statusPill: {
    width: '92%',
    minHeight: 54,
    borderRadius: 27,
    backgroundColor: Colors.surface,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingHorizontal: 22,
    paddingVertical: 12,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 2,
    shadowColor: Colors.brandPrimary,
    shadowOffset: { width: 0, height: 4 },
    shadowOpacity: 0.06,
    shadowRadius: 10,
  },
  statusPillText: {
    fontSize: 17,
    fontWeight: '700',
    color: Colors.brandPrimary,
    textAlign: 'center',
  },
  statusPillTextRecording: {
    color: Colors.warning,
  },
  cancelChip: {
    borderRadius: 999,
    backgroundColor: Colors.surface,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingHorizontal: 18,
    paddingVertical: 7,
  },
  cancelChipPressed: {
    backgroundColor: Colors.surfaceMuted,
  },
  cancelChipText: {
    fontSize: 14,
    fontWeight: '700',
    color: Colors.textSecondary,
  },
  passiveHint: {
    fontSize: 13,
    fontWeight: '500',
    color: Colors.textMuted,
    textAlign: 'center',
  },
  feedbackCard: {
    width: '100%',
    backgroundColor: Colors.surface,
    borderRadius: 18,
    borderWidth: 1,
    borderColor: Colors.brandBorder,
    padding: 14,
    gap: 6,
  },
  feedbackCardError: {
    backgroundColor: Colors.warningSurface,
    borderColor: Colors.warningBorder,
  },
  feedbackHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  feedbackTag: {
    fontSize: 11,
    fontWeight: '800',
    letterSpacing: 0.8,
    color: Colors.textMuted,
  },
  dismissText: {
    fontSize: 15,
    fontWeight: '700',
    color: Colors.textMuted,
  },
  errorText: {
    fontSize: 14,
    fontWeight: '600',
    color: Colors.warning,
    lineHeight: 20,
  },
  transcriptLine: {
    fontSize: 14,
    fontWeight: '600',
    color: Colors.textSecondary,
  },
  replyLine: {
    fontSize: 17,
    fontWeight: '800',
    color: Colors.brandPrimary,
    lineHeight: 24,
  },
  ttsNotice: {
    fontSize: 12,
    fontStyle: 'italic',
    color: Colors.textMuted,
  },
  fixPermBtn: {
    marginTop: 4,
    borderRadius: 12,
    backgroundColor: Colors.brandPrimary,
    paddingVertical: 10,
    paddingHorizontal: 14,
    alignItems: 'center',
  },
  fixPermBtnText: {
    fontSize: 14,
    fontWeight: '700',
    color: '#FFFFFF',
  },
  footer: {
    paddingTop: 10,
    alignItems: 'center',
    gap: 8,
  },
  ctaButton: {
    width: '100%',
    height: 56,
    borderRadius: 28,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 10,
    elevation: 3,
    shadowColor: '#000000',
    shadowOffset: { width: 0, height: 3 },
    shadowOpacity: 0.14,
    shadowRadius: 8,
  },
  startButton: {
    backgroundColor: Colors.startAction,
  },
  startButtonPressed: {
    backgroundColor: Colors.startActionPressed,
  },
  stopButton: {
    backgroundColor: Colors.stopAction,
  },
  stopButtonPressed: {
    backgroundColor: Colors.stopActionPressed,
  },
  ctaText: {
    fontSize: 17,
    fontWeight: '700',
    color: '#FFFFFF',
  },
  footerCaption: {
    fontSize: 13,
    fontWeight: '500',
    color: Colors.textSecondary,
  },
});
