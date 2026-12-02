import { NativeEventEmitter, NativeModules, Platform } from 'react-native';

export type VoiceState =
  | 'IDLE'
  | 'RECORDING'
  | 'PROCESSING_AUDIO'
  | 'TRANSCRIBING'
  | 'UNDERSTANDING_INTENT'
  | 'VALIDATING_COMMAND'
  | 'AWAITING_CONFIRMATION'
  | 'EXECUTING_ACTION'
  | 'VERIFYING_ACTION'
  | 'AWAITING_SYSTEM_CONFIRMATION'
  | 'AWAITING_USER_GUIDANCE'
  | 'GENERATING_RESPONSE'
  | 'PLAYING_RESPONSE'
  | 'ERROR'
  | 'CANCELLED';

export interface VoiceSessionSnapshot {
  state: VoiceState;
  sessionId: string | null;
  isRecording: boolean;
  isPlaying: boolean;
  micPermissionGranted: boolean;
  errorCode: string | null;
  errorMessageMl: string | null;
}

export interface RecordingResult {
  sessionId: string;
  filePath: string;
  durationMs: number;
  byteSize: number;
  mimeType: string;
}

export type DeviceSetting =
  | 'BRIGHTNESS'
  | 'MEDIA_VOLUME'
  | 'WIFI'
  | 'BLUETOOTH'
  | 'MOBILE_DATA'
  | 'DISPLAY_SETTINGS'
  | 'SOUND_SETTINGS'
  | 'UNKNOWN';

export type AssistanceMode = 'EXECUTE' | 'GUIDE' | 'CLARIFY';

export type DeviceAction =
  | 'INCREASE'
  | 'DECREASE'
  | 'ENABLE'
  | 'DISABLE'
  | 'SET_VALUE'
  | 'OPEN_SETTINGS'
  | 'UNKNOWN';

export type ActionStatus =
  | 'SUCCESS'
  | 'PARTIAL_SUCCESS'
  | 'REQUIRES_USER_ACTION'
  | 'PERMISSION_REQUIRED'
  | 'UNSUPPORTED'
  | 'FAILED'
  | 'CANCELLED';

export type ExecutionType =
  | 'DIRECT'
  | 'SYSTEM_PANEL'
  | 'SYSTEM_CONFIRMATION'
  | 'SETTINGS_NAVIGATION'
  | 'GUIDANCE'
  | 'CLARIFICATION';

export interface VoiceCommandPayload {
  command_id: string;
  transcript: string;
  language: string;
  intent: string;
  setting: DeviceSetting;
  mode: AssistanceMode;
  action: DeviceAction;
  action_id?: string | null;
  parameters?: {
    amount?: 'SMALL' | 'MODERATE' | 'LARGE' | null;
    value?: number | null;
    target?: string | null;
    interaction?: string | null;
  };
  confidence: number;
  requires_confirmation: boolean;
  clarification_ml?: string | null;
  response_ml: string;
}

export interface ActionResult {
  command_id: string;
  status: ActionStatus;
  action: string;
  execution_type: ExecutionType;
  verified: boolean;
  previous_value: string | null;
  current_value: string | null;
  message_ml: string;
  missing_permission: string | null;
}

export interface ExpectedInteraction {
  type: string;
  direction: string | null;
}

export interface GuidanceVerification {
  type: string;
  setting: string;
  expected: string;
}

export interface GuidanceRequest {
  guidance_id: string;
  setting: string;
  action: string;
  target_element: string;
  target_application: string;
  expected_interaction: ExpectedInteraction;
  verification: GuidanceVerification;
  instruction_ml: string;
}

export interface VoiceExecutionResponse {
  command_id: string;
  mode: AssistanceMode;
  action_result: ActionResult;
  guidance_request?: GuidanceRequest | null;
}

export interface NativeTranscribeResponse {
  request_id: string;
  transcript: string;
  language: string;
  mode: string;
  status: 'SUCCESS';
}

export interface GuidanceCompletedEvent {
  guidance_id: string;
  verified: boolean;
  message_ml: string;
}

export interface AutoStopRecordingEvent {
  sessionId: string;
  success: boolean;
  filePath?: string;
  durationMs?: number;
  byteSize?: number;
  mimeType?: string;
  errorCode?: string;
  errorMessageMl?: string;
}

interface VoiceAssistantNativeInterface {
  getVoiceState(): Promise<VoiceSessionSnapshot>;
  hasMicrophonePermission(): Promise<boolean>;
  requestMicrophonePermission(): Promise<boolean>;
  startRecording(maxDurationMs: number): Promise<VoiceSessionSnapshot>;
  stopRecording(): Promise<RecordingResult>;
  cancelSession(): Promise<VoiceSessionSnapshot>;
  setSessionState(
    stateName: VoiceState,
    sessionId: string | null,
    errorCode: string | null,
    errorMessageMl: string | null,
  ): Promise<boolean>;
  playBase64Audio(
    base64Audio: string,
    format: string,
    sessionId: string | null,
  ): Promise<boolean>;
  stopAudioPlayback(): Promise<VoiceSessionSnapshot>;
  cleanupTempAudio(filePath: string | null): Promise<void>;
  transcribeAudioNative(
    baseUrl: string,
    filePath: string,
    mimeType: string,
    language: string,
    mode: string,
    requestId: string,
  ): Promise<NativeTranscribeResponse>;
  hasWriteSettingsPermission(): Promise<boolean>;
  openWriteSettingsPermission(): Promise<boolean>;
  hasBluetoothPermission(): Promise<boolean>;
  requestBluetoothPermission(): Promise<boolean>;
  executeVoiceCommand(
    commandMap: VoiceCommandPayload,
    sessionId: string | null,
  ): Promise<VoiceExecutionResponse>;
}

