import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  AppState,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { AssistMeBridge } from '../native/AssistMeBridge';
import {
  ActionResult,
  AssistanceMode,
  GuidanceRequest,
  VoiceAssistantBridge,
  VoiceCommandPayload,
  VoiceSessionSnapshot,
  VoiceState,
} from '../native/VoiceAssistantBridge';
import {
  DEFAULT_VOICE_BACKEND_URL,
  normalizeBaseUrl,
  voiceApi,
  VoiceApiError,
} from '../services/voiceApi';
import { Colors } from '../theme/colors';

const INITIAL_SNAPSHOT: VoiceSessionSnapshot = {
  state: 'IDLE',
  sessionId: null,
  isRecording: false,
  isPlaying: false,
  micPermissionGranted: false,
  errorCode: null,
  errorMessageMl: null,
};

const BUSY_STATES: ReadonlySet<VoiceState> = new Set([
  'PROCESSING_AUDIO',
  'TRANSCRIBING',
  'UNDERSTANDING_INTENT',
  'VALIDATING_COMMAND',
  'EXECUTING_ACTION',
  'VERIFYING_ACTION',
  'GENERATING_RESPONSE',
]);

function getStageLabel(state: VoiceState): string {
  switch (state) {
    case 'RECORDING':
      return 'Listening... Tap Stop when done';
    case 'PROCESSING_AUDIO':
      return 'Preparing audio...';
    case 'TRANSCRIBING':
      return 'Understanding Malayalam speech...';
    case 'UNDERSTANDING_INTENT':
      return 'Checking what you asked...';
    case 'VALIDATING_COMMAND':
    case 'EXECUTING_ACTION':
    case 'VERIFYING_ACTION':
      return 'Performing & verifying action...';
    case 'AWAITING_SYSTEM_CONFIRMATION':
      return 'Waiting for system confirmation';
    case 'AWAITING_USER_GUIDANCE':
      return 'Guidance ready';
    case 'AWAITING_CONFIRMATION':
      return 'Waiting for clarification';
    case 'GENERATING_RESPONSE':
      return 'Preparing Malayalam reply...';
    case 'PLAYING_RESPONSE':
      return 'Speaking reply...';
    case 'ERROR':
      return 'Something needs attention';
    case 'CANCELLED':
      return 'Cancelled';
    default:
      return 'Ready for your Malayalam command';
  }
}

