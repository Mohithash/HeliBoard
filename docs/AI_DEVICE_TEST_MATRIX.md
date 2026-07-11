# AI keyboard device-test matrix

Automated unit tests cover trigger parsing, editor-state validation, preview/cancel state, undo validation, safe configuration round trips, and offline request/response parsing for OpenAI, DeepSeek, and Gemini. They do not replace IME interaction tests.

No provider request is required for the configuration checks below. Live provider tests are opt-in and must use the tester's own key, non-sensitive fixture text, and an acknowledged request budget.

## Platform matrix

Run the interaction cases on portrait and landscape at least once per Android family.

| Target | Required environment | Focus |
| --- | --- | --- |
| API 26 / Android 8 | Emulator or physical device | Oldest representative IME/editor behavior |
| API 31 / Android 12 | Emulator or physical device | Insets, selection, and process recreation |
| API 34 / Android 14 | Emulator or physical device | Modern clipboard and background restrictions |
| API 35 / Android 15 | Emulator or physical device | Current stable IME behavior |
| API 36 / Android 16 | Emulator or physical device | Target/compile SDK behavior |

For each target, use a plain `EditText` app plus one messaging editor and one browser `contenteditable` field. Repeat privacy cases in a password field, an incognito/no-learning field where available, and a package on the AI denylist.

## Interaction cases

| Area | Steps | Expected result |
| --- | --- | --- |
| `@@` trigger | Enable remote AI and consent; configure a provider; type `Earlier sentence. this are wrong@@`. | Only the final sentence is submitted; trigger remains until the configured cleanup/accept path; no request occurs in blocked fields/apps. |
| Preview | Return a test rewrite, then inspect the confirmation UI. | Original and result are both visible; editor text is unchanged before Accept. |
| Accept | Accept while selection/cursor and source are unchanged. | One atomic replacement occurs and the keyboard remains responsive. |
| Stale edit | While a request is pending, move the cursor or alter source text. | Result is not applied to changed editor state. |
| Undo | Accept a rewrite and immediately choose Undo. | Exact original source and trigger are restored once. |
| Invalid undo | Accept, then edit or move the cursor before Undo. | Undo refuses to overwrite newer text. |
| Cancellation | Start a request and press Cancel; also switch apps/input fields mid-request. | Network work is disconnected, dialogs close, and no late result is applied. |
| Export | Export a configuration containing custom commands and all provider settings. | File contains no API keys, entered text, history, or usage counter. |
| Import | Import a valid v1 and v2 file, then a malformed/oversized file. | Valid changes are previewed and applied atomically; invalid input changes nothing. |
| Rotation/process death | Rotate or background/restore during working, preview, and undo dialogs. | No crash, leaked window, stale replacement, or cross-field result. |

## Provider UI and offline protocol cases

For each provider—OpenAI, DeepSeek, and Gemini—select it, save a clearly fake key such as `device-test-not-a-key`, close settings, reopen settings, and verify that the selected provider/model/base URL persist while the key is never displayed or exported. Do not press connection test or invoke an AI command with the fake key.

The unit suite validates each provider without network access:

```shell
./gradlew testDebugNoMinifyUnitTest --tests "helium314.keyboard.ai.AiClientTest"
```

If a release candidate requires true end-to-end provider verification, explicitly opt in and run one request per provider using the same non-sensitive fixture (`this are a test`) and minimum output cap. Confirm authorization failures are sanitized, cancellation works, and provider response text is shown only in preview. Remove each test key afterward.

## Result record

Record device model/emulator image, API level, app/editor, orientation, build commit, APK SHA-256, pass/fail, and a content-free issue reference. Never attach typed private text, API keys, or raw provider payloads.
