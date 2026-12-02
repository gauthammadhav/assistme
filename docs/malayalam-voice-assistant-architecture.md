Let's define this properly as a technical architecture document that you can give to your coding agent. The objective is to make sure the AI understands the entire feature, its internal components, how they communicate, what data they exchange, and how it fits into the existing Digital Companion application.

There is one important design decision I want to preserve:

**The voice assistant must support two different ways of helping the user:**

1. **EXECUTE:** The assistant performs the requested operation when Android permits it.
2. **GUIDE:** The assistant teaches the user how to perform the operation using the existing animated hand mechanism.

We will implement the voice-processing and action-execution pipeline first, but the architecture must support both modes from the beginning.

# 1. Overall product architecture

Our application will have three independent capabilities.

| Module | Responsibility |
|---|---|
| Call Assistant | Detects difficulties during incoming calls and provides visual guidance. |
| Message Intelligence | Analyses explicitly selected SMS messages and identifies importance and potential security risks. |
| Malayalam Voice Assistant | Understands spoken Malayalam, identifies the requested phone operation, executes it or provides visual guidance. |

The voice assistant is not a separate application or a replacement for the existing assistant.

It is a new module inside Digital Companion.

## High-level architecture

```text
                    DIGITAL COMPANION
                           |
                React Native + TypeScript
                           |
                    Assistant Manager
                           |
                   Native Android Layer
                           |
       +-------------------+-------------------+
       |                   |                   |
  Call Assistant     Message Intelligence   Voice Assistant
       |                   |                   |
 AccessibilityService  AccessibilityService  Voice Session
       |                   |                   |
 Call Context         Message Extraction      Audio Capture
       |                   |                   |
 Call Rules           Message Classifier      Backend API
       |                   |                   |
       |                   |              Sarvam Saaras
       |                   |                   |
       |                   |              Intent Engine
       |                   |                   |
       |                   |              Action Registry
       |                   |                   |
       |                   |              Kotlin Controllers
       |                   |                   |
       |                   |              Android APIs
       |                   |                   |
       |                   |              Sarvam Bulbul
       |                   |                   |
       +-------------------+-------------------+
                           |
                    Shared Guidance Engine
                           |
                    Floating Assistant
                           |
                   Animated Hand / Cards
```

The important architectural principle is **separation of concerns**.

Each feature has its own processing logic. Shared infrastructure is reused only where appropriate.

---

# 2. Technology stack

These are the technologies I recommend.

| Layer | Technology | Purpose |
|---|---|---|
| Mobile application | React Native | Main application interface |
| Application language | TypeScript | UI and application logic |
| Native Android | Kotlin | Device operations and native functionality |
| Audio recording | Android native audio APIs | Capture Malayalam speech |
| Speech recognition | Sarvam Saaras v4 | Malayalam audio to text |
| Intent understanding | Rule engine + Sarvam-105B | Interpret natural-language requests |
| Backend | FastAPI | Secure communication with Sarvam |
| Text-to-speech | Sarvam Bulbul v3 | Generate spoken Malayalam responses |
| Device control | Android APIs | Perform supported settings operations |
| Visual guidance | Existing native overlay | Animated hand guidance |

### Important Sarvam model choices

I checked the current official documentation.

**Speech-to-text: Saaras v4**

Use `saaras:v4`.

It supports Malayalam, and offers several transcription modes:

- `transcribe`: Native-script transcription.
- `codemix`: Preserves English words within mixed-language speech.
- `verbatim`: Includes fillers and repetitions.
- `translit`: Romanized output.
- `translate`: English translation.

For our application, test both `transcribe` and `codemix`. [Sarvam AI Developer Documentation](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/overview?utm_source=chatgpt.com)

**Intent understanding: Sarvam-105B**

