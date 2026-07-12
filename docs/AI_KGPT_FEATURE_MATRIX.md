# AI keyboard feature matrix

Audit target: [Eluea/KGPT](https://github.com/Eluea/KGPT), reviewed at commit
`0ed5928139a613b972cd0ec523953f3061d4be6e`. Its repository `LICENSE` is GNU GPL v3; HeliBoard+ and
upstream HeliBoard are also GPL-3.0-only. No KGPT source was copied: this implementation was designed against HeliBoard's
own IME APIs. KGPT is an LSPosed/Xposed
module with different process, UI, and editor assumptions, so its code is not directly reusable here.
Any future source-level reuse must retain copyright notices, source availability, and other GPLv3 obligations.

Status meanings: **Runtime wired** is reachable from the current app/IME; **foundation only** means
models, policies, or tests exist but there is no complete user-facing runtime path; **device-dependent**
requires compatible hardware/ROM behavior; **deferred** is not implemented.

| Capability | HeliBoard+ status | Notes |
|---|---|---|
| BYOK providers | Implemented | OpenAI, DeepSeek, Gemini, custom OpenAI-compatible endpoints, and Ollama/LAN. Ollama clear-text private-network access requires a separate opt-in. |
| Local provider | Runtime wired, deterministic subset | Ships deterministic offline language/script hints, transliteration, list conversion, extraction, and extractive summaries. No generative model is bundled; grammar/rewrite/translation report unavailable honestly. See `LOCAL_AI_MODELS.md`. |
| Provider profiles and fallback | Foundation only | Settings, ordering primitives, and an explicit cloud-fallback policy exist, but the IME coordinator currently invokes only the selected provider. Automatic runtime fallback is not shipped. |
| Model discovery / connection test | Implemented | Uses provider model-list endpoints and uploads no editor or synthetic prompt content. |
| Model manifests | Foundation only | Metadata validation and storage exist. Model catalog UI, download, checksum streaming, tokenizer loading, and inference runtime are not shipped. |
| Prompt shortcut after typed text | Implemented, initial | `@@` and enabled stored triggers run after a committed `@`; result applies only to an unchanged editor snapshot. |
| Grammar, improve, translate, summarize, explain, formal, casual | Implemented | Defaults and custom actions can be managed in settings. |
| Password/private/incognito protection | Implemented | Password, no-learning, incognito, disabled consent, work-profile, high-risk app, and configured app policy checks reject a request before networking. |
| Per-app allowlist/denylist | Implemented | Strict allowlist mode blocks every package not explicitly listed; denylist mode remains available. |
| Exact cloud transmission preview | Implemented | Optional per-request confirmation shows the exact minimized span and provider before any usage is recorded or network request begins. |
| Preview/accept/retry | Implemented | Typed and selected-text results require explicit acceptance. |
| Selected-text toolbar actions | Implemented | Optional AI toolbar key lists all enabled default/custom commands after safety gating. |
| Progress/cancel/undo UI | Implemented, initial | IME-attached dialogs provide cancellation and guarded one-level undo. An inline action strip would be more polished. |
| Streaming | Deferred | Direct REST currently returns a complete result; cancellation remains supported. |
| Smart actions | Implemented | Reply, bullets/checklist, extraction, emoji/professional reply, transliteration, and explain-word definitions. Local mode supports only the deterministic subset. |
| Reply chips/follow-ups/pinning | Foundation only | Reply parser, follow-up definitions, and normalized pin models exist, but there are no reply chips, follow-up controls, or pin management in the live keyboard UI. |
| Web search commands | Runtime wired, initial | HTTPS `{{query}}` templates, privacy-conscious presets, editor controls, confirmation, and explicit ACTION_VIEW intents are wired. Device/browser compatibility needs testing. |
| App-launch commands | Runtime wired, initial | Explicit package launcher intents and settings controls are wired; no QUERY_ALL_PACKAGES is used, so Android visibility limits apply. |
| AI configuration export/import | Implemented | SAF JSON schema v4 (with v1/v2/v3 import compatibility) includes safeguards, cleanup, profiles, cloud fallback, private-HTTP opt-in, app policy, and confirmation preferences. A detailed add/change/remove preview precedes one atomic preferences commit. API keys, typed text, prompt/result history, model files, usage counters, and clipboard history are excluded. |
| Usage safeguards | Implemented | Bounded local input/output caps, connect/read timeout, and synchronized daily request cap; no prompt history is stored. |
| Trigger cleanup | Implemented | Keep, remove trigger, or remove source+trigger after a confirmed successful external launch. Cleanup revalidates the editor snapshot; cancellation, launch failure, or stale state never consumes text. |
| Inline AI panel | Foundation only | Reducer and lifecycle state tests exist, but the runtime uses IME-attached dialogs. No inline panel or streaming UI is shipped. |
| Hooking or modifying other apps | Not suitable | Conflicts with HeliBoard's keyboard-native architecture and raises security/compatibility risk. |
| Root background clipboard history | Runtime wired, device-dependent | Explicit opt-in, persistent foreground notification, encrypted repository, retention controls, and manager are wired. Capture depends on ROM-specific root clipboard commands and is not portable across Android devices. |
| Text-expander snippets | Implemented | Unique shortcuts, case/boundary controls, space/tab/enter/explicit delimiters, multiple templates with Ask/First/Random/Sequential selection, cursor/date/time/date-offset variables, bounded snippet references, and sensitive-editor/stale-snapshot gates. |

## Security invariants

- API keys are AES-GCM encrypted with Android Keystore and excluded from backup/device transfer.
- Prompt text and keys are never logged.
- Remote AI is opt-in twice: disclosure consent and a separate enable switch.
- Remote AI can be limited to an exact package allowlist and is disabled automatically for high-risk packages.
- When per-request confirmation is enabled, the keyboard shows the exact minimized text and cloud provider before sending.
- Prompt text and results exist only in memory for the active request; the keyboard does not retain AI history.
- A response is committed only if text-before-cursor and selection still exactly match the request snapshot.
- Network failure, missing key, cancellation, or stale editor state leaves the original text untouched.
- A new input session cancels the in-flight HTTP connection and dismisses any attached AI dialog.
- Provider endpoints and imported base URLs must use HTTPS; output and timeout bounds are enforced at the client boundary.

## Root clipboard safety boundary

- Root clipboard monitoring is off by default and runs only as a visible foreground service after an explicit root grant.
- The root runner accepts a closed enum of five fixed diagnostic/read-only commands. Clipboard text, prompts, search text, package names, and user input are never interpolated into a shell command.
- Captures with an unknown foreground package are rejected. Work-profile users, active password/incognito/no-learning editors, high-risk banking/authenticator/password/payment packages, and text resembling credentials, private keys, payment cards, IDs, or OTPs are also rejected.
- History is AES-GCM encrypted using a non-exportable Android Keystore key and stored under `noBackupFilesDir`. Retention, item count, per-item length, and total plaintext bytes are bounded; duplicates update rather than multiply.
- Clipboard entries are never passed to AI automatically. Search and categorization are local. Plaintext export is a deliberate Storage Access Framework action and is labeled as unencrypted.
- No accessibility service, overlay, hidden screen capture, `QUERY_ALL_PACKAGES`, arbitrary shell execution, or automatic AI upload is added.
- Android does not expose one portable root clipboard CLI. Unsupported ROM output, a revoked grant, or a failed capability probe disables monitoring without falling back to invasive APIs. Device testing is required for each ROM/root combination.
