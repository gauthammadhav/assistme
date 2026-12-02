import React, { useCallback, useEffect, useState } from 'react';
import {
  AppState,
  Platform,
  Pressable,
  SafeAreaView,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { AssistMeBridge, AssistantStatus } from './src/native/AssistMeBridge';
import { Colors } from './src/theme/colors';
import { VoiceAssistantPanel } from './src/voice/VoiceAssistantPanel';

const INITIAL_STATUS: AssistantStatus = {
  assistantEnabled: false,
  phonePermissionGranted: false,
  accessibilityEnabled: false,
  guidanceVisible: false,
  messageCardVisible: false,
};

export default function App() {
  const [activeTab, setActiveTab] = useState<'companion' | 'voice'>('companion');
  const [status, setStatus] = useState<AssistantStatus>(INITIAL_STATUS);
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [feedbackBanner, setFeedbackBanner] = useState<string | null>(null);

  const refreshStatus = useCallback(async () => {
    try {
      const next = await AssistMeBridge.getStatus();
      setStatus(next);
    } catch {
      // Native bridge unavailable in non-dev-client preview
    }
  }, []);

  useEffect(() => {
    refreshStatus();
    const unsubscribe = AssistMeBridge.subscribeToStatus((next) => {
      setStatus(next);
    });
    const appStateSub = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        refreshStatus();
      }
    });
    return () => {
      unsubscribe();
      appStateSub.remove();
    };
  }, [refreshStatus]);

  const allPermissionsReady =
    status.phonePermissionGranted && status.accessibilityEnabled;

  const handleStart = async () => {
    if (!allPermissionsReady) {
      setFeedbackBanner('Please turn on both permissions below before starting.');
      return;
    }
    setFeedbackBanner(null);
    setBusyAction('start');
    try {
      const next = await AssistMeBridge.startAssistant();
      setStatus(next);
    } finally {
      setBusyAction(null);
    }
  };

  const handleStop = async () => {
    setFeedbackBanner(null);
    setBusyAction('stop');
    try {
      const next = await AssistMeBridge.stopAssistant();
      setStatus(next);
    } finally {
      setBusyAction(null);
    }
  };

  const handlePhonePermission = async () => {
    setFeedbackBanner(null);
    await AssistMeBridge.requestPhonePermission();
    await refreshStatus();
  };

  const handleAccessibilitySettings = async () => {
    setFeedbackBanner(null);
    await AssistMeBridge.openAccessibilitySettings();
  };

  const handlePreviewHand = async () => {
    if (!status.accessibilityEnabled) {
      setFeedbackBanner('Turn on Screen Helper Access first to preview the guiding hand.');
      return;
    }
    setFeedbackBanner(null);
    await AssistMeBridge.previewGuidance();
  };

  const handlePreviewMessageCard = async () => {
    if (!status.accessibilityEnabled) {
      setFeedbackBanner('Turn on Screen Helper Access first to preview the message check card.');
      return;
    }
    setFeedbackBanner(null);
    await AssistMeBridge.previewMessageCard();
  };

  const topSafePadding =
    Platform.OS === 'android' ? (StatusBar.currentHeight ?? 24) + 12 : 16;

  return (
    <SafeAreaView style={styles.safeArea}>
      <StatusBar barStyle="dark-content" />
      <ScrollView
        contentContainerStyle={[
          styles.container,
          { paddingTop: topSafePadding },
        ]}
        showsVerticalScrollIndicator={false}
      >
        {/* 1. Application Identity */}
        <View style={styles.headerCard}>
          <View style={styles.brandBadge}>
            <Text style={styles.brandBadgeEmoji} accessibilityLabel="AssistMe Companion">
              🤝
            </Text>
          </View>
          <View style={styles.headerTextWrap}>
            <Text style={styles.appTitle}>AssistMe</Text>
            <Text style={styles.appSubtitle}>
              Your friendly call, message &amp; voice helper
            </Text>
          </View>
        </View>

        {/* Feature Mode Switcher */}
        <View style={styles.tabRow}>
          <Pressable
            onPress={() => setActiveTab('companion')}
            accessibilityRole="tab"
            accessibilityState={{ selected: activeTab === 'companion' }}
            style={[
              styles.tabButton,
              activeTab === 'companion' && styles.tabButtonActive,
            ]}
          >
            <Text
              style={[
                styles.tabButtonText,
                activeTab === 'companion' && styles.tabButtonTextActive,
              ]}
            >
              📞  Call &amp; SMS
            </Text>
          </Pressable>

          <Pressable
            onPress={() => setActiveTab('voice')}
            accessibilityRole="tab"
            accessibilityState={{ selected: activeTab === 'voice' }}
            style={[
              styles.tabButton,
              activeTab === 'voice' && styles.tabButtonActive,
            ]}
          >
            <Text
              style={[
                styles.tabButtonText,
                activeTab === 'voice' && styles.tabButtonTextActive,
              ]}
            >
              🎙️  Voice Helper
            </Text>
          </Pressable>
        </View>

        {activeTab === 'voice' ? (
          <VoiceAssistantPanel />
        ) : (
          <>
            {/* 2. Assistant Status */}
        <View
          style={[
            styles.statusCard,
            status.assistantEnabled ? styles.statusCardActive : styles.statusCardInactive,
          ]}
          accessible
          accessibilityRole="summary"
        >
          <View style={styles.statusHeaderRow}>
            <View
              style={[
                styles.statusIconCircle,
                status.assistantEnabled
                  ? styles.statusIconActive
                  : styles.statusIconInactive,
              ]}
            >
              <Text style={styles.statusIconText}>
                {status.assistantEnabled ? '✓' : '❚❚'}
              </Text>
            </View>
            <View style={styles.statusTitleWrap}>
              <Text style={styles.statusLabel}>ASSISTANT STATUS</Text>
              <Text
                style={[
                  styles.statusTitle,
                  status.assistantEnabled
                    ? styles.statusTitleActive
                    : styles.statusTitleInactive,
                ]}
              >
                {status.assistantEnabled ? 'Assistance is ON' : 'Assistance is OFF'}
              </Text>
            </View>
          </View>

          <Text style={styles.statusDescription}>
            {status.assistantEnabled
              ? 'Call help is active, and you can long-press any text in Google Messages to check if it is important or suspicious.'
              : 'Tap Start Assistance below to get help with incoming calls and checking text messages in Google Messages.'}
          </Text>
        </View>

        {/* Error / Warning Notice (Red + Icon + Text, never color alone) */}
        {feedbackBanner ? (
          <View style={styles.warningBanner} accessibilityRole="alert">
            <View style={styles.warningIconBox}>
              <Text style={styles.warningIconText}>!</Text>
            </View>
            <Text style={styles.warningBannerText}>{feedbackBanner}</Text>
          </View>
        ) : null}

        {/* 3 & 4. Primary Start / Stop Controls */}
        <View style={styles.actionsSection}>
          <Pressable
            onPress={handleStart}
            disabled={status.assistantEnabled || busyAction !== null}
            accessibilityRole="button"
            accessibilityLabel="Start Assistance"
            style={({ pressed }) => [
              styles.actionButton,
              status.assistantEnabled
                ? styles.actionButtonDisabled
                : styles.startButton,
              pressed && !status.assistantEnabled && styles.startButtonPressed,
            ]}
          >
            <Text
              style={[
                styles.actionButtonIcon,
                status.assistantEnabled && styles.actionButtonTextDisabled,
              ]}
            >
              ▶
            </Text>
            <Text
              style={[
                styles.actionButtonText,
                status.assistantEnabled && styles.actionButtonTextDisabled,
              ]}
            >
              {status.assistantEnabled ? 'Assistance Running' : 'Start Assistance'}
            </Text>
          </Pressable>

          <Pressable
            onPress={handleStop}
            disabled={!status.assistantEnabled || busyAction !== null}
            accessibilityRole="button"
            accessibilityLabel="Stop Assistance"
            style={({ pressed }) => [
              styles.actionButton,
              !status.assistantEnabled
                ? styles.actionButtonDisabled
                : styles.stopButton,
              pressed && status.assistantEnabled && styles.stopButtonPressed,
            ]}
          >
            <Text
              style={[
                styles.actionButtonIcon,
                !status.assistantEnabled && styles.actionButtonTextDisabled,
              ]}
            >
              ■
            </Text>
            <Text
              style={[
                styles.actionButtonText,
                !status.assistantEnabled && styles.actionButtonTextDisabled,
              ]}
            >
              Stop Assistance
            </Text>
          </Pressable>
        </View>

        {/* 5. Permission Status */}
        <View style={styles.permissionsCard}>
          <Text style={styles.sectionTitle}>Permissions Needed</Text>
          <Text style={styles.sectionSubtitle}>
            Both permissions must be Ready so AssistMe can help during a call.
          </Text>

          <PermissionRow
            title="Phone Call Access"
            description="Lets AssistMe know when a phone call is ringing."
            granted={status.phonePermissionGranted}
            actionLabel="Allow Access"
            onPress={handlePhonePermission}
          />

          <View style={styles.rowDivider} />

          <PermissionRow
            title="Screen Helper Access"
            description="Lets AssistMe show call guidance and check long-pressed messages over Google Messages on your device."
            granted={status.accessibilityEnabled}
            actionLabel="Open Settings"
            onPress={handleAccessibilitySettings}
          />
        </View>

        {/* Optional Gentle Previews */}
        <Pressable
          onPress={handlePreviewHand}
          accessibilityRole="button"
          accessibilityLabel="Preview Guiding Hand"
          style={({ pressed }) => [
            styles.previewButton,
            pressed && styles.previewButtonPressed,
          ]}
        >
          <Text style={styles.previewButtonText}>
            👆  See How the Guiding Hand Looks
          </Text>
        </Pressable>

        <Pressable
          onPress={handlePreviewMessageCard}
          accessibilityRole="button"
          accessibilityLabel="Preview Message Check Card"
          style={({ pressed }) => [
            styles.previewButton,
            pressed && styles.previewButtonPressed,
          ]}
        >
          <Text style={styles.previewButtonText}>
            💬  See How Message Check Looks
          </Text>
        </Pressable>
          </>
        )}
      </ScrollView>
    </SafeAreaView>
  );
}

