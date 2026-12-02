import { NativeEventEmitter, NativeModules, Platform } from 'react-native';

export interface AssistantStatus {
  assistantEnabled: boolean;
  phonePermissionGranted: boolean;
  accessibilityEnabled: boolean;
  guidanceVisible: boolean;
  messageCardVisible: boolean;
}

interface AssistMeNativeInterface {
  getStatus(): Promise<AssistantStatus>;
  startAssistant(): Promise<AssistantStatus>;
  stopAssistant(): Promise<AssistantStatus>;
  requestPhonePermission(): Promise<boolean>;
  openAccessibilitySettings(): Promise<void>;
  previewGuidance(): Promise<void>;
  previewMessageCard(): Promise<void>;
}

const NativeAssistMe: AssistMeNativeInterface | undefined = NativeModules.AssistMeModule;

const fallbackStatus: AssistantStatus = {
  assistantEnabled: false,
  phonePermissionGranted: false,
  accessibilityEnabled: false,
  guidanceVisible: false,
  messageCardVisible: false,
};

export const AssistMeBridge = {
  isAvailable(): boolean {
    return Platform.OS === 'android' && Boolean(NativeAssistMe);
  },

  async getStatus(): Promise<AssistantStatus> {
    if (!NativeAssistMe) return fallbackStatus;
    return NativeAssistMe.getStatus();
  },

  async startAssistant(): Promise<AssistantStatus> {
    if (!NativeAssistMe) return fallbackStatus;
    return NativeAssistMe.startAssistant();
  },

  async stopAssistant(): Promise<AssistantStatus> {
    if (!NativeAssistMe) return fallbackStatus;
    return NativeAssistMe.stopAssistant();
  },

  async requestPhonePermission(): Promise<boolean> {
    if (!NativeAssistMe) return false;
    return NativeAssistMe.requestPhonePermission();
  },

  async openAccessibilitySettings(): Promise<void> {
    if (!NativeAssistMe) return;
    return NativeAssistMe.openAccessibilitySettings();
  },

  async previewGuidance(): Promise<void> {
    if (!NativeAssistMe) return;
    return NativeAssistMe.previewGuidance();
  },

  async previewMessageCard(): Promise<void> {
    if (!NativeAssistMe) return;
    return NativeAssistMe.previewMessageCard();
  },

  subscribeToStatus(onChange: (status: AssistantStatus) => void): () => void {
    if (!NativeAssistMe) return () => {};
    const emitter = new NativeEventEmitter(NativeModules.AssistMeModule);
    const subscription = emitter.addListener(
      'AssistMeStatusChanged',
      (event) => onChange(event as AssistantStatus),
    );
    return () => subscription.remove();
  },
};
