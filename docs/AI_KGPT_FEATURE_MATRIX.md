# AI keyboard feature matrix

Audit target: [Eluea/KGPT](https://github.com/Eluea/KGPT), reviewed at commit
`0ed5928139a613b972cd0ec523953f3061d4be6e`. Its repository `LICENSE` is GNU GPL v3; HeliBoard is
also GPL-3.0-only. No KGPT source was copied: this implementation was designed against HeliBoard's
own IME APIs. KGPT is an LSPosed/Xposed
module with different process, UI, and editor assumptions, so its code is not directly reusable here.
Any future source-level reuse must retain copyright notices, source availability, and other GPLv3 obligations.

| Capability | HeliBoard status | Notes |
|---|---|---|
| BYOK providers | Implemented | OpenAI, DeepSeek, Gemini, custom OpenAI-compatible endpoints, and Ollama/LAN. Ollama clear-text private-network access requires a separate opt-in. |
| Local provider | Implemented foundation | Ships deterministic offline language/script hints, transliteration, list conversion, extraction, and extractive summaries. No generative model is bundled; grammar/rewrite/translation report unavailable honestly. See `LOCAL_AI_MODELS.md`. |
| Provider profiles and fallback | Implemented foundation | Fast/Cheap/Private/Best ordering primitives and explicit cloud-fallback policy. Prices and quality are never guessed; full runtime fallback UI remains future work. |
| Model discovery / connection test | Implemented | Uses provider model-list endpoints and uploads no editor or synthetic prompt content. |
| Model manifests | Implemented metadata registry | Validates runtime, size, SHA-256, capabilities, license, and HTTPS sources. Model download, checksum streaming, tokenizer and inference runtime are deferred. |
| Prompt shortcut after typed text | Implemented, initial | `@@` and enabled stored triggers run after a committed `@`; result applies only to an unchanged editor snapshot. |
| Grammar, improve, translate, summarize, explain, formal, casual | Implemented | Defaults and custom actions can be managed in settings. |
| Password/private/incognito protection | Implemented | Password, no-learning, incognito, disabled consent, and denied packages are rejected before text extraction/network. |
| Per-app denylist | Implemented | Comma-separated Android package names in AI settings. |
| Preview/accept/retry | Implemented | Typed and selected-text results require explicit acceptance. |
| Selected-text toolbar actions | Implemented | Optional AI toolbar key lists all enabled default/custom commands after safety gating. |
| Progress/cancel/undo UI | Implemented, initial | IME-attached dialogs provide cancellation and guarded one-level undo. An inline action strip would be more polished. |
| Streaming | Deferred | Direct REST currently returns a complete result; cancellation remains supported. |
| Smart actions | Implemented | Reply, bullets/checklist, extraction, emoji/professional reply, transliteration, and explain-word definitions. Local mode supports only the deterministic subset. |
| Reply chips/follow-ups/pinning | Architecture/test foundation | Reply parser, Shorter/Longer/Regenerate follow-up definitions, and normalized command-pin model are available; inline suggestion-strip rendering is deferred. |
| Web search commands | Implemented foundation | HTTPS `{{query}}` templates, privacy-conscious presets, and explicit ACTION_VIEW intents; full command editor remains future polish. |
| App-launch commands | Implemented foundation | Explicit package launcher intents only; no QUERY_ALL_PACKAGES and Android visibility limits apply. |
| AI configuration export/import | Implemented | SAF JSON schema v3 (with v1/v2 import compatibility) includes safeguards, cleanup, profile, cloud-fallback, and local-HTTP preferences. A detailed add/change/remove preview precedes one atomic preferences commit. API keys, typed text, prompt history, model files, and usage counters are excluded. |
| Usage safeguards | Implemented | Bounded local input/output caps, connect/read timeout, and synchronized daily request cap; no prompt history is stored. |
| Trigger cleanup | Implemented | Keep, remove trigger, or remove source+trigger after a confirmed successful external launch. Cleanup revalidates the editor snapshot; cancellation, launch failure, or stale state never consumes text. |
| Inline AI panel | Architecture/test foundation | Reducer and lifecycle states are implemented; IME-attached dialog remains the runtime fallback pending a stable suggestion-strip host. |
| Hooking or modifying other apps | Not suitable | Conflicts with HeliBoard's keyboard-native architecture and raises security/compatibility risk. |

## Security invariants

- API keys are AES-GCM encrypted with Android Keystore and excluded from backup/device transfer.
- Prompt text and keys are never logged.
- Remote AI is opt-in twice: disclosure consent and a separate enable switch.
- A response is committed only if text-before-cursor and selection still exactly match the request snapshot.
- Network failure, missing key, cancellation, or stale editor state leaves the original text untouched.
- A new input session cancels the in-flight HTTP connection and dismisses any attached AI dialog.
- Provider endpoints and imported base URLs must use HTTPS; output and timeout bounds are enforced at the client boundary.
