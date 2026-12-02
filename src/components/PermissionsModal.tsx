import React, { useState } from 'react';
import {
  Linking,
  Modal,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { AssistMeBridge, AssistantStatus } from '../native/AssistMeBridge';
import { VoiceAssistantBridge } from '../native/VoiceAssistantBridge';
import { Colors } from '../theme/colors';

interface PermissionsModalProps {
  visible: boolean;
  onClose: () => void;
  status: AssistantStatus;
  micGranted: boolean;
  bluetoothGranted: boolean;
  writeSettingsGranted: boolean;
  onRefreshAll: () => Promise<void>;
  backendUrl: string;
  onChangeBackendUrl: (url: string) => void;
  sttMode: 'codemix' | 'transcribe';
  onChangeSttMode: (mode: 'codemix' | 'transcribe') => void;
  checkingHealth: boolean;
  healthStatus: string | null;
  onCheckServer: () => Promise<void>;
}

interface PermissionItemRowProps {
  title: string;
  description: string;
  granted: boolean;
  actionLabel: string;
  onPress: () => void;
}

function PermissionItemRow({
  title,
  description,
  granted,
  actionLabel,
  onPress,
}: PermissionItemRowProps) {
  return (
    <View style={styles.permRow}>
      <View style={styles.permTextCol}>
        <View style={styles.permTitleRow}>
          <Text style={styles.permTitle}>{title}</Text>
          <View style={[styles.badge, granted ? styles.badgeOk : styles.badgeNeed]}>
            <Text style={[styles.badgeText, granted ? styles.badgeTextOk : styles.badgeTextNeed]}>
              {granted ? '✓ Ready' : 'Needed'}
            </Text>
          </View>
        </View>
        <Text style={styles.permDesc}>{description}</Text>
      </View>

      <Pressable
        onPress={onPress}
        accessibilityRole="button"
        accessibilityLabel={`${actionLabel} for ${title}`}
        style={({ pressed }) => [
          styles.permBtn,
          granted ? styles.permBtnMuted : styles.permBtnPrimary,
          pressed && styles.permBtnPressed,
        ]}
      >
        <Text style={[styles.permBtnText, granted && styles.permBtnTextMuted]}>
          {granted ? 'Settings' : actionLabel}
        </Text>
      </Pressable>
    </View>
  );
}

export function PermissionsModal({
  visible,
  onClose,
  status,
  micGranted,
  bluetoothGranted,
  writeSettingsGranted,
  onRefreshAll,
  backendUrl,
  onChangeBackendUrl,
  sttMode,
  onChangeSttMode,
  checkingHealth,
  healthStatus,
  onCheckServer,
}: PermissionsModalProps) {
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [previewNotice, setPreviewNotice] = useState<string | null>(null);

  const readyCount = [
    status.accessibilityEnabled,
    status.phonePermissionGranted,
    micGranted,
    bluetoothGranted,
    writeSettingsGranted,
  ].filter(Boolean).length;

  const handleAccessibility = async () => {
    setPreviewNotice(null);
    await AssistMeBridge.openAccessibilitySettings();
  };

  const handlePhone = async () => {
    setPreviewNotice(null);
    await AssistMeBridge.requestPhonePermission();
    await onRefreshAll();
  };

  const handleMic = async () => {
    setPreviewNotice(null);
    await VoiceAssistantBridge.requestMicrophonePermission();
    await onRefreshAll();
  };

  const handleBluetooth = async () => {
    setPreviewNotice(null);
    await VoiceAssistantBridge.requestBluetoothPermission();
    await onRefreshAll();
  };

  const handleWriteSettings = async () => {
    setPreviewNotice(null);
    await VoiceAssistantBridge.openWriteSettingsPermission();
  };

  const handleOpenAppSettings = async () => {
    setPreviewNotice(null);
    await Linking.openSettings();
  };

  const handlePreviewHand = async () => {
    if (!status.accessibilityEnabled) {
      setPreviewNotice('Turn on Screen & Hover Access first to preview the guiding hand.');
      return;
    }
    setPreviewNotice(null);
    await AssistMeBridge.previewGuidance();
  };

  const handlePreviewMessageCard = async () => {
    if (!status.accessibilityEnabled) {
      setPreviewNotice('Turn on Screen & Hover Access first to preview the message card.');
      return;
    }
    setPreviewNotice(null);
    await AssistMeBridge.previewMessageCard();
  };

  return (
    <Modal
      visible={visible}
      animationType="slide"
      transparent
      onRequestClose={onClose}
    >
      <View style={styles.backdrop}>
        <Pressable style={styles.backdropDismiss} onPress={onClose} />
        <View style={styles.sheet}>
          <View style={styles.handle} />

          <View style={styles.sheetHeader}>
            <View>
              <Text style={styles.sheetTitle}>Permissions &amp; Setup</Text>
              <Text style={styles.sheetSubtitle}>
                {readyCount} of 5 permissions ready
              </Text>
            </View>
            <Pressable
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close Permissions"
              style={({ pressed }) => [styles.closeBtn, pressed && styles.closeBtnPressed]}
            >
              <Text style={styles.closeBtnText}>Done</Text>
            </Pressable>
          </View>

          <ScrollView
            style={styles.scroll}
            contentContainerStyle={styles.scrollContent}
            showsVerticalScrollIndicator={false}
          >
            <Text style={styles.groupLabel}>REQUIRED FOR ASSISTANCE</Text>
            <View style={styles.card}>
              <PermissionItemRow
                title="Screen & Hover Access (Accessibility)"
                description="Shows the guiding hand and message check card over other apps."
                granted={status.accessibilityEnabled}
                actionLabel="Enable"
                onPress={() => void handleAccessibility()}
              />
              <View style={styles.divider} />
              <PermissionItemRow
                title="Phone Call Access"
                description="Detects incoming calls so AssistMe can guide you."
                granted={status.phonePermissionGranted}
                actionLabel="Allow"
                onPress={() => void handlePhone()}
              />
            </View>

            <Text style={styles.groupLabel}>VOICE &amp; DEVICE CONTROLS</Text>
            <View style={styles.card}>
              <PermissionItemRow
                title="Microphone"
                description="Lets you speak Malayalam commands when you tap the mic."
                granted={micGranted}
                actionLabel="Allow"
                onPress={() => void handleMic()}
              />
              <View style={styles.divider} />
              <PermissionItemRow
                title="Bluetooth Access"
                description="Lets voice commands toggle Bluetooth on or off."
                granted={bluetoothGranted}
                actionLabel="Allow"
                onPress={() => void handleBluetooth()}
              />
              <View style={styles.divider} />
              <PermissionItemRow
                title="Modify System Settings"
                description="Lets voice commands adjust screen brightness."
                granted={writeSettingsGranted}
                actionLabel="Allow"
                onPress={() => void handleWriteSettings()}
              />
            </View>

            <Pressable
              onPress={() => void handleOpenAppSettings()}
              accessibilityRole="button"
              style={({ pressed }) => [
                styles.systemLinkBtn,
                pressed && styles.systemLinkBtnPressed,
              ]}
            >
              <View style={styles.systemLinkTextWrap}>
                <Text style={styles.systemLinkTitle}>Open Android App Settings</Text>
                <Text style={styles.systemLinkSub}>
                  Manage Display Over Other Apps, Notifications &amp; App Permissions
                </Text>
              </View>
              <Text style={styles.chevron}>›</Text>
            </Pressable>

            <Pressable
              onPress={() => setShowAdvanced((v) => !v)}
              style={styles.advancedToggle}
            >
              <Text style={styles.advancedToggleText}>
                {showAdvanced ? '▲ Hide Server & Previews' : '▼ Server Settings & Previews'}
              </Text>
            </Pressable>

            {showAdvanced ? (
              <View style={styles.advancedCard}>
                {previewNotice ? (
                  <Text style={styles.previewNotice}>{previewNotice}</Text>
                ) : null}

                <View style={styles.previewRow}>
                  <Pressable
                    onPress={() => void handlePreviewHand()}
                    style={({ pressed }) => [
                      styles.previewBtn,
                      pressed && styles.previewBtnPressed,
                    ]}
                  >
                    <Text style={styles.previewBtnText}>👆 Preview Hand</Text>
                  </Pressable>
                  <Pressable
                    onPress={() => void handlePreviewMessageCard()}
                    style={({ pressed }) => [
                      styles.previewBtn,
                      pressed && styles.previewBtnPressed,
                    ]}
                  >
                    <Text style={styles.previewBtnText}>💬 Preview SMS Card</Text>
                  </Pressable>
                </View>

                <Text style={styles.inputLabel}>Voice Server URL</Text>
                <TextInput
                  value={backendUrl}
                  onChangeText={onChangeBackendUrl}
                  autoCapitalize="none"
                  autoCorrect={false}
                  placeholder="http://127.0.0.1:8000"
                  style={styles.urlInput}
                />
                <Text style={styles.helperHint}>
                  USB: adb reverse tcp:8000 tcp:8000 · Wi-Fi: http://YOUR_PC_IP:8000
                </Text>

                <View style={styles.sttRow}>
                  <Text style={styles.inputLabel}>STT Mode:</Text>
                  {(['codemix', 'transcribe'] as const).map((mode) => (
                    <Pressable
                      key={mode}
                      onPress={() => onChangeSttMode(mode)}
                      style={[
                        styles.modeChip,
                        sttMode === mode && styles.modeChipActive,
                      ]}
                    >
                      <Text
                        style={[
                          styles.modeChipText,
                          sttMode === mode && styles.modeChipTextActive,
                        ]}
                      >
                        {mode}
                      </Text>
                    </Pressable>
                  ))}
                </View>

                <Pressable
                  onPress={() => void onCheckServer()}
                  disabled={checkingHealth}
                  style={({ pressed }) => [
                    styles.checkBtn,
                    pressed && styles.checkBtnPressed,
                  ]}
                >
                  <Text style={styles.checkBtnText}>
                    {checkingHealth ? 'Checking...' : 'Check Server Connection'}
                  </Text>
                </Pressable>

                {healthStatus ? (
                  <Text style={styles.healthText}>{healthStatus}</Text>
                ) : null}
              </View>
            ) : null}
          </ScrollView>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    flex: 1,
    backgroundColor: 'rgba(11, 34, 78, 0.36)',
    justifyContent: 'flex-end',
  },
  backdropDismiss: {
    flex: 1,
  },
  sheet: {
    maxHeight: '88%',
    backgroundColor: Colors.background,
    borderTopLeftRadius: 28,
    borderTopRightRadius: 28,
    paddingTop: 10,
    paddingHorizontal: 20,
    paddingBottom: 24,
  },
  handle: {
    alignSelf: 'center',
    width: 40,
    height: 4,
    borderRadius: 2,
    backgroundColor: '#CBD5E1',
    marginBottom: 14,
  },
  sheetHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 14,
  },
  sheetTitle: {
    fontSize: 21,
    fontWeight: '800',
    color: Colors.brandPrimary,
  },
  sheetSubtitle: {
    fontSize: 13,
    fontWeight: '600',
    color: Colors.textSecondary,
    marginTop: 2,
  },
  closeBtn: {
    backgroundColor: Colors.brandPrimary,
    borderRadius: 999,
    paddingHorizontal: 16,
    paddingVertical: 8,
  },
  closeBtnPressed: {
    backgroundColor: Colors.brandPrimaryPressed,
  },
  closeBtnText: {
    color: Colors.textOnColor,
    fontSize: 14,
    fontWeight: '700',
  },
  scroll: {
    flexGrow: 0,
  },
  scrollContent: {
    paddingBottom: 16,
    gap: 12,
  },
  groupLabel: {
    fontSize: 11,
    fontWeight: '800',
    letterSpacing: 0.9,
    color: Colors.textMuted,
    marginTop: 4,
    marginLeft: 4,
  },
  card: {
    backgroundColor: Colors.surface,
    borderRadius: 20,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingHorizontal: 16,
    paddingVertical: 6,
  },
  divider: {
    height: 1,
    backgroundColor: Colors.surfaceBorder,
  },
  permRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingVertical: 12,
    gap: 12,
  },
  permTextCol: {
    flex: 1,
    gap: 3,
  },
  permTitleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    flexWrap: 'wrap',
    gap: 8,
  },
  permTitle: {
    fontSize: 15,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  permDesc: {
    fontSize: 13,
    color: Colors.textSecondary,
    lineHeight: 18,
  },
  badge: {
    borderRadius: 999,
    paddingHorizontal: 8,
    paddingVertical: 2,
  },
  badgeOk: {
    backgroundColor: Colors.successSurface,
  },
  badgeNeed: {
    backgroundColor: Colors.attentionBg,
  },
  badgeText: {
    fontSize: 11,
    fontWeight: '800',
  },
  badgeTextOk: {
    color: Colors.success,
  },
  badgeTextNeed: {
    color: Colors.attentionText,
  },
  permBtn: {
    borderRadius: 999,
    paddingHorizontal: 14,
    paddingVertical: 8,
    minWidth: 78,
    alignItems: 'center',
  },
  permBtnPrimary: {
    backgroundColor: Colors.brandPrimary,
  },
  permBtnMuted: {
    backgroundColor: Colors.surfaceMuted,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
  },
  permBtnPressed: {
    opacity: 0.85,
  },
  permBtnText: {
    color: Colors.textOnColor,
    fontSize: 13,
    fontWeight: '700',
  },
  permBtnTextMuted: {
    color: Colors.textSecondary,
  },
  systemLinkBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    backgroundColor: Colors.surface,
    borderRadius: 18,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingHorizontal: 16,
    paddingVertical: 14,
    gap: 10,
  },
  systemLinkBtnPressed: {
    backgroundColor: Colors.surfaceMuted,
  },
  systemLinkTextWrap: {
    flex: 1,
    gap: 2,
  },
  systemLinkTitle: {
    fontSize: 15,
    fontWeight: '700',
    color: Colors.brandPrimary,
  },
  systemLinkSub: {
    fontSize: 12,
    color: Colors.textSecondary,
  },
  chevron: {
    fontSize: 24,
    fontWeight: '600',
    color: Colors.textMuted,
    lineHeight: 24,
  },
  advancedToggle: {
    paddingVertical: 6,
    alignItems: 'center',
  },
  advancedToggleText: {
    fontSize: 13,
    fontWeight: '700',
    color: Colors.brandSecondary,
  },
  advancedCard: {
    backgroundColor: Colors.surface,
    borderRadius: 18,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    padding: 14,
    gap: 10,
  },
  previewNotice: {
    fontSize: 13,
    fontWeight: '600',
    color: Colors.warning,
  },
  previewRow: {
    flexDirection: 'row',
    gap: 10,
  },
  previewBtn: {
    flex: 1,
    backgroundColor: Colors.surfaceMuted,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingVertical: 10,
    alignItems: 'center',
  },
  previewBtnPressed: {
    backgroundColor: Colors.brandTint,
  },
  previewBtnText: {
    fontSize: 13,
    fontWeight: '700',
    color: Colors.brandPrimary,
  },
  inputLabel: {
    fontSize: 13,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  urlInput: {
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    borderRadius: 12,
    backgroundColor: Colors.surfaceMuted,
    paddingHorizontal: 12,
    paddingVertical: 9,
    fontSize: 14,
    color: Colors.textPrimary,
  },
  helperHint: {
    fontSize: 12,
    color: Colors.textMuted,
  },
  sttRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  modeChip: {
    borderRadius: 999,
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    paddingHorizontal: 12,
    paddingVertical: 5,
    backgroundColor: Colors.surfaceMuted,
  },
  modeChipActive: {
    backgroundColor: Colors.brandPrimary,
    borderColor: Colors.brandPrimary,
  },
  modeChipText: {
    fontSize: 12,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  modeChipTextActive: {
    color: Colors.textOnColor,
  },
  checkBtn: {
    borderRadius: 12,
    backgroundColor: Colors.brandPrimary,
    paddingVertical: 10,
    alignItems: 'center',
  },
  checkBtnPressed: {
    backgroundColor: Colors.brandPrimaryPressed,
  },
  checkBtnText: {
    fontSize: 14,
    fontWeight: '700',
    color: Colors.textOnColor,
  },
  healthText: {
    fontSize: 12,
    fontWeight: '600',
    color: Colors.textSecondary,
  },
});
