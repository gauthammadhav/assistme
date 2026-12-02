import {
  VoiceAssistantBridge,
  VoiceCommandPayload,
} from '../native/VoiceAssistantBridge';

export const DEFAULT_VOICE_BACKEND_URL =
  process.env.EXPO_PUBLIC_VOICE_BACKEND_URL?.trim() || 'http://127.0.0.1:8000';

export interface BackendHealthResponse {
  status: 'OK';
  service: string;
  version: string;
  sarvam_configured: boolean;
  models: {
    stt: string;
    llm: string;
    tts: string;
  };
}

export interface TranscribeApiResponse {
  request_id: string;
  transcript: string;
  language: string;
  mode: string;
  status: 'SUCCESS';
}

export interface UnderstandApiResponse {
  request_id: string;
  command_id: string;
  transcript: string;
  language: string;
  intent: {
    intent: 'CONTROL_DEVICE_SETTING' | 'CLARIFICATION_NEEDED' | 'UNSUPPORTED_REQUEST';
    setting: VoiceCommandPayload['setting'];
    mode: VoiceCommandPayload['mode'];
    action: VoiceCommandPayload['action'];
    action_id: string | null;
    parameters: VoiceCommandPayload['parameters'];
    confidence: number;
    requires_confirmation: boolean;
    clarification_ml: string | null;
  };
  response_ml: string;
  source: 'RULE_ENGINE' | 'SARVAM_105B' | 'FALLBACK';
}

export interface SpeakApiResponse {
  request_id: string;
  audio_format: 'wav' | 'mp3' | 'opus' | 'aac' | 'flac';
  audio_base64: string;
  language_code: string;
  speaker: string;
}

export class VoiceApiError extends Error {
  code: string;
  messageMl: string;
  statusCode?: number;

  constructor(code: string, messageMl: string, detail?: string, statusCode?: number) {
    super(detail || messageMl);
    this.code = code;
    this.messageMl = messageMl;
    this.statusCode = statusCode;
  }
}

export function normalizeBaseUrl(raw: string): string {
  const trimmed = raw.trim().replace(/\/+$/, '');
  if (!trimmed) return DEFAULT_VOICE_BACKEND_URL;
  if (!/^https?:\/\//i.test(trimmed)) {
    return `http://${trimmed}`;
  }
  return trimmed;
}

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs = 22000,
): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } catch (err) {
    const isAbort = err instanceof Error && err.name === 'AbortError';
    if (isAbort) {
      throw new VoiceApiError(
        'BACKEND_TIMEOUT',
        'സെർവറുമായി ബന്ധപ്പെടാൻ സമയം കൂടുതലെടുക്കുന്നു. ദയവായി വീണ്ടും ശ്രമിക്കൂ.',
      );
    }
    throw new VoiceApiError(
      'BACKEND_UNAVAILABLE',
      'വോയ്സ് സെർവറുമായി ബന്ധപ്പെടാൻ കഴിഞ്ഞില്ല. സെർവർ ഓൺ ആണോ എന്ന് പരിശോധിക്കൂ.',
      err instanceof Error ? err.message : undefined,
    );
  } finally {
    clearTimeout(timer);
  }
}

async function parseErrorResponse(res: Response, fallbackMl: string): Promise<VoiceApiError> {
  try {
    const json = await res.json();
    const detail = json?.detail;
    if (detail && typeof detail === 'object') {
      return new VoiceApiError(
        String(detail.code || `HTTP_${res.status}`),
        String(detail.message_ml || fallbackMl),
        undefined,
        res.status,
      );
    }
  } catch {
    // Non-JSON error body
  }
  return new VoiceApiError(`HTTP_${res.status}`, fallbackMl, undefined, res.status);
}

export const voiceApi = {
  async checkHealth(baseUrl: string): Promise<BackendHealthResponse> {
    const root = normalizeBaseUrl(baseUrl);
    const res = await fetchWithTimeout(`${root}/api/v1/health`, { method: 'GET' }, 6000);
    if (!res.ok) {
      throw await parseErrorResponse(res, 'സെർവർ പരിശോധിക്കാൻ കഴിഞ്ഞില്ല.');
    }
    return (await res.json()) as BackendHealthResponse;
  },

  async transcribeAudio(
    baseUrl: string,
    filePath: string,
    mimeType: string,
    requestId: string,
    mode: 'codemix' | 'transcribe' = 'codemix',
  ): Promise<TranscribeApiResponse> {
    const root = normalizeBaseUrl(baseUrl);
    if (VoiceAssistantBridge.isAvailable()) {
      try {
        return await VoiceAssistantBridge.transcribeAudioNative(
          root,
          filePath,
          mimeType || 'audio/wav',
          'ml-IN',
          mode,
          requestId,
        );
      } catch (err) {
        const nativeErr = err as { code?: string; message?: string };
        const rawMsg = nativeErr?.message || 'ശബ്ദം തിരിച്ചറിയാൻ കഴിഞ്ഞില്ല.';
        const [mlPart] = rawMsg.split(' (');
        throw new VoiceApiError(
          nativeErr?.code || 'TRANSCRIBE_ERROR',
          mlPart || rawMsg,
          rawMsg,
        );
      }
    }

    const fileUri = filePath.startsWith('file://') ? filePath : `file://${filePath}`;
    const formData = new FormData();
    formData.append('file', {
      uri: fileUri,
      name: 'voice_command.wav',
      type: mimeType || 'audio/wav',
    } as unknown as Blob);
    formData.append('language', 'ml-IN');
    formData.append('mode', mode);
    formData.append('request_id', requestId);

    const res = await fetchWithTimeout(
      `${root}/api/v1/voice/transcribe`,
      {
        method: 'POST',
        body: formData,
      },
      25000,
    );

    if (!res.ok) {
      throw await parseErrorResponse(
        res,
        'ശബ്ദം തിരിച്ചറിയാൻ കഴിഞ്ഞില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.',
      );
    }
    return (await res.json()) as TranscribeApiResponse;
  },

  async understandTranscript(
    baseUrl: string,
    transcript: string,
    requestId: string,
  ): Promise<UnderstandApiResponse> {
    const root = normalizeBaseUrl(baseUrl);
    const res = await fetchWithTimeout(
      `${root}/api/v1/voice/understand`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          request_id: requestId,
          transcript,
          language: 'ml-IN',
        }),
      },
      20000,
    );

    if (!res.ok) {
      throw await parseErrorResponse(
        res,
        'പറഞ്ഞത് മനസ്സിലാക്കാൻ കഴിഞ്ഞില്ല. ദയവായി വീണ്ടും ശ്രമിക്കൂ.',
      );
    }
    return (await res.json()) as UnderstandApiResponse;
  },

  async speakMalayalam(
    baseUrl: string,
    text: string,
    requestId: string,
  ): Promise<SpeakApiResponse> {
    const root = normalizeBaseUrl(baseUrl);
    const res = await fetchWithTimeout(
      `${root}/api/v1/voice/speak`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          request_id: requestId,
          text,
          language_code: 'ml-IN',
        }),
      },
      20000,
    );

    if (!res.ok) {
      throw await parseErrorResponse(res, 'ശബ്ദ മറുപടി ലഭിച്ചില്ല.');
    }
    return (await res.json()) as SpeakApiResponse;
  },
};