export function VoiceAssistantPanel() {
  const [snapshot, setSnapshot] = useState<VoiceSessionSnapshot>(INITIAL_SNAPSHOT);
  const [writeSettingsGranted, setWriteSettingsGranted] = useState(false);
  const [bluetoothGranted, setBluetoothGranted] = useState(false);

  const [backendUrl, setBackendUrl] = useState(DEFAULT_VOICE_BACKEND_URL);
  const [sttMode, setSttMode] = useState<'codemix' | 'transcribe'>('codemix');
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [healthStatus, setHealthStatus] = useState<string | null>(null);
  const [checkingHealth, setCheckingHealth] = useState(false);

  const [transcript, setTranscript] = useState<string | null>(null);
  const [responseMl, setResponseMl] = useState<string | null>(null);
  const [lastMode, setLastMode] = useState<AssistanceMode | null>(null);
  const [actionResult, setActionResult] = useState<ActionResult | null>(null);
  const [guidanceRequest, setGuidanceRequest] = useState<GuidanceRequest | null>(null);
  const [errorBanner, setErrorBanner] = useState<string | null>(null);
  const [errorDetail, setErrorDetail] = useState<string | null>(null);
  const [ttsNotice, setTtsNotice] = useState<string | null>(null);
  const [recordingSeconds, setRecordingSeconds] = useState(0);

  const activeSessionRef = useRef<string | null>(null);
  const cancelledSessionsRef = useRef<Set<string>>(new Set());
  const backendUrlRef = useRef(backendUrl);
  const sttModeRef = useRef(sttMode);

  backendUrlRef.current = backendUrl;
  sttModeRef.current = sttMode;

  const refreshPermissions = useCallback(async () => {
    try {
      const [snap, canWrite, canBt] = await Promise.all([
        VoiceAssistantBridge.getVoiceState(),
        VoiceAssistantBridge.hasWriteSettingsPermission(),
        VoiceAssistantBridge.hasBluetoothPermission(),
      ]);
      setSnapshot(snap);
      setWriteSettingsGranted(canWrite);
      setBluetoothGranted(canBt);
    } catch {
      // Ignore outside Android native runtime
    }
  }, []);

  const isSessionCancelled = useCallback((sessionId: string | null) => {
    if (!sessionId) return false;
    return cancelledSessionsRef.current.has(sessionId);
  }, []);

  const processRecordedAudio = useCallback(
    async (sessionId: string, filePath: string, mimeType: string) => {
      const url = backendUrlRef.current;
      try {
        setTtsNotice(null);

        const stt = await voiceApi.transcribeAudio(
          url,
          filePath,
          mimeType,
          sessionId,
          sttModeRef.current,
        );
        if (isSessionCancelled(sessionId)) return;

        setTranscript(stt.transcript);
        await VoiceAssistantBridge.setSessionState('UNDERSTANDING_INTENT', sessionId);

        const understood = await voiceApi.understandTranscript(url, stt.transcript, sessionId);
        if (isSessionCancelled(sessionId)) return;

        const commandPayload: VoiceCommandPayload = {
          command_id: understood.command_id,
          transcript: understood.transcript,
          language: understood.language,
          intent: understood.intent.intent,
          setting: understood.intent.setting,
          mode: understood.intent.mode,
          action: understood.intent.action,
          action_id: understood.intent.action_id,
          parameters: understood.intent.parameters,
          confidence: understood.intent.confidence,
          requires_confirmation: understood.intent.requires_confirmation,
          clarification_ml: understood.intent.clarification_ml,
          response_ml: understood.response_ml,
        };

        const execution = await VoiceAssistantBridge.executeVoiceCommand(commandPayload, sessionId);
        if (isSessionCancelled(sessionId)) return;

        setLastMode(execution.mode);
        setActionResult(execution.action_result);
        setGuidanceRequest(execution.guidance_request ?? null);

        const replyText =
          execution.action_result.message_ml || understood.response_ml;
        setResponseMl(replyText);

        await refreshPermissions();

        if (replyText) {
          try {
            const tts = await voiceApi.speakMalayalam(url, replyText, sessionId);
            if (isSessionCancelled(sessionId)) return;
            await VoiceAssistantBridge.playBase64Audio(
              tts.audio_base64,
              tts.audio_format,
              sessionId,
            );
          } catch {
            // Text fallback: speech synthesis failure must not fail the completed command.
            if (!isSessionCancelled(sessionId)) {
              setTtsNotice('Voice playback unavailable right now — reply shown as text above.');
              await VoiceAssistantBridge.setSessionState('IDLE', sessionId);
            }
          }
        } else {
          await VoiceAssistantBridge.setSessionState('IDLE', sessionId);
        }
      } catch (err) {
        if (isSessionCancelled(sessionId)) return;
        const msg =
          err instanceof VoiceApiError
            ? err.messageMl
            : err instanceof Error
              ? err.message
              : 'എന്തോ പിശക് സംഭവിച്ചു. ദയവായി വീണ്ടും ശ്രമിക്കൂ.';
        const detail = err instanceof Error && err.message !== msg ? err.message : null;
        setErrorBanner(msg);
        setErrorDetail(detail);
        await VoiceAssistantBridge.setSessionState('ERROR', sessionId, 'PIPELINE_ERROR', msg);
      } finally {
        await VoiceAssistantBridge.cleanupTempAudio(filePath);
        if (activeSessionRef.current === sessionId) {
          activeSessionRef.current = null;
        }
      }
    },
    [isSessionCancelled, refreshPermissions],
  );

  useEffect(() => {
    refreshPermissions();

    const unsubState = VoiceAssistantBridge.subscribeToVoiceState((next) => {
      setSnapshot(next);
      if (next.state === 'ERROR' && next.errorMessageMl) {
        setErrorBanner(next.errorMessageMl);
      }
    });

    const unsubAutoStop = VoiceAssistantBridge.subscribeToAutoStop((event) => {
      if (isSessionCancelled(event.sessionId)) return;
      if (event.success && event.filePath) {
        void processRecordedAudio(
          event.sessionId,
          event.filePath,
          event.mimeType || 'audio/wav',
        );
      } else {
        setErrorBanner(
          event.errorMessageMl || 'ശബ്ദം ഒന്നും കേട്ടില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.',
        );
      }
    });

    const unsubGuidance = VoiceAssistantBridge.subscribeToGuidanceCompleted((event) => {
      if (event.verified) {
        setResponseMl(event.message_ml);
        setActionResult((prev) =>
          prev
            ? {
                ...prev,
                status: 'SUCCESS',
                verified: true,
                message_ml: event.message_ml,
              }
            : prev,
        );
      }
    });

    const appStateSub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active') {
        void refreshPermissions();
      }
    });

    return () => {
      unsubState();
      unsubAutoStop();
      unsubGuidance();
      appStateSub.remove();
      void VoiceAssistantBridge.cancelSession();
    };
  }, [isSessionCancelled, processRecordedAudio, refreshPermissions]);

  useEffect(() => {
    if (!snapshot.isRecording) {
      setRecordingSeconds(0);
      return;
    }
    const startedAt = Date.now();
    const interval = setInterval(() => {
      setRecordingSeconds(Math.floor((Date.now() - startedAt) / 1000));
    }, 300);
    return () => clearInterval(interval);
  }, [snapshot.isRecording]);

  const handleStartSpeaking = async () => {
    setErrorBanner(null);
    setErrorDetail(null);
    setTtsNotice(null);

    if (!VoiceAssistantBridge.isAvailable()) {
      setErrorBanner('Voice Assistant works on the Android app build.');
      return;
    }

    let hasMic = await VoiceAssistantBridge.hasMicrophonePermission();
    if (!hasMic) {
      hasMic = await VoiceAssistantBridge.requestMicrophonePermission();
      await refreshPermissions();
      if (!hasMic) {
        setErrorBanner(
          'മൈക്രോഫോൺ അനുമതി ആവശ്യമാണ്. Please allow Microphone permission to speak.',
        );
        return;
      }
    }

    try {
      setTranscript(null);
      setResponseMl(null);
      setActionResult(null);
      setGuidanceRequest(null);
      setLastMode(null);

      const started = await VoiceAssistantBridge.startRecording(28000);
      activeSessionRef.current = started.sessionId;
      setSnapshot(started);
    } catch (err) {
      const msg =
        err instanceof Error
          ? err.message
          : 'റെക്കോർഡിംഗ് തുടങ്ങാൻ കഴിഞ്ഞില്ല.';
      setErrorBanner(msg);
    }
  };

  const handleStopAndSend = async () => {
    try {
      const recorded = await VoiceAssistantBridge.stopRecording();
      activeSessionRef.current = recorded.sessionId;
      await processRecordedAudio(
        recorded.sessionId,
        recorded.filePath,
        recorded.mimeType,
      );
    } catch (err) {
      const msg =
        err instanceof Error
          ? err.message
          : 'ശബ്ദം ഒന്നും കേട്ടില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.';
      setErrorBanner(msg);
    }
  };

  const handleCancel = async () => {
    const sid = activeSessionRef.current || snapshot.sessionId;
    if (sid) {
      cancelledSessionsRef.current.add(sid);
    }
    activeSessionRef.current = null;
    await VoiceAssistantBridge.cancelSession();
    setErrorBanner(null);
    setErrorDetail(null);
  };

  const handleStopPlayback = async () => {
    await VoiceAssistantBridge.stopAudioPlayback();
  };

  const handleCheckServer = async () => {
    setCheckingHealth(true);
    setHealthStatus(null);
    try {
      const normalized = normalizeBaseUrl(backendUrl);
      setBackendUrl(normalized);
      const res = await voiceApi.checkHealth(normalized);
      setHealthStatus(
        res.sarvam_configured
          ? `Connected (${res.models.stt}, ${res.models.llm}, ${res.models.tts})`
          : 'Connected, but SARVAM_API_KEY is not configured in backend/.env',
      );
    } catch (err) {
      setHealthStatus(
        err instanceof VoiceApiError
          ? err.messageMl
          : 'Cannot reach backend server.',
      );
    } finally {
      setCheckingHealth(false);
    }
  };

  const isBusy = BUSY_STATES.has(snapshot.state);
  const canTapMic =
    !snapshot.isRecording && !isBusy && !snapshot.isPlaying;

  return (
    <View style={styles.root}>
      {/* Cloud Processing Privacy Disclosure */}
      <View style={styles.disclosureCard}>
        <Text style={styles.disclosureTitle}>Push-to-Talk Malayalam Helper</Text>
        <Text style={styles.disclosureText}>
          Microphone records only while you tap Speak. Audio is sent securely to our
          server (Sarvam AI) for Malayalam speech processing and is never saved permanently.
        </Text>
      </View>

      {/* Main Push-to-Talk Card */}
      <View
        style={[
          styles.micCard,
          snapshot.isRecording ? styles.micCardRecording : styles.micCardIdle,
        ]}
      >
        <Text style={styles.stageBadge}>
          {snapshot.isRecording
            ? `● RECORDING (${recordingSeconds}s / 28s)`
            : getStageLabel(snapshot.state)}
        </Text>

        {snapshot.isRecording ? (
          <View style={styles.recordingActions}>
            <Pressable
              onPress={handleStopAndSend}
              accessibilityRole="button"
              accessibilityLabel="Stop and Send Voice Command"
              style={({ pressed }) => [
                styles.primaryVoiceBtn,
                styles.stopRecordingBtn,
                pressed && styles.stopRecordingBtnPressed,
              ]}
            >
              <Text style={styles.primaryVoiceBtnText}>■  Stop &amp; Send</Text>
            </Pressable>

            <Pressable
              onPress={handleCancel}
              accessibilityRole="button"
              accessibilityLabel="Cancel Voice Recording"
              style={({ pressed }) => [
                styles.secondaryBtn,
                pressed && styles.secondaryBtnPressed,
              ]}
            >
              <Text style={styles.secondaryBtnText}>✕  Cancel</Text>
            </Pressable>
          </View>
        ) : snapshot.isPlaying ? (
          <Pressable
            onPress={handleStopPlayback}
            accessibilityRole="button"
            accessibilityLabel="Stop Malayalam Audio Reply"
            style={({ pressed }) => [
              styles.primaryVoiceBtn,
              styles.stopRecordingBtn,
              pressed && styles.stopRecordingBtnPressed,
            ]}
          >
            <Text style={styles.primaryVoiceBtnText}>■  Stop Speaking</Text>
          </Pressable>
        ) : isBusy ? (
          <View style={styles.busyWrap}>
            <ActivityIndicator size="large" color={Colors.brandPrimary} />
            <Pressable
              onPress={handleCancel}
              accessibilityRole="button"
              accessibilityLabel="Cancel Current Voice Request"
              style={({ pressed }) => [
                styles.secondaryBtn,
                pressed && styles.secondaryBtnPressed,
              ]}
            >
              <Text style={styles.secondaryBtnText}>✕  Cancel</Text>
            </Pressable>
          </View>
        ) : (
          <Pressable
            onPress={handleStartSpeaking}
            disabled={!canTapMic}
            accessibilityRole="button"
            accessibilityLabel="Tap to Speak in Malayalam"
            style={({ pressed }) => [
              styles.primaryVoiceBtn,
              styles.speakBtn,
              pressed && styles.speakBtnPressed,
            ]}
          >
            <Text style={styles.primaryVoiceBtnText}>🎙️  Tap to Speak</Text>
            <Text style={styles.speakBtnSubtext}>മലയാളത്തിൽ സംസാരിക്കൂ</Text>
          </Pressable>
        )}
      </View>

      {/* Error Banner */}
      {errorBanner ? (
        <View style={styles.errorBanner} accessibilityRole="alert">
          <View style={styles.errorIconBox}>
            <Text style={styles.errorIconText}>!</Text>
          </View>
          <View style={styles.errorTextWrap}>
            <Text style={styles.errorBannerText}>{errorBanner}</Text>
            {errorDetail ? (
              <Text style={styles.errorDetailText}>{errorDetail}</Text>
            ) : null}
          </View>
        </View>
      ) : null}

      {/* Transcript + Result + Malayalam Response Card */}
      {transcript || responseMl || actionResult ? (
        <View style={styles.resultCard}>
          {transcript ? (
            <View style={styles.block}>
              <Text style={styles.blockLabel}>YOU SAID</Text>
              <Text style={styles.transcriptText}>“{transcript}”</Text>
            </View>
          ) : null}

          {lastMode || actionResult ? (
            <View style={styles.metaRow}>
              {lastMode ? (
                <View
                  style={[
                    styles.modePill,
                    lastMode === 'EXECUTE'
                      ? styles.modeExecute
                      : lastMode === 'GUIDE'
                        ? styles.modeGuide
                        : styles.modeClarify,
                  ]}
                >
                  <Text style={styles.modePillText}>{lastMode}</Text>
                </View>
              ) : null}

              {actionResult ? (
                <View style={styles.statusPill}>
                  <Text style={styles.statusPillText}>
                    {actionResult.verified
                      ? '✓ Verified'
                      : actionResult.status === 'REQUIRES_USER_ACTION'
                        ? 'Action Needed'
                        : actionResult.status === 'PERMISSION_REQUIRED'
                          ? 'Permission Needed'
                          : actionResult.status}
                  </Text>
                </View>
              ) : null}
            </View>
          ) : null}

          {responseMl ? (
            <View style={styles.block}>
              <Text style={styles.blockLabel}>ASSISTANT REPLY</Text>
              <Text style={styles.replyText}>{responseMl}</Text>
            </View>
          ) : null}

          {actionResult?.previous_value || actionResult?.current_value ? (
            <Text style={styles.valueDeltaText}>
              Level: {actionResult.previous_value ?? '-'} →{' '}
              {actionResult.current_value ?? '-'}
            </Text>
          ) : null}

          {guidanceRequest ? (
            <View style={styles.guidanceBox}>
              <Text style={styles.guidanceBoxTitle}>
                GUIDE CONTRACT ({guidanceRequest.target_element} ·{' '}
                {guidanceRequest.expected_interaction.type}
                {guidanceRequest.expected_interaction.direction
                  ? ` ${guidanceRequest.expected_interaction.direction}`
                  : ''}
                )
              </Text>
              <Text style={styles.guidanceBoxBody}>
                {guidanceRequest.instruction_ml}
              </Text>
            </View>
          ) : null}

          {actionResult?.missing_permission === 'WRITE_SETTINGS' ? (
            <Pressable
              onPress={() => void VoiceAssistantBridge.openWriteSettingsPermission()}
              style={({ pressed }) => [
                styles.inlineActionBtn,
                pressed && styles.inlineActionBtnPressed,
              ]}
            >
              <Text style={styles.inlineActionBtnText}>
                Allow Modify System Settings
              </Text>
            </Pressable>
          ) : null}

          {actionResult?.missing_permission === 'BLUETOOTH_CONNECT' ? (
            <Pressable
              onPress={() => void VoiceAssistantBridge.requestBluetoothPermission()}
              style={({ pressed }) => [
                styles.inlineActionBtn,
                pressed && styles.inlineActionBtnPressed,
              ]}
            >
              <Text style={styles.inlineActionBtnText}>
                Allow Bluetooth Access
              </Text>
            </Pressable>
          ) : null}

          {actionResult?.missing_permission === 'ACCESSIBILITY_SERVICE' ? (
            <Pressable
              onPress={() => void AssistMeBridge.openAccessibilitySettings()}
              style={({ pressed }) => [
                styles.inlineActionBtn,
                pressed && styles.inlineActionBtnPressed,
              ]}
            >
              <Text style={styles.inlineActionBtnText}>
                Enable Screen Helper Access
              </Text>
            </Pressable>
          ) : null}

          {ttsNotice ? <Text style={styles.ttsNotice}>{ttsNotice}</Text> : null}
        </View>
      ) : null}

      {/* Voice Permissions & Server Settings */}
      <View style={styles.settingsCard}>
        <Text style={styles.sectionTitle}>Voice Permissions &amp; Server</Text>

        <View style={styles.permLine}>
          <Text style={styles.permLabel}>Microphone</Text>
          {snapshot.micPermissionGranted ? (
            <Text style={styles.readyText}>✓ Ready</Text>
          ) : (
            <Pressable
              onPress={() => void VoiceAssistantBridge.requestMicrophonePermission().then(refreshPermissions)}
              style={styles.smallBtn}
            >
              <Text style={styles.smallBtnText}>Allow</Text>
            </Pressable>
          )}
        </View>

        <View style={styles.permLine}>
          <Text style={styles.permLabel}>Brightness Control (Write Settings)</Text>
          {writeSettingsGranted ? (
            <Text style={styles.readyText}>✓ Ready</Text>
          ) : (
            <Pressable
              onPress={() => void VoiceAssistantBridge.openWriteSettingsPermission()}
              style={styles.smallBtn}
            >
              <Text style={styles.smallBtnText}>Open Settings</Text>
            </Pressable>
          )}
        </View>

        <View style={styles.permLine}>
          <Text style={styles.permLabel}>Bluetooth Access</Text>
          {bluetoothGranted ? (
            <Text style={styles.readyText}>✓ Ready</Text>
          ) : (
            <Pressable
              onPress={() => void VoiceAssistantBridge.requestBluetoothPermission().then(refreshPermissions)}
              style={styles.smallBtn}
            >
              <Text style={styles.smallBtnText}>Allow</Text>
            </Pressable>
          )}
        </View>

        <Pressable
          onPress={() => setShowAdvanced((v) => !v)}
          style={styles.toggleAdvancedBtn}
        >
          <Text style={styles.toggleAdvancedText}>
            {showAdvanced ? '▲ Hide Server & STT Mode' : '▼ Server URL & STT Mode'}
          </Text>
        </Pressable>

        {showAdvanced ? (
          <View style={styles.advancedBox}>
            <Text style={styles.inputLabel}>FastAPI Server URL</Text>
            <TextInput
              value={backendUrl}
              onChangeText={setBackendUrl}
              autoCapitalize="none"
              autoCorrect={false}
              placeholder="http://127.0.0.1:8000"
              style={styles.urlInput}
            />
            <Text style={styles.helperHint}>
              USB: run &quot;adb reverse tcp:8000 tcp:8000&quot; and use http://127.0.0.1:8000.
              Wi-Fi: use http://YOUR_PC_IP:8000.
            </Text>

            <View style={styles.sttRow}>
              <Text style={styles.inputLabel}>Saaras Mode:</Text>
              <Pressable
                onPress={() => setSttMode('codemix')}
                style={[
                  styles.modeChip,
                  sttMode === 'codemix' && styles.modeChipActive,
                ]}
              >
                <Text
                  style={[
                    styles.modeChipText,
                    sttMode === 'codemix' && styles.modeChipTextActive,
                  ]}
                >
                  codemix
                </Text>
              </Pressable>
              <Pressable
                onPress={() => setSttMode('transcribe')}
                style={[
                  styles.modeChip,
                  sttMode === 'transcribe' && styles.modeChipActive,
                ]}
              >
                <Text
                  style={[
                    styles.modeChipText,
                    sttMode === 'transcribe' && styles.modeChipTextActive,
                  ]}
                >
                  transcribe
                </Text>
              </Pressable>
            </View>

            <Pressable
              onPress={handleCheckServer}
              disabled={checkingHealth}
              style={styles.inlineActionBtn}
            >
              <Text style={styles.inlineActionBtnText}>
                {checkingHealth ? 'Checking...' : 'Check Server Connection'}
              </Text>
            </Pressable>

            {healthStatus ? (
              <Text style={styles.healthResultText}>{healthStatus}</Text>
            ) : null}
          </View>
        ) : null}
      </View>

      {/* Helpful Example Commands */}
      <View style={styles.examplesCard}>
        <Text style={styles.examplesTitle}>Try Saying in Malayalam</Text>
        <Text style={styles.exampleItem}>• “Brightness kurakku” (Direct decrease)</Text>
        <Text style={styles.exampleItem}>
          • “Brightness kurakkan kaanichu thaa” (Guide mode)
        </Text>
        <Text style={styles.exampleItem}>• “Volume kurakku” / “Volume koottu”</Text>
        <Text style={styles.exampleItem}>• “Wi-Fi on aakku” / “Bluetooth on cheyyu”</Text>
        <Text style={styles.exampleItem}>• “Internet settings kaanichu thaa”</Text>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  root: {
    gap: 16,
  },
  disclosureCard: {
    backgroundColor: Colors.brandTint,
    borderColor: Colors.brandBorder,
    borderWidth: 1.5,
    borderRadius: 18,
    padding: 14,
    gap: 6,
  },
  disclosureTitle: {
    fontSize: 18,
    fontWeight: '800',
    color: Colors.brandPrimary,
  },
  disclosureText: {
    fontSize: 14,
    lineHeight: 20,
    color: Colors.textSecondary,
  },
  micCard: {
    borderRadius: 20,
    borderWidth: 2,
    padding: 18,
    gap: 14,
    alignItems: 'center',
  },
  micCardIdle: {
    backgroundColor: Colors.surface,
    borderColor: Colors.surfaceBorder,
  },
  micCardRecording: {
    backgroundColor: Colors.warningSurface,
    borderColor: Colors.warningBorder,
  },
  stageBadge: {
    fontSize: 15,
    fontWeight: '700',
    color: Colors.brandPrimary,
    textAlign: 'center',
  },
  primaryVoiceBtn: {
    width: '100%',
    minHeight: 74,
    borderRadius: 18,
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: 14,
    paddingHorizontal: 20,
    elevation: 2,
  },
  speakBtn: {
    backgroundColor: Colors.primaryAction,
  },
  speakBtnPressed: {
    backgroundColor: Colors.primaryActionPressed,
  },
  stopRecordingBtn: {
    backgroundColor: Colors.warning,
  },
  stopRecordingBtnPressed: {
    backgroundColor: '#991B1B',
  },
  primaryVoiceBtnText: {
    fontSize: 21,
    fontWeight: '800',
    color: Colors.textOnColor,
  },
  speakBtnSubtext: {
    marginTop: 4,
    fontSize: 15,
    fontWeight: '600',
    color: Colors.textOnColor,
  },
  recordingActions: {
    width: '100%',
    gap: 10,
  },
  busyWrap: {
    width: '100%',
    alignItems: 'center',
    gap: 12,
  },
  secondaryBtn: {
    width: '100%',
    minHeight: 50,
    borderRadius: 14,
    borderWidth: 1.5,
    borderColor: Colors.surfaceBorder,
    backgroundColor: Colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
  },
  secondaryBtnPressed: {
    backgroundColor: Colors.surfaceMuted,
  },
  secondaryBtnText: {
    fontSize: 17,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  errorBanner: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: Colors.warningSurface,
    borderColor: Colors.warningBorder,
    borderWidth: 1.5,
    borderRadius: 16,
    padding: 14,
    gap: 12,
  },
  errorIconBox: {
    width: 30,
    height: 30,
    borderRadius: 15,
    backgroundColor: Colors.warning,
    alignItems: 'center',
    justifyContent: 'center',
  },
  errorIconText: {
    color: Colors.textOnColor,
    fontSize: 18,
    fontWeight: '900',
  },
  errorBannerText: {
    fontSize: 16,
    fontWeight: '600',
    color: Colors.warning,
    lineHeight: 22,
  },
  errorTextWrap: {
    flex: 1,
    gap: 4,
  },
  errorDetailText: {
    fontSize: 12,
    color: Colors.textSecondary,
    lineHeight: 16,
  },
  resultCard: {
    backgroundColor: Colors.surface,
    borderColor: Colors.brandBorder,
    borderWidth: 1.5,
    borderRadius: 20,
    padding: 18,
    gap: 12,
  },
  block: {
    gap: 4,
  },
  blockLabel: {
    fontSize: 12,
    fontWeight: '700',
    letterSpacing: 0.7,
    color: Colors.textSecondary,
  },
  transcriptText: {
    fontSize: 17,
    fontWeight: '600',
    color: Colors.textPrimary,
    lineHeight: 24,
  },
  replyText: {
    fontSize: 20,
    fontWeight: '800',
    color: Colors.brandPrimary,
    lineHeight: 28,
  },
  metaRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
  },
  modePill: {
    borderRadius: 999,
    paddingHorizontal: 12,
    paddingVertical: 4,
  },
  modeExecute: {
    backgroundColor: Colors.successSurface,
  },
  modeGuide: {
    backgroundColor: Colors.brandTint,
  },
  modeClarify: {
    backgroundColor: '#FEF3C7',
  },
  modePillText: {
    fontSize: 13,
    fontWeight: '800',
    color: Colors.textPrimary,
  },
  statusPill: {
    borderRadius: 999,
    paddingHorizontal: 12,
    paddingVertical: 4,
    backgroundColor: Colors.surfaceMuted,
  },
  statusPillText: {
    fontSize: 13,
    fontWeight: '700',
    color: Colors.textSecondary,
  },
  valueDeltaText: {
    fontSize: 14,
    fontWeight: '600',
    color: Colors.success,
  },
  guidanceBox: {
    backgroundColor: Colors.brandTint,
    borderColor: Colors.brandBorder,
    borderWidth: 1,
    borderRadius: 14,
    padding: 12,
    gap: 4,
  },
  guidanceBoxTitle: {
    fontSize: 12,
    fontWeight: '800',
    color: Colors.brandPrimary,
  },
  guidanceBoxBody: {
    fontSize: 16,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  ttsNotice: {
    fontSize: 13,
    color: Colors.textSecondary,
    fontStyle: 'italic',
  },
  inlineActionBtn: {
    minHeight: 46,
    borderRadius: 12,
    backgroundColor: Colors.brandPrimary,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 14,
  },
  inlineActionBtnPressed: {
    backgroundColor: '#0F2944',
  },
  inlineActionBtnText: {
    fontSize: 15,
    fontWeight: '700',
    color: Colors.textOnColor,
  },
  settingsCard: {
    backgroundColor: Colors.surface,
    borderColor: Colors.surfaceBorder,
    borderWidth: 1.5,
    borderRadius: 20,
    padding: 16,
    gap: 10,
  },
  sectionTitle: {
    fontSize: 18,
    fontWeight: '800',
    color: Colors.brandPrimary,
  },
  permLine: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
    paddingVertical: 4,
  },
  permLabel: {
    flex: 1,
    fontSize: 15,
    fontWeight: '600',
    color: Colors.textPrimary,
  },
  readyText: {
    fontSize: 14,
    fontWeight: '800',
    color: Colors.success,
  },
  smallBtn: {
    borderRadius: 10,
    backgroundColor: Colors.brandPrimary,
    paddingHorizontal: 12,
    paddingVertical: 7,
  },
  smallBtnText: {
    fontSize: 13,
    fontWeight: '700',
    color: Colors.textOnColor,
  },
  toggleAdvancedBtn: {
    paddingTop: 6,
  },
  toggleAdvancedText: {
    fontSize: 14,
    fontWeight: '700',
    color: Colors.brandSecondary,
  },
  advancedBox: {
    gap: 8,
    paddingTop: 4,
  },
  inputLabel: {
    fontSize: 14,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  urlInput: {
    borderWidth: 1,
    borderColor: Colors.surfaceBorder,
    borderRadius: 12,
    backgroundColor: Colors.background,
    paddingHorizontal: 12,
    paddingVertical: 10,
    fontSize: 15,
    color: Colors.textPrimary,
  },
  helperHint: {
    fontSize: 12,
    color: Colors.textSecondary,
    lineHeight: 18,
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
    backgroundColor: Colors.background,
  },
  modeChipActive: {
    backgroundColor: Colors.brandPrimary,
    borderColor: Colors.brandPrimary,
  },
  modeChipText: {
    fontSize: 13,
    fontWeight: '700',
    color: Colors.textPrimary,
  },
  modeChipTextActive: {
    color: Colors.textOnColor,
  },
  healthResultText: {
    fontSize: 13,
    fontWeight: '600',
    color: Colors.textSecondary,
  },
  examplesCard: {
    backgroundColor: Colors.surfaceMuted,
    borderColor: Colors.surfaceBorder,
    borderWidth: 1,
    borderRadius: 18,
    padding: 16,
    gap: 6,
  },
  examplesTitle: {
    fontSize: 16,
    fontWeight: '800',
    color: Colors.brandPrimary,
    marginBottom: 2,
  },
  exampleItem: {
    fontSize: 14,
    color: Colors.textSecondary,
    lineHeight: 20,
  },
});
