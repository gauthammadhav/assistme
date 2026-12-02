import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState } from 'react-native';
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

const INITIAL_SNAPSHOT: VoiceSessionSnapshot = {
  state: 'IDLE',
  sessionId: null,
  isRecording: false,
  isPlaying: false,
  micPermissionGranted: false,
  errorCode: null,
  errorMessageMl: null,
};

export const VOICE_BUSY_STATES: ReadonlySet<VoiceState> = new Set([
  'PROCESSING_AUDIO',
  'TRANSCRIBING',
  'UNDERSTANDING_INTENT',
  'VALIDATING_COMMAND',
  'EXECUTING_ACTION',
  'VERIFYING_ACTION',
  'GENERATING_RESPONSE',
]);

export function getVoiceStageLabel(state: VoiceState): string {
  switch (state) {
    case 'RECORDING':
      return 'Listening...';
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
      return 'Guidance ready on screen';
    case 'AWAITING_CONFIRMATION':
      return 'Waiting for clarification';
    case 'GENERATING_RESPONSE':
      return 'Preparing reply...';
    case 'PLAYING_RESPONSE':
      return 'Speaking reply...';
    case 'ERROR':
      return 'Something needs attention';
    case 'CANCELLED':
      return 'Cancelled';
    default:
      return 'Ready — Tap mic to speak';
  }
}

export function useVoiceAssistant() {
  const [snapshot, setSnapshot] = useState<VoiceSessionSnapshot>(INITIAL_SNAPSHOT);
  const [writeSettingsGranted, setWriteSettingsGranted] = useState(false);
  const [bluetoothGranted, setBluetoothGranted] = useState(false);

  const [backendUrl, setBackendUrl] = useState(DEFAULT_VOICE_BACKEND_URL);
  const [sttMode, setSttMode] = useState<'codemix' | 'transcribe'>('codemix');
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

        const replyText = execution.action_result.message_ml || understood.response_ml;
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
              setTtsNotice('Voice playback unavailable right now — reply shown below.');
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

  const handleStartSpeaking = useCallback(async () => {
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
  }, [refreshPermissions]);

  const handleStopAndSend = useCallback(async () => {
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
  }, [processRecordedAudio]);

  const handleCancel = useCallback(async () => {
    const sid = activeSessionRef.current || snapshot.sessionId;
    if (sid) {
      cancelledSessionsRef.current.add(sid);
    }
    activeSessionRef.current = null;
    await VoiceAssistantBridge.cancelSession();
    setErrorBanner(null);
    setErrorDetail(null);
  }, [snapshot.sessionId]);

  const handleStopPlayback = useCallback(async () => {
    await VoiceAssistantBridge.stopAudioPlayback();
  }, []);

  const clearFeedback = useCallback(() => {
    setTranscript(null);
    setResponseMl(null);
    setActionResult(null);
    setGuidanceRequest(null);
    setLastMode(null);
    setErrorBanner(null);
    setErrorDetail(null);
    setTtsNotice(null);
  }, []);

  const handleCheckServer = useCallback(async () => {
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
        err instanceof VoiceApiError ? err.messageMl : 'Cannot reach backend server.',
      );
    } finally {
      setCheckingHealth(false);
    }
  }, [backendUrl]);

  const isBusy = VOICE_BUSY_STATES.has(snapshot.state);

  return {
    snapshot,
    isBusy,
    writeSettingsGranted,
    bluetoothGranted,
    backendUrl,
    setBackendUrl,
    sttMode,
    setSttMode,
    healthStatus,
    checkingHealth,
    transcript,
    responseMl,
    lastMode,
    actionResult,
    guidanceRequest,
    errorBanner,
    errorDetail,
    ttsNotice,
    recordingSeconds,
    refreshPermissions,
    handleStartSpeaking,
    handleStopAndSend,
    handleCancel,
    handleStopPlayback,
    handleCheckServer,
    clearFeedback,
  };
}