interface PermissionRowProps {
  title: string;
  description: string;
  granted: boolean;
  actionLabel: string;
  onPress: () => void;
}

function PermissionRow({
  title,
  description,
  granted,
  actionLabel,
  onPress,
}: PermissionRowProps) {
  return (
    <View style={styles.permissionRow}>
      <View style={styles.permissionTopRow}>
        <Text style={styles.permissionTitle}>{title}</Text>
        <View
          style={[
            styles.badge,
            granted ? styles.badgeSuccess : styles.badgeWarning,
          ]}
        >
          <Text
            style={[
              styles.badgeText,
              granted ? styles.badgeTextSuccess : styles.badgeTextWarning,
            ]}
          >
            {granted ? '✓ Ready' : '! Needed'}
          </Text>
        </View>
      </View>

      <Text style={styles.permissionDesc}>{description}</Text>

      {!granted ? (
        <Pressable
          onPress={onPress}
          accessibilityRole="button"
          accessibilityLabel={`${actionLabel} for ${title}`}
          style={({ pressed }) => [
            styles.permissionActionBtn,
            pressed && styles.permissionActionBtnPressed,
          ]}
        >
          <Text style={styles.permissionActionText}>{actionLabel}</Text>
        </Pressable>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: Colors.background,
  },
  container: {
    paddingHorizontal: 20,
    paddingBottom: 32,
    gap: 18,
  },
  headerCard: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: Colors.brandTint,
    borderColor: Colors.brandBorder,
    borderWidth: 1.5,
    borderRadius: 20,
    padding: 18,
    gap: 14,
  },
  brandBadge: {
    width: 58,
    height: 58,
    borderRadius: 16,
    backgroundColor: Colors.brandPrimary,
    alignItems: 'center',
    justifyContent: 'center',
  },
  brandBadgeEmoji: {
    fontSize: 28,
  },
  headerTextWrap: {
    flex: 1,
  },
  appTitle: {
    fontSize: 28,
    fontWeight: '800',
    color: Colors.brandPrimary,
    letterSpacing: -0.3,
  },
  appSubtitle: {
    marginTop: 2,
    fontSize: 16,
    fontWeight: '500',
    color: Colors.textSecondary,
  },
  statusCard: {
    borderRadius: 20,
    borderWidth: 2,
    padding: 18,
    gap: 12,
  },
  statusCardActive: {
    backgroundColor: Colors.successSurface,
    borderColor: Colors.successBorder,
  },
  statusCardInactive: {
    backgroundColor: Colors.surface,
    borderColor: Colors.surfaceBorder,
  },
  statusHeaderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
  },
  statusIconCircle: {
    width: 46,
    height: 46,
    borderRadius: 23,
    alignItems: 'center',
    justifyContent: 'center',
  },
  statusIconActive: {
    backgroundColor: Colors.success,
  },
  statusIconInactive: {
    backgroundColor: Colors.brandPrimary,
  },
  statusIconText: {
    color: Colors.textOnColor,
    fontSize: 18,
    fontWeight: '800',
  },
  statusTitleWrap: {
    flex: 1,
  },
  statusLabel: {
    fontSize: 12,
    fontWeight: '700',
    letterSpacing: 0.8,
    color: Colors.textSecondary,
  },
  statusTitle: {
    fontSize: 23,
    fontWeight: '800',
    marginTop: 2,
  },
  statusTitleActive: {
    color: Colors.success,
  },
  statusTitleInactive: {
    color: Colors.textPrimary,
  },
  statusDescription: {
    fontSize: 16,
    lineHeight: 24,
    color: Colors.textPrimary,
  },
  warningBanner: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: Colors.warningSurface,
    borderColor: Colors.warningBorder,
    borderWidth: 1.5,
    borderRadius: 16,
    padding: 14,
    gap: 12,
  },
  warningIconBox: {
    width: 30,
    height: 30,
    borderRadius: 15,
    backgroundColor: Colors.warning,
    alignItems: 'center',
    justifyContent: 'center',
  },
  warningIconText: {
    color: Colors.textOnColor,
    fontSize: 18,
    fontWeight: '900',
  },
  warningBannerText: {
    flex: 1,
    fontSize: 16,
    fontWeight: '600',
    color: Colors.warning,
    lineHeight: 22,
  },
  actionsSection: {
    gap: 12,
  },
  actionButton: {
    minHeight: 64,
    borderRadius: 18,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 20,
    gap: 12,
    elevation: 2,
  },
  startButton: {
    backgroundColor: Colors.primaryAction,
  },
  startButtonPressed: {
    backgroundColor: Colors.primaryActionPressed,
  },
  stopButton: {
    backgroundColor: Colors.warning,
  },
  stopButtonPressed: {
    backgroundColor: '#991B1B',
  },
  actionButtonDisabled: {
    backgroundColor: Colors.disabledBg,
    elevation: 0,
  },
  actionButtonIcon: {
    fontSize: 18,
    color: Colors.textOnColor,
    fontWeight: '800',
  },
  actionButtonText: {
    fontSize: 20,
    fontWeight: '800',
    color: Colors.textOnColor,
  },
  actionButtonTextDisabled: {
    color: Colors.disabledText,
  },
  permissionsCard: {
    backgroundColor: Colors.surface,
    borderColor: Colors.surfaceBorder,
    borderWidth: 1.5,
    borderRadius: 20,
    padding: 18,
    gap: 12,
  },
  sectionTitle: {
    fontSize: 20,
    fontWeight: '800',
    color: Colors.brandPrimary,
  },
  sectionSubtitle: {
    fontSize: 15,
    lineHeight: 22,
    color: Colors.textSecondary,
  },
  rowDivider: {
    height: 1,
    backgroundColor: Colors.surfaceBorder,
    marginVertical: 4,
  },
  permissionRow: {
    gap: 8,
    paddingVertical: 4,
  },
  permissionTopRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
  },
  permissionTitle: {
    flex: 1,
    fontSize: 18,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  badge: {
    borderRadius: 999,
    paddingHorizontal: 12,
    paddingVertical: 5,
    borderWidth: 1,
  },
  badgeSuccess: {
    backgroundColor: Colors.successSurface,
    borderColor: Colors.successBorder,
  },
  badgeWarning: {
    backgroundColor: Colors.warningSurface,
    borderColor: Colors.warningBorder,
  },
  badgeText: {
    fontSize: 14,
    fontWeight: '700',
  },
  badgeTextSuccess: {
    color: Colors.success,
  },
  badgeTextWarning: {
    color: Colors.warning,
  },
  permissionDesc: {
    fontSize: 15,
    lineHeight: 22,
    color: Colors.textSecondary,
  },
  permissionActionBtn: {
    marginTop: 4,
    minHeight: 50,
    borderRadius: 14,
    backgroundColor: Colors.brandPrimary,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 16,
  },
  permissionActionBtnPressed: {
    backgroundColor: '#0F2944',
  },
  permissionActionText: {
    fontSize: 17,
    fontWeight: '700',
    color: Colors.textOnColor,
  },
  previewButton: {
    minHeight: 54,
    borderRadius: 16,
    borderWidth: 2,
    borderColor: Colors.brandPrimary,
    backgroundColor: Colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 16,
  },
  previewButtonPressed: {
    backgroundColor: Colors.brandTint,
  },
  previewButtonText: {
    fontSize: 17,
    fontWeight: '700',
    color: Colors.brandPrimary,
  },
  tabRow: {
    flexDirection: 'row',
    gap: 10,
  },
  tabButton: {
    flex: 1,
    minHeight: 52,
    borderRadius: 16,
    borderWidth: 1.5,
    borderColor: Colors.surfaceBorder,
    backgroundColor: Colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 12,
  },
  tabButtonActive: {
    backgroundColor: Colors.brandPrimary,
    borderColor: Colors.brandPrimary,
  },
  tabButtonText: {
    fontSize: 16,
    fontWeight: '800',
    color: Colors.textPrimary,
  },
  tabButtonTextActive: {
    color: Colors.textOnColor,
  },
});