Use the Chat Completions API to convert natural-language transcripts into structured commands. It supports structured JSON output using JSON Schema. [Sarvam AI Developer Documentation](https://docs.sarvam.ai/api/token-factory/chat-completions?utm_source=chatgpt.com)

**Text-to-speech: Bulbul v3**

Use `bulbul:v3` with `language_code: "ml-IN"`.

I recommend starting with v3 because its documentation explicitly lists Malayalam support. We should test the available Malayalam voice options before settling on a speaker. [Sarvam AI Developer Documentation](https://docs.sarvam.ai/api/api-guides-tutorials/models/bulbul?utm_source=chatgpt.com)

Official references:

- [Sarvam Saaras Documentation](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/overview?utm_source=chatgpt.com)
- [Sarvam Chat Completions Documentation](https://docs.sarvam.ai/api/token-factory/chat-completions?utm_source=chatgpt.com)
- [Sarvam Bulbul Documentation](https://docs.sarvam.ai/api/api-guides-tutorials/models/bulbul?utm_source=chatgpt.com)

---

# 3. Complete end-to-end workflow

Let's follow one real interaction.

The elderly person says:

**"Brightness kurakkan kaanichu tharumo?"**

The expected system behaviour is to understand that the person wants to learn how to decrease brightness, rather than decrease it automatically.

### Stage 1: Voice input

The user opens the Voice Assistant screen.

They tap the microphone.

The application:

1. Checks microphone permission.
2. Starts recording.
3. Displays a recording indicator.
4. Captures the audio.
5. Stops recording when the user taps Stop.
6. Finalises the audio file.

For the initial implementation, use push-to-talk rather than continuous listening.

### Stage 2: Speech recognition

The audio is sent to our FastAPI backend.

The backend calls Sarvam Saaras v4.

```text
Audio
  |
  v
FastAPI
  |
  v
Sarvam Saaras v4
  |
  v
Malayalam Transcript
```

Example transcript:

```text
ബ്രൈറ്റ്നസ് കുറയ്ക്കാൻ കാണിച്ചു തരാമോ?
```

The backend returns the transcript to the mobile application.

### Stage 3: Intent recognition

The transcript goes through our intent engine.

The engine identifies:

- Setting: BRIGHTNESS
- Mode: GUIDE
- Action: DECREASE
- Target: BRIGHTNESS_SLIDER

It produces a structured command.

```json
{
  "intent": "CONTROL_DEVICE_SETTING",
  "setting": "BRIGHTNESS",
  "mode": "GUIDE",
  "action": "DECREASE",
  "target": "BRIGHTNESS_SLIDER",
  "interaction": "DRAG_LEFT",
  "requires_confirmation": false
}
```

### Stage 4: Command validation

Before executing anything, Kotlin validates the command.

It checks:

- Is this an allowed intent?
- Is the setting supported?
- Is the action supported?
- Does the operation require permission?
- Does the requested mode match the action?

The AI cannot directly execute Android operations.

It can only request a predefined action.

### Stage 5: Action execution or guidance

This is where the two modes differ.

**EXECUTE mode**

For:

"Brightness kurakku."

The application:

1. Checks `WRITE_SETTINGS` access.
2. Uses the Android brightness API.
3. Reduces brightness.
4. Reads the updated value.
5. Confirms success.

**GUIDE mode**

For:

"Brightness kurakkan kaanichu thaa."

The application eventually:

1. Opens the appropriate Android interface.
2. Identifies the brightness slider.
3. Retrieves its accessible screen bounds.
4. Positions the existing animated hand.
5. Demonstrates the drag gesture.
6. Detects whether the user completed the action.
7. Confirms the outcome.

For our first implementation, we will build the GUIDE intent and response contract, but the actual brightness-bar identification and hand animation will be implemented in the subsequent guidance phase.

### Stage 6: Malayalam response

After the action or guidance result, the response generator creates a Malayalam sentence.

Example:

"ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കാൻ ഞാൻ കാണിച്ചു തരാം."

The backend sends this to Bulbul v3.

The generated audio is played through the Android application.

The response is also displayed as text.

---

# 4. Intent recognition architecture

This is one of the most important parts of the project.

We should not simply identify keywords.

The system must understand what the user wants to accomplish.

For example:

| Spoken sentence | Setting | Mode | Action |
|---|---|---|---|
| Brightness kurakku | Brightness | EXECUTE | DECREASE |
| Brightness koottu | Brightness | EXECUTE | INCREASE |
| Brightness kurakkan engane? | Brightness | GUIDE | DECREASE |
| Brightness kurakkan kaanichu thaa | Brightness | GUIDE | DECREASE |
| Screen valare bright aanu | Brightness | CLARIFY | DECREASE? |
| Wi-Fi on aakku | Wi-Fi | EXECUTE_OR_ASSIST | ENABLE |
| Wi-Fi on aakkan padippikku | Wi-Fi | GUIDE | ENABLE |
| Volume kurachu thaa | Volume | EXECUTE | DECREASE |

## Hybrid intent engine

I recommend two layers.

### Layer A: Rule-based intent matching

Common commands are identified using deterministic rules.

For example:

```text
kurakku / kuraykku / korakku  -> DECREASE
koottu / vardhippikku         -> INCREASE
on aakku / on cheyyu          -> ENABLE
off aakku / off cheyyu        -> DISABLE
kaanichu thaa                  -> GUIDE
padippikku                     -> GUIDE
engane                         -> GUIDE / CLARIFY
```

These are initial examples. We should expand the vocabulary using actual Malayalam speakers and test recordings.

### Layer B: Sarvam-105B

If the rule engine cannot confidently understand the sentence, send the transcript to Sarvam-105B.

The model returns structured JSON.

Use strict JSON Schema output where supported.

Do not let the LLM invent arbitrary actions.

---

# 5. Complete command schema

I recommend establishing a common schema for every voice command.

This is the contract between the intent engine and Kotlin.

## A. VoiceCommand

```json
{
  "command_id": "uuid",
  "transcript": "ബ്രൈറ്റ്നസ് കുറയ്ക്കാൻ കാണിച്ചു തരാമോ?",
  "language": "ml-IN",
  "intent": "CONTROL_DEVICE_SETTING",
  "setting": "BRIGHTNESS",
  "mode": "GUIDE",
  "action": "DECREASE",
  "parameters": {
    "amount": "MODERATE",
    "target": "BRIGHTNESS_SLIDER",
    "interaction": "DRAG_LEFT"
  },
  "confidence": 0.96,
  "requires_confirmation": false,
  "response": {
    "text_ml": "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കാൻ ഞാൻ കാണിച്ചു തരാം."
  }
}
```

The confidence value is an estimate from the intent engine, not a calibrated probability.

The backend and application must validate it before execution.

## B. Supported enums

**Setting**

```typescript
type DeviceSetting =
  | "BRIGHTNESS"
  | "MEDIA_VOLUME"
  | "WIFI"
  | "BLUETOOTH"
  | "MOBILE_DATA"
  | "DISPLAY_SETTINGS"
  | "SOUND_SETTINGS"
  | "UNKNOWN";
```

**Mode**

```typescript
type AssistanceMode =
  | "EXECUTE"
  | "GUIDE"
  | "CLARIFY";
```

**Action**

```typescript
type DeviceAction =
  | "INCREASE"
  | "DECREASE"
  | "ENABLE"
  | "DISABLE"
  | "SET_VALUE"
  | "OPEN_SETTINGS"
  | "UNKNOWN";
```

**Interaction**

```typescript
type GuidanceInteraction =
  | "DRAG_LEFT"
  | "DRAG_RIGHT"
  | "TAP"
  | "SWIPE_DOWN"
  | "SWIPE_UP"
  | "NONE";
```

## C. Example: Direct brightness adjustment

```json
{
  "setting": "BRIGHTNESS",
  "mode": "EXECUTE",
  "action": "DECREASE",
  "parameters": {
    "amount": "MODERATE"
  }
}
```

## D. Example: Guided brightness adjustment

```json
{
  "setting": "BRIGHTNESS",
  "mode": "GUIDE",
  "action": "DECREASE",
  "parameters": {
    "target": "BRIGHTNESS_SLIDER",
    "interaction": "DRAG_LEFT"
  }
}
```

## E. Example: Clarification

User:

"Screen nannakku."

The intention is ambiguous.

Expected response:

```json
{
  "setting": "UNKNOWN",
  "mode": "CLARIFY",
  "action": "UNKNOWN",
  "requires_confirmation": true,
  "clarification_ml": "സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടണോ കുറയ്ക്കണോ?"
}
```

This prevents the application from performing an unintended operation.

---

# 6. Action Registry

The Action Registry defines everything the AI is allowed to request.

This should be maintained in the application, not generated dynamically by the LLM.

| Action ID | Setting | Mode | Android implementation |
|---|---|---|---|
| DECREASE_BRIGHTNESS | Brightness | EXECUTE | Settings.System |
| INCREASE_BRIGHTNESS | Brightness | EXECUTE | Settings.System |
| GUIDE_BRIGHTNESS_DECREASE | Brightness | GUIDE | Guidance Engine |
| GUIDE_BRIGHTNESS_INCREASE | Brightness | GUIDE | Guidance Engine |
| DECREASE_VOLUME | Media volume | EXECUTE | AudioManager |
| INCREASE_VOLUME | Media volume | EXECUTE | AudioManager |
| ENABLE_WIFI | Wi-Fi | EXECUTE_OR_ASSIST | Settings Panel |
| DISABLE_WIFI | Wi-Fi | EXECUTE_OR_ASSIST | Settings Panel |
| GUIDE_WIFI_ENABLE | Wi-Fi | GUIDE | Guidance Engine |
| ENABLE_BLUETOOTH | Bluetooth | EXECUTE_OR_ASSIST | System confirmation |
| DISABLE_BLUETOOTH | Bluetooth | EXECUTE_OR_ASSIST | System settings |
| GUIDE_BLUETOOTH_ENABLE | Bluetooth | GUIDE | Guidance Engine |
| OPEN_INTERNET_SETTINGS | Internet | EXECUTE | Android Settings Panel |

An important distinction:

`EXECUTE_OR_ASSIST` is an internal implementation outcome, not an unrestricted Android permission.

For example, Android restricts direct Wi-Fi toggling for ordinary applications targeting Android 10 or later. We should use supported system interfaces instead. [Android Developers](https://developer.android.com/reference/android/net/wifi/WifiManager?utm_source=chatgpt.com)

---

# 7. Kotlin architecture

Keep the native Android layer modular.

I recommend this structure:

```text
android/
  app/src/main/java/.../
    voice/
      VoiceAssistantModule.kt
      VoiceSessionManager.kt
      AudioRecorder.kt

      intent/
        IntentProcessor.kt
        IntentValidator.kt
        CommandParser.kt

      actions/
        ActionRegistry.kt
        DeviceActionDispatcher.kt
        BrightnessController.kt
        VolumeController.kt
        WifiController.kt
        BluetoothController.kt
        SettingsNavigationController.kt

      guidance/
        GuidanceRequest.kt
        GuidanceDispatcher.kt

      models/
        VoiceCommand.kt
        VoiceResult.kt
        ActionResult.kt
        VoiceState.kt
```

### Responsibility of each component

| Component | Responsibility |
|---|---|
| VoiceSessionManager | Manages the complete voice session |
| AudioRecorder | Captures microphone audio |
| IntentProcessor | Receives structured intent |
| IntentValidator | Validates the command |
| ActionRegistry | Checks supported actions |
| DeviceActionDispatcher | Routes the command |
| BrightnessController | Handles brightness |
| VolumeController | Handles media volume |
| WifiController | Opens supported Wi-Fi controls |
| BluetoothController | Handles supported Bluetooth requests |
| GuidanceDispatcher | Sends GUIDE commands to the existing guidance system |

The existing AccessibilityService must remain untouched unless a specific integration point is genuinely required.

---

# 8. FastAPI backend architecture

For production-quality API-key protection, I recommend a small backend.

The mobile application must never contain the Sarvam API key.

```text
                 MOBILE APPLICATION
                         |
                    HTTPS Request
                         |
                         v
                  FASTAPI BACKEND
                         |
               +---------+---------+
               |         |         |
               v         v         v
             STT       Intent      TTS
               |         |         |
               v         v         v
           Saaras     Sarvam     Bulbul
                       105B
               |         |         |
               +---------+---------+
                         |
                    API Response
                         |
                         v
                 MOBILE APPLICATION
```

The backend acts as a secure processing gateway.

It does not need to store audio or transcripts.

## Suggested backend structure

```text
backend/
  app/
    main.py

    api/
      voice_routes.py

    services/
      sarvam_stt.py
      intent_service.py
      sarvam_tts.py

    schemas/
      voice_request.py
      voice_response.py
      intent_schema.py

    core/
      config.py
      security.py
      logging.py

  requirements.txt
  .env.example
```

## API endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/voice/transcribe` | Audio to transcript |
| POST | `/api/v1/voice/understand` | Transcript to structured intent |
| POST | `/api/v1/voice/speak` | Malayalam text to audio |
| GET | `/api/v1/health` | Backend health check |

### Endpoint 1: Transcription

Request: multipart audio upload.

Response:

```json
{
  "request_id": "uuid",
  "transcript": "ബ്രൈറ്റ്നസ് കുറയ്ക്കൂ",
  "language": "ml-IN",
  "mode": "transcribe",
  "status": "SUCCESS"
}
```

### Endpoint 2: Intent understanding

Request:

```json
{
  "request_id": "uuid",
  "transcript": "ബ്രൈറ്റ്നസ് കുറയ്ക്കാൻ കാണിച്ചു തരാമോ?",
  "language": "ml-IN"
}
```

Response:

```json
{
  "request_id": "uuid",
  "intent": {
    "setting": "BRIGHTNESS",
    "mode": "GUIDE",
    "action": "DECREASE",
    "parameters": {
      "target": "BRIGHTNESS_SLIDER",
      "interaction": "DRAG_LEFT"
    },
    "confidence": 0.96,
    "requires_confirmation": false
  },
  "response_ml": "ശരി, ഞാൻ കാണിച്ചു തരാം."
}
```

### Endpoint 3: Text-to-speech

Request:

```json
{
  "text": "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കാം.",
  "language_code": "ml-IN"
}
```

Response:

```json
{
  "request_id": "uuid",
  "audio_format": "wav",
  "audio_base64": "<audio-data>"
}
```

For production, we can also return audio as a streaming response instead of base64.

Sarvam's current REST speech-to-text endpoint accepts short audio clips up to 30 seconds. The REST TTS endpoint returns base64-encoded audio, while its streaming endpoint returns audio bytes progressively. [Sarvam AI Developer Documentation](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/rest-api?utm_source=chatgpt.com)

---

# 9. Voice Assistant state machine

This is essential for preventing conflicting operations.

The application should have a clear state machine.

```text
           IDLE
             |
             v
         RECORDING
             |
             v
      PROCESSING_AUDIO
             |
             v
        TRANSCRIBING
             |
             v
     UNDERSTANDING_INTENT
             |
       +-----+------+
       |            |
       v            v
   CLARIFY       VALIDATING
       |            |
       v            v
   WAITING       EXECUTING
       |            |
       |            v
       |         VERIFYING
       |            |
       +------------+
             |
             v
      GENERATING_RESPONSE
             |
             v
        PLAYING_AUDIO
             |
             v
            IDLE
```

Additional states:

- ERROR
- CANCELLED
- AWAITING_SYSTEM_CONFIRMATION
- AWAITING_USER_GUIDANCE

The application must prevent:

- Recording while another recording is active.
- Executing a cancelled command.
- Playing audio while recording.
- Starting multiple device actions simultaneously.
- Leaving the microphone active after navigation or cancellation.

---

# 10. Android device-control implementation

We need to be particularly careful here because Android restricts some operations.

| Setting | Technical implementation | Important requirement |
|---|---|---|
| Brightness | `Settings.System` | User-granted `WRITE_SETTINGS` |
| Media volume | `AudioManager` | Validate volume range |
| Wi-Fi | `Settings.Panel.ACTION_WIFI` | User interacts with system UI |
| Internet | `Settings.Panel.ACTION_INTERNET_CONNECTIVITY` | System panel |
| Bluetooth enable | `ACTION_REQUEST_ENABLE` | System confirmation |
| Bluetooth disable | Supported system settings | User interaction |
| Display settings | Settings Intent | System navigation |

For brightness, Android requires the application to declare `WRITE_SETTINGS` and obtain explicit user approval through the system settings screen. [Android Developers](https://developer.android.com/reference/android/provider/Settings.System?utm_source=chatgpt.com)

For Wi-Fi, use the Android Settings Panel rather than attempting a prohibited direct toggle. The system provides an Internet Panel and Wi-Fi Panel. [Android Developers](https://developer.android.com/reference/android/provider/Settings.Panel?utm_source=chatgpt.com)

For our future GUIDE mode, the native guidance engine must inspect the actual interface before positioning the hand. It must never assume fixed coordinates.

---

# 11. Future animated-hand integration schema

Even though we are not implementing the hand-guidance functionality in the first phase, we should define its contract now.

The voice assistant should produce a `GuidanceRequest`.

Example:

```json
{
  "guidance_id": "uuid",
  "setting": "BRIGHTNESS",
  "action": "DECREASE",
  "target_element": "BRIGHTNESS_SLIDER",
  "target_application": "ANDROID_SYSTEM_UI",
  "expected_interaction": {
    "type": "DRAG",
    "direction": "LEFT"
  },
  "verification": {
    "type": "SETTING_VALUE_CHANGE",
    "setting": "BRIGHTNESS",
    "expected": "DECREASE"
  },
  "instruction_ml": "ബ്രൈറ്റ്നസ് സ്ലൈഡർ ഇടത്തോട്ട് നീക്കൂ."
}
```

The existing guidance engine will eventually receive this request.

It will then:

1. Open or navigate to the required interface.
2. Inspect accessible UI elements.
3. Identify the target element.
4. Retrieve its screen bounds.
5. Position the animated hand.
6. Demonstrate the interaction.
7. Monitor user completion.
8. Verify the result.
9. Report success or failure.

This means the voice assistant does not need to know how the hand is animated. It only needs to provide a validated guidance request.

That is good modular design.

---

# 12. Privacy and security architecture

This feature processes microphone audio, so privacy needs particular attention.

Our requirements:

- Push-to-talk only.
- Explicit microphone permission.
- Visible recording indicator.
- No continuous listening.
- No permanent audio storage.
- No unnecessary transcript storage.
- Secure HTTPS communication.
- Sarvam API key stored only on the backend.
- Backend request size and duration limits.
- No arbitrary AI-generated Android commands.
- Validate all actions against the Action Registry.

One additional point: because audio is sent to Sarvam's cloud API, the onboarding screen must disclose this. Local-first processing applies to device control, but speech recognition and speech generation use cloud services in this architecture.

---

# 13. Implementation roadmap

I recommend implementing this in clearly separated phases.

| Phase | Deliverable | Definition of done |
|---|---|---|
| 1 | Audio capture | Record and stop Malayalam audio reliably |
| 2 | Saaras integration | Accurate Malayalam transcription on Nothing Phone (1) |
| 3 | Intent engine | Convert natural Malayalam into validated structured commands |
| 4 | Action Registry | Allow only predefined supported actions |
| 5 | Brightness control | Voice changes actual screen brightness |
| 6 | Volume control | Voice changes actual media volume |
| 7 | Wi-Fi/Bluetooth | Supported system controls open correctly |
| 8 | Bulbul integration | Assistant speaks Malayalam |
| 9 | EXECUTE/GUIDE separation | Both modes produce correct behaviour |
| 10 | Full integration | End-to-end voice assistant works |
| 11 | Regression tests | Call and message assistants remain unaffected |

After this, we implement the visual guidance phase using the existing animated hand.

---

# 14. Master implementation specification for your coding AI

The following is the complete architecture and implementation brief. Give this to your coding agent before asking it to modify the project.

# DIGITAL COMPANION
# Malayalam Voice Assistant – Architecture and Implementation Specification

## 1. PROJECT OBJECTIVE

Implement a complete Malayalam voice-driven smartphone assistance module within the EXISTING Digital Companion Android application.

The assistant must understand natural Malayalam speech, including Malayalam-English code-mixed expressions.

It must identify the user's intention and determine whether the user wants:

1. EXECUTE – Perform a supported device operation.
2. GUIDE – Demonstrate how to perform the operation using the existing animated hand guidance system.
3. CLARIFY – Ask the user for clarification when the request is ambiguous.

The implementation must be modular, secure, Android-compatible and extensible.

This is not a new application.

## 2. EXISTING APPLICATION PROTECTION

The existing application already contains:

- Intelligent Call Assistance.
- Message Intelligence.
- A working AccessibilityService.
- Working Google Messages message extraction.
- Message classification functionality.
- Existing calling and floating guidance infrastructure.

Before making any changes, inspect the complete existing codebase.

Document:

- Existing project structure.
- React Native components.
- Kotlin native modules.
- AccessibilityService implementation.
- Call monitoring.
- Message extraction.
- Message classification.
- Floating overlay.
- Start/Stop management.
- Existing permissions.
- Expo and Android configuration.

STRICT REQUIREMENTS:

- Do not create a new React Native project.
- Do not create a duplicate AccessibilityService.
- Do not replace the existing AccessibilityService.
- Do not rewrite Call Assistant.
- Do not rewrite Message Intelligence.
- Do not modify the existing message extraction mechanism.
- Do not modify call-state monitoring.
- Do not introduce unnecessary changes to existing permissions.
- Do not remove existing features.
- Do not change existing functionality to accommodate the new voice module unless absolutely necessary and backward-compatible.

Implement Voice Assistant as an isolated module.

## 3. TECHNOLOGY STACK

Mobile:
- React Native.
- TypeScript.

Android:
- Kotlin.
- Android native audio APIs.
- Android system settings APIs.
- Android AudioManager.
- Android system Settings Panels.

Backend:
- FastAPI.
- Secure environment-based API credentials.

AI:
- Sarvam Saaras v4.
- Sarvam-105B Chat Completions.
- Sarvam Bulbul v3.

Use the latest official Sarvam API documentation when implementing requests.

Do not invent endpoints, request parameters or speaker IDs.

## 4. FEATURE ARCHITECTURE

Create the following logical components:

A. Voice Input Layer
- Microphone permission.
- Audio capture.
- Recording lifecycle.
- Recording cancellation.

B. Speech Recognition Layer
- Sarvam Saaras v4.
- Malayalam transcription.
- Code-mixed transcription.

C. Intent Understanding Layer
- Rule-based matching.
- Sarvam-105B fallback.
- Structured command generation.

D. Validation Layer
- JSON schema validation.
- Supported action validation.
- Parameter validation.
- Confidence and ambiguity handling.

E. Action Layer
- Action Registry.
- DeviceActionDispatcher.
- BrightnessController.
- VolumeController.
- WifiController.
- BluetoothController.
- SettingsNavigationController.

F. Guidance Layer
- GuidanceRequest.
- GuidanceDispatcher.
- Integration interface for existing animated hand.

G. Response Layer
- Malayalam response generation.
- Sarvam Bulbul v3.
- Native audio playback.
- Text response display.

## 5. VOICE SESSION LIFECYCLE

Implement an explicit state machine.

States:

IDLE
RECORDING
PROCESSING_AUDIO
TRANSCRIBING
UNDERSTANDING_INTENT
VALIDATING_COMMAND
AWAITING_CONFIRMATION
EXECUTING_ACTION
VERIFYING_ACTION
AWAITING_SYSTEM_CONFIRMATION
AWAITING_USER_GUIDANCE
GENERATING_RESPONSE
PLAYING_RESPONSE
ERROR
CANCELLED

Prevent invalid state transitions.

The microphone must never remain active after cancellation or screen exit.

Only one voice session should run at a time.

## 6. AUDIO CAPTURE

Implement push-to-talk.

Flow:

1. User taps microphone.
2. Request RECORD_AUDIO if needed.
3. Start recording.
4. Show visible recording state.
5. User speaks.
6. User taps Stop.
7. Finalise audio.
8. Validate file.
9. Submit for transcription.

Requirements:

- Supported audio encoding.
- Match Sarvam API audio requirements.
- Configurable maximum duration.
- Handle empty audio.
- Handle recording errors.
- Release resources.
- Avoid permanent storage.
- Support cancellation.
- Handle permission denial.

Do not implement always-on listening.

## 7. SPEECH RECOGNITION

Use Sarvam Saaras v4.

Model:
saaras:v4

Language:
ml-IN

Evaluate:

- transcribe
- codemix

The backend must receive audio and call Sarvam securely.

Return:

{
  "request_id": "uuid",
  "transcript": "ബ്രൈറ്റ്നസ് കുറയ്ക്കൂ",
  "language": "ml-IN",
  "mode": "transcribe",
  "status": "SUCCESS"
}

Test real Malayalam recordings on the physical Nothing Phone (1).

Do not consider API connectivity alone proof of successful speech recognition.

## 8. INTENT UNDERSTANDING

Implement a hybrid intent engine.

First use deterministic local rules for common Malayalam and code-mixed commands.

If the meaning cannot be determined confidently, use Sarvam-105B.

The model must return strict structured JSON.

Do not allow free-form model output to reach Android action controllers.

Recognise:

- Setting.
- Requested action.
- Assistance mode.
- Parameters.
- Target UI element, when guidance is requested.
- Interaction type.
- Whether clarification is needed.
- Malayalam response text.

## 9. CANONICAL VOICE COMMAND SCHEMA

Use a validated structure equivalent to:

{
  "command_id": "uuid",
  "transcript": "ബ്രൈറ്റ്നസ് കുറയ്ക്കാൻ കാണിച്ചു തരാമോ?",
  "language": "ml-IN",
  "intent": "CONTROL_DEVICE_SETTING",
  "setting": "BRIGHTNESS",
  "mode": "GUIDE",
  "action": "DECREASE",
  "parameters": {
    "amount": "MODERATE",
    "target": "BRIGHTNESS_SLIDER",
    "interaction": "DRAG_LEFT"
  },
  "confidence": 0.96,
  "requires_confirmation": false,
  "response_ml": "ശരി, ഞാൻ കാണിച്ചു തരാം."
}

Validate all fields.

Do not accept unknown settings or actions.

Use UNKNOWN and CLARIFY when necessary.

Confidence must not be treated as a calibrated probability.

## 10. ASSISTANCE MODES

EXECUTE:

The application performs a supported operation directly, subject to Android permissions and restrictions.

GUIDE:

The application produces a GuidanceRequest for the existing visual guidance infrastructure.

CLARIFY:

The application asks the user a Malayalam question before proceeding.

Examples:

"Brightness kurakku"
-> EXECUTE / BRIGHTNESS / DECREASE

"Brightness kurakkan kaanichu thaa"
-> GUIDE / BRIGHTNESS / DECREASE

"Screen nannakku"
-> CLARIFY

## 11. ACTION REGISTRY

Maintain an allowlist of supported actions.

Initial actions:

BRIGHTNESS:
- INCREASE_BRIGHTNESS
- DECREASE_BRIGHTNESS
- SET_BRIGHTNESS

MEDIA VOLUME:
- INCREASE_MEDIA_VOLUME
- DECREASE_MEDIA_VOLUME
- SET_MEDIA_VOLUME

WI-FI:
- ENABLE_WIFI
- DISABLE_WIFI
- OPEN_WIFI_SETTINGS
- GUIDE_WIFI_ENABLE
- GUIDE_WIFI_DISABLE

BLUETOOTH:
- ENABLE_BLUETOOTH
- DISABLE_BLUETOOTH
- OPEN_BLUETOOTH_SETTINGS
- GUIDE_BLUETOOTH_ENABLE
- GUIDE_BLUETOOTH_DISABLE

NAVIGATION:
- OPEN_DISPLAY_SETTINGS
- OPEN_SOUND_SETTINGS
- OPEN_INTERNET_SETTINGS

Do not allow the model to generate new action identifiers.

## 12. ANDROID ACTION CONTROLLERS

Implement separate Kotlin controllers.

BrightnessController:
- Check WRITE_SETTINGS access.
- Use Settings.System.
- Request special permission when needed.
- Apply bounded values.
- Verify resulting brightness.

VolumeController:
- Use AudioManager.
- Initially control media volume only.
- Bound values to the permitted range.
- Verify resulting volume.

WifiController:
- Do not depend on direct WifiManager.setWifiEnabled() for modern ordinary applications.
- Use Settings.Panel.ACTION_WIFI or another supported Android interface.
- Verify state where possible.
- Clearly distinguish opened settings from successfully enabled Wi-Fi.

BluetoothController:
- Use supported system-mediated activation.
- Use ACTION_REQUEST_ENABLE where appropriate.
- Use system settings for disabling.
- Do not silently bypass confirmation.

SettingsNavigationController:
- Open appropriate system settings interfaces.
- Handle unavailable intents safely.

## 13. EXECUTION RESULT SCHEMA

Every controller returns a structured result:

{
  "command_id": "uuid",
  "status": "SUCCESS",
  "action": "DECREASE_BRIGHTNESS",
  "execution_type": "DIRECT",
  "verified": true,
  "previous_value": 75,
  "current_value": 60,
  "message_ml": "സ്ക്രീനിന്റെ തെളിച്ചം കുറച്ചിട്ടുണ്ട്."
}

Allowed status values:

SUCCESS
PARTIAL_SUCCESS
REQUIRES_USER_ACTION
PERMISSION_REQUIRED
UNSUPPORTED
FAILED
CANCELLED

Do not report SUCCESS when only a settings screen has been opened.

## 14. GUIDANCE REQUEST CONTRACT

For GUIDE mode, create:

{
  "guidance_id": "uuid",
  "setting": "BRIGHTNESS",
  "action": "DECREASE",
  "target_element": "BRIGHTNESS_SLIDER",
  "target_application": "ANDROID_SYSTEM_UI",
  "expected_interaction": {
    "type": "DRAG",
    "direction": "LEFT"
  },
  "verification": {
    "type": "SETTING_VALUE_CHANGE",
    "setting": "BRIGHTNESS",
    "expected": "DECREASE"
  },
  "instruction_ml": "ബ്രൈറ്റ്നസ് സ്ലൈഡർ ഇടത്തോട്ട് നീക്കൂ."
}

For this implementation phase:

- Implement the GuidanceRequest schema.
- Implement the GuidanceDispatcher interface.
- Return a structured guidance result.
- Preserve compatibility with the existing hand-guidance infrastructure.

Do not invent slider coordinates.

The actual brightness slider identification and hand positioning will be implemented in the dedicated guidance phase.

## 15. BACKEND API

Use FastAPI.

Endpoints:

POST /api/v1/voice/transcribe
POST /api/v1/voice/understand
POST /api/v1/voice/speak
GET /api/v1/health

Use:

- Pydantic request schemas.
- Response validation.
- Secure environment variables.
- HTTPS.
- Timeouts.
- Request size limits.
- Rate limiting appropriate to the application.
- Error handling.
- Minimal logging.

Never expose SARVAM_API_KEY in the Android application.

Do not store audio or transcripts permanently.

## 16. SARVAM TTS

Use:

Model: bulbul:v3
Language: ml-IN

Select and verify a supported Malayalam speaker.

Use short, simple and friendly responses.

Return audio and text.

Use native Android playback.

Prevent playback from overlapping with recording.

Provide text fallback if TTS fails.

## 17. PRIVACY

- Explicit microphone permission.
- Push-to-talk only.
- Visible recording indicator.
- No continuous listening.
- No permanent audio storage.
- No unnecessary transcript retention.
- Secure API communication.
- Sarvam key stored only on backend.
- Clear cloud-processing disclosure.
- No automatic execution of arbitrary AI instructions.

Do not send call or SMS content to Sarvam through the voice feature.

## 18. ERROR HANDLING

Handle:

- Microphone permission denied.
- Audio recording failure.
- Empty audio.
- Poor transcription.
- Sarvam API unavailable.
- Backend unavailable.
- Invalid model response.
- Unsupported command.
- Ambiguous command.
- Android permission missing.
- Unsupported Android operation.
- System settings intent unavailable.
- Device operation failure.
- TTS failure.
- Playback failure.
- User cancellation.

Use understandable Malayalam error responses wherever possible.

## 19. PHYSICAL DEVICE TESTING

Target device:

Nothing Phone (1).

Test natural Malayalam and code-mixed commands.

Include:

- Brightness kurakku.
- Brightness koottu.
- Brightness kurakkan kaanichu thaa.
- Screen valare bright aanu.
- Volume kurakku.
- Wi-Fi on aakku.
- Wi-Fi on aakkan padippikku.
- Bluetooth on cheyyu.
- Internet settings kaanichu thaa.

Test different speakers and speaking speeds.

Test background noise and transcription errors.

Verify actual Android state changes.

## 20. REGRESSION TESTING

Verify that the following remain unchanged:

- Call Assistant.
- Incoming call detection.
- Call context rules.
- Message Intelligence.
- Google Messages long-press detection.
- Message extraction.
- Message classification.
- Existing floating hand.
- Existing AccessibilityService.
- Existing Start/Stop behaviour.

Do not introduce duplicate services.

## 21. IMPLEMENTATION ORDER

Phase 1: Inspect existing architecture.

Phase 2: Implement microphone and recording lifecycle.

Phase 3: Implement Saaras v4 integration.

Phase 4: Implement structured intent processing.

Phase 5: Implement Action Registry and validation.

Phase 6: Implement brightness and volume control.

Phase 7: Implement Wi-Fi and Bluetooth system-mediated controls.

Phase 8: Implement Bulbul Malayalam responses.

Phase 9: Implement EXECUTE/GUIDE/CLARIFY separation.

Phase 10: Integrate with the existing application.

Phase 11: Test on Nothing Phone (1).

Phase 12: Regression test existing features.

Do not attempt to implement every phase in one unverified code-generation step.

## 22. COMPLETION REQUIREMENTS

The voice feature is complete when:

1. The user can record a Malayalam command.
2. Saaras produces an understandable transcript.
3. The intent engine identifies the requested setting and operation.
4. EXECUTE, GUIDE and CLARIFY are distinguished correctly.
5. The command passes validation.
6. Supported Android actions work.
7. Restricted operations use system-mediated interactions.
8. Results are verified where possible.
9. Bulbul produces spoken Malayalam responses.
10. The entire flow works on the physical Nothing Phone (1).
11. Existing Call Assistant and Message Intelligence remain functional.

Report separately:

- Implemented and physically verified.
- Implemented but not physically verified.
- Android-restricted operations.
- Known limitations.
- Remaining work.

FINAL OBJECTIVE:

Build a reliable Malayalam voice assistant that allows senior citizens to communicate naturally with their smartphones.

The system must understand what they want, perform supported operations when requested, and guide them visually when they want to learn how to do something.

The existing Call Assistant and Message Intelligence must remain intact.

---

# 15. My recommendations before you start coding

There are three technical decisions worth emphasising.

### A. Use Sarvam for language understanding, not device authority

Sarvam should understand:

"Brightness kurakkan kaanichu thaa."

It should return:

`BRIGHTNESS + GUIDE + DECREASE`

It must never directly decide which Android API to call or generate executable instructions.

Kotlin owns device control.

### B. Make the voice assistant work even if TTS fails

Suppose the user asks to decrease brightness, and the operation succeeds, but Sarvam Bulbul is temporarily unavailable.

The application should still display the Malayalam text response.

Speech synthesis must not be a dependency for successful device operations.

### C. Preserve the existing hand mechanism

The future hand-guidance implementation should reuse your existing animated hand rather than create a second unrelated animation system.

For brightness, the hand should eventually identify the actual slider through accessibility information, obtain its screen bounds, and demonstrate the correct movement.

It must not rely on fixed Nothing Phone screen coordinates.

---

## 16. What I would demonstrate to the hackathon judges

Once Phase 1 is implemented, demonstrate these four interactions:

| Demonstration | What it proves |
|---|---|
| "Brightness kurakku" | Malayalam understanding and direct Android control |
| "Brightness kurakkan kaanichu thaa" | Distinction between execution and guidance |
| "Volume kurakku" | Reusable action architecture |
| "Wi-Fi on aakku" | Understanding Android system restrictions and guided operations |

The second interaction is particularly important because it showcases your product's philosophy: **we don't just perform tasks for elderly people; we help them learn to perform those tasks independently.**

That's what differentiates Digital Companion from an ordinary voice assistant.