const NativeVoiceAssistant: VoiceAssistantNativeInterface | undefined =
  NativeModules.VoiceAssistantModule;

const fallbackSnapshot: VoiceSessionSnapshot = {
  state: 'IDLE',
  sessionId: null,
  isRecording: false,
  isPlaying: false,
  micPermissionGranted: false,
  errorCode: null,
  errorMessageMl: null,
};

export const VoiceAssistantBridge = {
  isAvailable(): boolean {
    return Platform.OS === 'android' && Boolean(NativeVoiceAssistant);
  },

  async getVoiceState(): Promise<VoiceSessionSnapshot> {
    if (!NativeVoiceAssistant) return fallbackSnapshot;
    return NativeVoiceAssistant.getVoiceState();
  },

  async hasMicrophonePermission(): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.hasMicrophonePermission();
  },

  async requestMicrophonePermission(): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.requestMicrophonePermission();
  },

  async startRecording(maxDurationMs = 28000): Promise<VoiceSessionSnapshot> {
    if (!NativeVoiceAssistant) {
      throw new Error('VoiceAssistantModule is unavailable.');
    }
    return NativeVoiceAssistant.startRecording(maxDurationMs);
  },

  async stopRecording(): Promise<RecordingResult> {
    if (!NativeVoiceAssistant) {
      throw new Error('VoiceAssistantModule is unavailable.');
    }
    return NativeVoiceAssistant.stopRecording();
  },

  async cancelSession(): Promise<VoiceSessionSnapshot> {
    if (!NativeVoiceAssistant) return fallbackSnapshot;
    return NativeVoiceAssistant.cancelSession();
  },

  async setSessionState(
    stateName: VoiceState,
    sessionId: string | null = null,
    errorCode: string | null = null,
    errorMessageMl: string | null = null,
  ): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.setSessionState(
      stateName,
      sessionId,
      errorCode,
      errorMessageMl,
    );
  },

  async playBase64Audio(
    base64Audio: string,
    format = 'wav',
    sessionId: string | null = null,
  ): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.playBase64Audio(base64Audio, format, sessionId);
  },

  async stopAudioPlayback(): Promise<VoiceSessionSnapshot> {
    if (!NativeVoiceAssistant) return fallbackSnapshot;
    return NativeVoiceAssistant.stopAudioPlayback();
  },

  async cleanupTempAudio(filePath: string | null): Promise<void> {
    if (!NativeVoiceAssistant || !filePath) return;
    return NativeVoiceAssistant.cleanupTempAudio(filePath);
  },

  async transcribeAudioNative(
    baseUrl: string,
    filePath: string,
    mimeType: string,
    language: string,
    mode: string,
    requestId: string,
  ): Promise<NativeTranscribeResponse> {
    if (!NativeVoiceAssistant) {
      throw new Error('VoiceAssistantModule is unavailable.');
    }
    return NativeVoiceAssistant.transcribeAudioNative(
      baseUrl,
      filePath,
      mimeType,
      language,
      mode,
      requestId,
    );
  },

  async hasWriteSettingsPermission(): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.hasWriteSettingsPermission();
  },

  async openWriteSettingsPermission(): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.openWriteSettingsPermission();
  },

  async hasBluetoothPermission(): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.hasBluetoothPermission();
  },

  async requestBluetoothPermission(): Promise<boolean> {
    if (!NativeVoiceAssistant) return false;
    return NativeVoiceAssistant.requestBluetoothPermission();
  },

  async executeVoiceCommand(
    command: VoiceCommandPayload,
    sessionId: string | null = null,
  ): Promise<VoiceExecutionResponse> {
    if (!NativeVoiceAssistant) {
      throw new Error('VoiceAssistantModule is unavailable.');
    }
    return NativeVoiceAssistant.executeVoiceCommand(command, sessionId);
  },

  subscribeToVoiceState(
    onChange: (snapshot: VoiceSessionSnapshot) => void,
  ): () => void {
    if (!NativeVoiceAssistant) return () => {};
    const emitter = new NativeEventEmitter(NativeModules.VoiceAssistantModule);
    const sub = emitter.addListener('VoiceSessionStateChanged', (event) =>
      onChange(event as VoiceSessionSnapshot),
    );
    return () => sub.remove();
  },

  subscribeToAutoStop(
    onAutoStop: (event: AutoStopRecordingEvent) => void,
  ): () => void {
    if (!NativeVoiceAssistant) return () => {};
    const emitter = new NativeEventEmitter(NativeModules.VoiceAssistantModule);
    const sub = emitter.addListener('VoiceRecordingAutoStopped', (event) =>
      onAutoStop(event as AutoStopRecordingEvent),
    );
    return () => sub.remove();
  },

  subscribeToGuidanceCompleted(
    onComplete: (event: GuidanceCompletedEvent) => void,
  ): () => void {
    if (!NativeVoiceAssistant) return () => {};
    const emitter = new NativeEventEmitter(NativeModules.VoiceAssistantModule);
    const sub = emitter.addListener('VoiceGuidanceCompleted', (event) =>
      onComplete(event as GuidanceCompletedEvent),
    );
    return () => sub.remove();
  },
};
